"""AstraCode's phone-side build worker. Receives a private copy, never edits the original."""
import codecs
import os
import select
import shutil
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path, PurePosixPath

LIMIT = 256 * 1024 * 1024


def frame(sock, kind, data=b""):
    sock.sendall(kind + struct.pack(">I", len(data)) + data)


def unpack(reader, workspace):
    length = struct.unpack(">Q", reader.read(8))[0]
    if not 0 < length <= LIMIT + 8 * 1024 * 1024:
        raise ValueError("Invalid project size")
    with tempfile.TemporaryFile() as tmp:
        while length:
            block = reader.read(min(length, 65536))
            if not block:
                raise ValueError("Transfer interrupted")
            tmp.write(block)
            length -= len(block)
        with zipfile.ZipFile(tmp) as archive:
            if len(archive.filelist) > 20000 or sum(e.file_size for e in archive.filelist) > LIMIT:
                raise ValueError("Project exceeds transfer limits")
            for entry in archive.filelist:
                path = PurePosixPath(entry.filename)
                if path.is_absolute() or ".." in path.parts or "\\" in entry.filename or entry.is_dir():
                    raise ValueError("Invalid project path")
                target = workspace / path
                target.parent.mkdir(parents=True, exist_ok=True)
                with archive.open(entry) as src, target.open("xb") as dst:
                    shutil.copyfileobj(src, dst)


def elf_identity(executable):
    """Read only the bounded ELF header/program table; never execute a probe."""
    try:
        with open(executable, "rb") as file:
            length = os.fstat(file.fileno()).st_size
            header = file.read(64)
            if len(header) < 52 or header[:4] != b"\x7fELF" or header[4] not in (1, 2) or header[5] not in (1, 2):
                return None
            wide = header[4] == 2
            order = "<" if header[5] == 1 else ">"
            machine = struct.unpack_from(order + "H", header, 18)[0]
            if wide:
                phoff = struct.unpack_from(order + "Q", header, 32)[0]
                phsize, phnum = struct.unpack_from(order + "HH", header, 54)
                minimum = 56
            else:
                phoff = struct.unpack_from(order + "I", header, 28)[0]
                phsize, phnum = struct.unpack_from(order + "HH", header, 42)
                minimum = 32
            if not (minimum <= phsize <= 256 and 0 < phnum <= 512
                    and phoff <= length and phsize * phnum <= length - phoff):
                return None
            interpreter = None
            for i in range(phnum):
                file.seek(phoff + i * phsize)
                segment = file.read(phsize)
                if len(segment) != phsize:
                    return None
                if struct.unpack_from(order + "I", segment)[0] != 3:  # PT_INTERP
                    continue
                if interpreter is not None:
                    return None
                if wide:
                    offset = struct.unpack_from(order + "Q", segment, 8)[0]
                    size = struct.unpack_from(order + "Q", segment, 32)[0]
                else:
                    offset = struct.unpack_from(order + "I", segment, 4)[0]
                    size = struct.unpack_from(order + "I", segment, 16)[0]
                if not (2 <= size <= 4096 and offset <= length and size <= length - offset):
                    return None
                file.seek(offset)
                raw = file.read(size)
                if len(raw) != size or raw[-1:] != b"\0" or b"\0" in raw[:-1]:
                    return None
                interpreter = raw[:-1].decode("ascii")
            return (header[4], machine, interpreter)
    except (OSError, ValueError, struct.error):
        return None


def bionic_linker(interpreter):
    return interpreter in ("/system/bin/linker", "/system/bin/linker64",
                           "/apex/com.android.runtime/bin/linker",
                           "/apex/com.android.runtime/bin/linker64")


def native_android(env, runtime):
    # A glibc/musl environment (including an actual Linux userspace) may
    # legitimately run its desktop SDK tools. Native Termux uses Bionic.
    # Prefer the interpreter's observed link ABI over inherited env variables.
    if sys.platform == "android":
        return True
    if runtime is not None and runtime[2] is not None:
        return bionic_linker(runtime[2])
    return env.get("ANDROID_ROOT") == "/system" and Path("/system/bin").is_dir()


def android_aapt2_compatible(tool, runtime, explicit_path):
    identity = elf_identity(tool)
    if identity is not None:
        if runtime is None or identity[:2] != runtime[:2]:
            return False
        # Static same-architecture Android packages are possible. A confirmed
        # dynamic glibc/musl linker is never a native Android executable.
        return identity[2] is None or bionic_linker(identity[2])
    if explicit_path:
        # Preserve an explicitly installed PATH wrapper (for example a
        # compatible runtime shim) but never treat a non-ELF arbitrary SDK
        # archive member as an automatically discovered native AAPT2.
        try:
            with open(tool, "rb") as file:
                return file.read(2) == b"#!"
        except OSError:
            return False
    return False


def select_aapt2(sdk, env, android, runtime):
    """Return a compatible AAPT2 and whether an incompatible candidate was seen."""
    incompatible = False
    aapt = shutil.which("aapt2", path=env.get("PATH", os.defpath))
    if aapt:
        if not android or android_aapt2_compatible(aapt, runtime, True):
            return aapt, False
        incompatible = True
    if android and env.get("PREFIX"):
        # Native package installs normally publish this exact launcher, even
        # when an inherited PATH accidentally omits the package bin directory.
        candidate = Path(env["PREFIX"]) / "bin/aapt2"
        if candidate.is_file() and os.access(candidate, os.X_OK):
            if android_aapt2_compatible(candidate, runtime, True):
                return str(candidate), incompatible
            incompatible = True
    if sdk:
        binaries = sorted(Path(sdk, "build-tools").glob("*/aapt2"), reverse=True)
        for tool in binaries:
            if not (tool.is_file() and os.access(tool, os.X_OK)):
                continue
            if not android or android_aapt2_compatible(tool, runtime, False):
                return str(tool), incompatible
            incompatible = True
    return None, incompatible


def has_project_aapt_override(workspace, profile):
    # Respect an explicit reviewed project tool choice rather than rejecting
    # an otherwise working wrapper merely because a desktop SDK also exists.
    path = workspace / ("android/gradle.properties" if profile == "flutter" else "gradle.properties")
    try:
        if not path.is_file() or path.stat().st_size > 128 * 1024:
            return False
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            key, separator, value = line.partition("=")
            if separator and key.strip() == "android.aapt2FromMavenOverride" and value.strip():
                return True
    except OSError:
        pass
    return False


def command(profile, workspace, env):
    sdk = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    if not sdk and env.get("PREFIX"):
        candidate = Path(env["PREFIX"]) / "opt/android-sdk"
        if candidate.is_dir():
            sdk = str(candidate)
    if sdk:
        # Gradle can reject contradictory variables. Use the SDK actually
        # selected by this worker for both conventional locations.
        env["ANDROID_HOME"] = sdk
        env["ANDROID_SDK_ROOT"] = sdk
    runtime = elf_identity(sys.executable)
    android = native_android(env, runtime)
    aapt, incompatible = select_aapt2(sdk, env, android, runtime)
    if (android and incompatible and not aapt and profile in ("debug", "bundle", "flutter")
            and not has_project_aapt_override(workspace, profile)):
        raise RuntimeError("Found an incompatible AAPT2 (for example desktop Linux build-tools). Install Android-native AAPT2 in Toolchains or configure a compatible project override.")
    if profile == "flutter":
        if aapt:
            props = workspace / "android/gradle.properties"
            props.parent.mkdir(exist_ok=True)
            with props.open("a") as output:
                output.write("\nandroid.aapt2FromMavenOverride=" + aapt + "\n")
        return ["flutter", "build", "apk", "--debug"]
    if profile == "node":
        return ["npm", "ci", "--no-audit", "--no-fund"]
    if profile == "native":
        return ["cmake", "-S", ".", "-B", "build"]
    task = {"debug": "assembleDebug", "test": "test", "bundle": "bundleDebug",
            "dependencies": "dependencies"}[profile]
    cmd = ["sh", "./gradlew"] if (workspace / "gradlew").is_file() else ["gradle"]
    if aapt:
        cmd.append("-Pandroid.aapt2FromMavenOverride=" + aapt)
    return cmd + ["--no-daemon", "--max-workers=2", "--console=plain", task]


def execute(sock, args, directory, env, workspace):
    # A command can run in a subfolder. All reported locations use the project's root.
    uri = workspace.as_uri().encode() + b"/"
    path = os.fsencode(workspace) + b"/"
    pending = b""
    decoder = codecs.getincrementaldecoder("utf-8")(errors="replace")

    def publish(data, final=False):
        # Each wire frame is decoded individually by the Android client.
        # Carry a partial UTF-8 character across pipe reads before framing.
        data = decoder.decode(data.replace(uri, b"").replace(path, b""), final).encode("utf-8")
        while data:
            end = min(8192, len(data))
            while 0 < end < len(data) and data[end] & 0xc0 == 0x80:
                end -= 1
            end = end or 8192
            frame(sock, b"L", data[:end])
            data = data[end:]

    # The leader's unreaped PID anchors the freshly created group until cleanup.
    # Never poll()/wait() first: after reaping, its numeric group ID can be reused.
    # Termux/Linux supports waitid(WNOWAIT); refuse unsupported Python builds
    # before launching project commands, rather than signal an unowned ID.
    required_wait = ("P_PID", "WEXITED", "WNOHANG", "WNOWAIT")
    if not callable(getattr(os, "waitid", None)) or not all(hasattr(os, flag) for flag in required_wait):
        raise RuntimeError("Local builds require compatible Python with waitid/WNOWAIT support")
    if signal.getsignal(signal.SIGCHLD) != signal.SIG_DFL:
        raise RuntimeError("Cannot safely retain the local build process identity")
    wait_options = os.WEXITED | os.WNOHANG | os.WNOWAIT
    process = subprocess.Popen(args, cwd=directory, env=env, stdin=subprocess.DEVNULL,
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True)
    group_signalled = False

    def stop_owned_group():
        nonlocal group_signalled
        if group_signalled:
            return
        # waitid(WNOWAIT) left the leader unreaped; the numeric group ID
        # cannot be reused while its leader anchors the dedicated session.
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        group_signalled = True

    try:
        deadline = time.monotonic() + 1800
        output_open = True
        leader_exited = False
        drain_deadline = None
        while time.monotonic() < deadline:
            if drain_deadline is not None and time.monotonic() >= drain_deadline:
                raise RuntimeError("Build output did not close after command completion; a detached process may still hold it")
            # A closed pipe does not mean the command exited, and an open pipe
            # does not mean the leader is still alive. Monitor both conditions
            # independently while watching the real cancellation socket.
            timeout = 1 if output_open else 0.1
            if drain_deadline is not None:
                timeout = max(0, min(timeout, drain_deadline - time.monotonic()))
            ready, _, _ = select.select([sock, process.stdout] if output_open else [sock],
                                        [], [], timeout)
            if sock in ready:
                raise InterruptedError("Build cancelled")
            if output_open and process.stdout in ready:
                data = os.read(process.stdout.fileno(), 8192)
                if not data:
                    publish(pending, final=True)
                    output_open = False
                else:
                    # A pipe read may end halfway through the temporary directory name.
                    data = pending + data
                    # CLI progress often updates a line using carriage returns rather than
                    # newlines. Deliver those records immediately as plain log text too.
                    cut = max(data.rfind(b"\n"), data.rfind(b"\r")) + 1
                    if len(data) - cut > 8192:
                        # Long compiler lines must stream too, but an unfinished
                        # workspace prefix must stay with the next pipe read.
                        # A complete path at the end takes precedence over its
                        # own trailing slash matching the start of another path.
                        markers = (uri, path)
                        last_complete = max((i + len(marker) for marker in markers
                                             if (i := data.rfind(marker)) >= 0), default=0)
                        carry = 0
                        for marker in markers:
                            for size in range(min(len(marker) - 1, len(data) - last_complete), 0, -1):
                                if data.endswith(marker[:size]):
                                    carry = max(carry, size)
                                    break
                        cut = len(data) - carry
                    publish(data[:cut])
                    pending = data[cut:]
            if not leader_exited:
                observed = os.waitid(os.P_PID, process.pid, wait_options)
                if observed is not None and observed.si_pid == process.pid:
                    leader_exited = True
                    if output_open:
                        # A seemingly completed shell/Gradle launcher can leave
                        # an ordinary descendant holding stdout indefinitely.
                        # Stop the still-owned group before waiting for pipe EOF.
                        # Buffered diagnostics remain readable and are drained
                        # for at most the same five-second cleanup budget.
                        stop_owned_group()
                        drain_deadline = time.monotonic() + 5
            if leader_exited and not output_open:
                break
        else:
            raise TimeoutError("Build timed out")
    finally:
        # Ordinary descendants may close/redirect their inherited pipes and
        # survive even a successful leader exit. Signal the still-owned group
        # on every path BEFORE wait() reaps the leader.
        try:
            stop_owned_group()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired as error:
                raise RuntimeError("Build process-group cleanup did not complete") from error
        finally:
            process.stdout.close()
    return process.returncode


def build(sock, profile):
    with tempfile.TemporaryDirectory(prefix="astra-") as tmp:
        workspace = Path(tmp)
        with sock.makefile("rb") as reader:
            unpack(reader, workspace)
        if profile == "editor":
            if not shutil.which("code-server"):
                raise ValueError("Install code-server in Toolchains first")
            # Dedicated, non-overwriting copy. Never pass the source of a path to the client.
            projects = Path.home() / "AstraCode"
            projects.mkdir(exist_ok=True)
            dest = Path(tempfile.mkdtemp(prefix="project-", dir=projects))
            try:
                shutil.copytree(workspace, dest, dirs_exist_ok=True)
            except Exception:
                shutil.rmtree(dest, ignore_errors=True)
                raise
            frame(sock, b"W", dest.name.encode("ascii"))
            frame(sock, b"D")
            return
        env = dict(os.environ)
        if profile == "react":
            if not (workspace / "android").is_dir() or not (workspace / "package-lock.json").is_file():
                raise ValueError("React Native requires an android folder and package-lock.json")
            android = workspace / "android"
            commands = [(workspace, command("node", workspace, env)), (android, command("debug", android, env))]
        else:
            commands = [(workspace, command(profile, workspace, env))]
        if profile == "native":
            commands.append((workspace, ["cmake", "--build", "build", "--parallel", "2"]))
        if profile == "node":
            commands.append((workspace, ["npm", "run", "build"]))
        for directory, args in commands:
            code = execute(sock, args, directory, env, workspace)
            if code:
                raise RuntimeError(f"Build exited with code {code}")
        if profile in ("debug", "bundle", "flutter", "react"):
            extension = "aab" if profile == "bundle" else "apk"
            candidates = sorted(p for p in workspace.rglob("*." + extension)
                                if "outputs" in p.parts and "node_modules" not in p.parts and "debug" in str(p.relative_to(workspace)).lower()
                                and p.resolve().is_relative_to(workspace.resolve()) and p.is_file())
            if not candidates:
                raise ValueError("Build produced no debug " + extension.upper())
            artifact = next((p for p in candidates if p.name == "app-debug." + extension), candidates[0])
            with artifact.open("rb") as src:
                length = os.fstat(src.fileno()).st_size
                if not 0 < length <= LIMIT:
                    raise ValueError("Artifact exceeds 256 MiB")
                frame(sock, b"L", f"\nExporting {artifact.relative_to(workspace)}\n".encode())
                sock.sendall(b"A" + struct.pack(">I", length))
                with sock.makefile("wb") as dest:
                    shutil.copyfileobj(src, dest)
        frame(sock, b"D")


if __name__ == "__main__":
    # An inherited ignored SIGCHLD would auto-reap exited children, removing
    # the PID anchor before the worker can clean the dedicated process group.
    signal.signal(signal.SIGCHLD, signal.SIG_DFL)
    port, profile = sys.argv[1:]
    ticket = sys.stdin.readline().strip()
    with socket.create_connection(("127.0.0.1", int(port)), timeout=30) as connection:
        connection.sendall(ticket.encode("ascii"))
        try:
            build(connection, profile)
        except Exception as error:
            frame(connection, b"E", str(error).encode()[:4096])
            sys.exit(1)
