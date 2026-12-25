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


def command(profile, workspace, env):
    sdk = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    if not sdk and env.get("PREFIX"):
        candidate = Path(env["PREFIX"]) / "opt/android-sdk"
        if candidate.is_dir():
            sdk = str(candidate)
    if sdk:
        env["ANDROID_HOME"] = sdk
    aapt = shutil.which("aapt2")
    if sdk and not aapt:
        binaries = sorted(Path(sdk, "build-tools").glob("*/aapt2"), reverse=True)
        aapt = next((str(tool) for tool in binaries if os.access(tool, os.X_OK)), None)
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
    try:
        deadline = time.monotonic() + 1800
        output_open = True
        while time.monotonic() < deadline:
            # Closing stdout does not mean the command has exited. Continue
            # watching cancellation while a silent command is still running.
            ready, _, _ = select.select([sock, process.stdout] if output_open else [sock],
                                        [], [], 1 if output_open else 0.1)
            if sock in ready:
                raise InterruptedError("Build cancelled")
            if not output_open:
                observed = os.waitid(os.P_PID, process.pid, wait_options)
                if observed is not None and observed.si_pid == process.pid:
                    break
                continue
            if process.stdout in ready:
                data = os.read(process.stdout.fileno(), 8192)
                if not data:
                    publish(pending, final=True)
                    output_open = False
                    continue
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
        else:
            raise TimeoutError("Build timed out")
    finally:
        # Ordinary descendants may close/redirect their inherited pipes and
        # survive even a successful leader exit. Signal the still-owned group
        # on every path BEFORE wait() reaps the leader.
        try:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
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
