import base64
import hashlib
import io
import json
import shutil
import os
from pathlib import Path
import socket
import signal
import struct
import subprocess
import sys
import tempfile
import time
import re
import runpy
import unittest
from unittest import mock
import zipfile

WORKER = Path(__file__).resolve().parents[2] / "app/src/main/assets/local_build.py"


def starter(name):
    return json.loads((WORKER.parent / "starters" / (name + ".json")).read_text())


def has_android_sdk():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    return sdk and Path(sdk, "platforms/android-36/android.jar").is_file() and shutil.which("javac")


# Only retry a dependency-resolution failure explicitly identified as Maven Central
# throttling. Compiler, runtime, transport and artifact failures must fail normally.
def is_maven_central_throttle(frames):
    if not frames or frames[-1][0] != b"E" or any(kind == b"A" for kind, _ in frames):
        return False
    output = b"".join(data for kind, data in frames if kind in (b"L", b"E"))
    errors = re.findall(rb"Could not (?:GET|HEAD) '([^']+)'. Received status code (\d+) from server", output)
    return (
        b"Could not resolve all artifacts for configuration" in output
        and bool(errors)
        and all(url.startswith(b"https://repo.maven.apache.org/maven2/") and status == b"429"
                for url, status in errors)
        and b"Execution failed for task" not in output
    )


class PhoneBuildTest(unittest.TestCase):
    def run_worker(self, files, profile="debug", env=None, timeout=8, ignore_sigchld=False):
        archive = io.BytesIO()
        with zipfile.ZipFile(archive, "w") as project:
            for name, body in files.items():
                project.writestr(name, body)
        source = archive.getvalue()
        frames = []
        with socket.socket() as listener:
            listener.settimeout(5)
            listener.bind(("127.0.0.1", 0))
            listener.listen(1)
            args = [sys.executable, "-I", "-c", WORKER.read_text(), str(listener.getsockname()[1]), profile]
            if ignore_sigchld:
                # exec preserves ignored signal dispositions from a parent launcher.
                args = [sys.executable, "-I", "-c",
                        "import os, signal, sys; signal.signal(signal.SIGCHLD, signal.SIG_IGN); "
                        "os.execv(sys.argv[1], sys.argv[1:])", *args]
            with subprocess.Popen(args, stdin=subprocess.PIPE, env=env) as process:
                process.stdin.write(b"one-use-test-ticket\n")
                process.stdin.close()
                sock, _ = listener.accept()
                with sock, sock.makefile("rb") as response:
                    sock.settimeout(timeout)
                    self.assertEqual(response.read(19), b"one-use-test-ticket")
                    sock.sendall(struct.pack(">Q", len(source)) + source)
                    while True:
                        kind, length = struct.unpack(">cI", response.read(5))
                        frames.append((kind, response.read(length)))
                        if kind in (b"D", b"E"):
                            break
                self.assertEqual(process.wait(timeout=5), int(kind == b"E"))
        return frames

    @unittest.skipUnless(shutil.which("npm"), "Node.js is required for the Node starter")
    def test_real_node_build_is_offline(self):
        frames = self.run_worker(starter("node"), "node", dict(os.environ, npm_config_offline="true"), timeout=45)
        output = b"".join(data for kind, data in frames if kind in (b"L", b"E"))
        self.assertEqual(frames[-1][0], b"D", output[-1500:])
        self.assertIn(b"Hello from AstraCode", output)

    @unittest.skipUnless(shutil.which("cmake") and shutil.which("c++"), "CMake and a C++ compiler are required")
    def test_real_native_starter(self):
        frames = self.run_worker(starter("cpp"), "native", timeout=45)
        output = b"".join(data for kind, data in frames if kind in (b"L", b"E"))
        self.assertEqual(frames[-1][0], b"D", output[-1500:])
        self.assertIn(b"Hello from AstraCode", output)

    @unittest.skipUnless(has_android_sdk(), "Android SDK 36 and a JDK are required")
    def test_real_kotlin_apk_from_starter(self):
        files = starter("android")
        for name in ("gradlew", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties"):
            files[name] = (WORKER.parents[4] / name).read_bytes()
        frames = self.run_worker(files, "debug", timeout=480)
        if is_maven_central_throttle(frames):
            time.sleep(30)
            frames = self.run_worker(files, "debug", timeout=480)
        output = b"".join(data for kind, data in frames if kind in (b"L", b"E"))
        self.assertEqual(frames[-1][0], b"D", output[-2500:])
        with zipfile.ZipFile(io.BytesIO(dict(frames)[b"A"])) as apk:
            self.assertIn("AndroidManifest.xml", apk.namelist())
            self.assertIn("classes.dex", apk.namelist())
            self.assertIsNone(apk.testzip())

    @unittest.skipUnless(has_android_sdk(), "Android SDK 36 and a JDK are required")
    def test_real_factory_products_build_distinct_apks(self):
        for module, activity, label in (("notes", "NotesActivity", "Offline Notes"),
                                        ("tasks", "TasksActivity", "Offline Tasks")):
            with self.subTest(product=module):
                files = starter("android")
                files["app/build.gradle.kts"] = files["app/build.gradle.kts"].replace(
                    'applicationId = "dev.astra.starter"', 'applicationId = "dev.astra.starter.' + module + '"')
                files["app/src/main/AndroidManifest.xml"] = files["app/src/main/AndroidManifest.xml"].replace(
                    "First app", label).replace(".MainActivity", "." + activity)
                old_activity = "app/src/main/java/dev/astra/starter/MainActivity.kt"
                del files[old_activity]
                files[old_activity.replace("MainActivity", activity)] = (
                    WORKER.parent / "starter-products" / (activity + ".kt")).read_text()
                for name in ("gradlew", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties"):
                    files[name] = (WORKER.parents[4] / name).read_bytes()
                frames = self.run_worker(files, "debug", timeout=480)
                if is_maven_central_throttle(frames):
                    time.sleep(30)
                    frames = self.run_worker(files, "debug", timeout=480)
                output = b"".join(data for kind, data in frames if kind in (b"L", b"E"))
                self.assertEqual(frames[-1][0], b"D", output[-2500:])
                artifact = dict(frames)[b"A"]
                with zipfile.ZipFile(io.BytesIO(artifact)) as apk:
                    self.assertIsNone(apk.testzip())
                    self.assertIn("classes.dex", apk.namelist())
                sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
                aapt = Path(sdk, "build-tools", "36.0.0", "aapt2")
                with tempfile.TemporaryDirectory() as directory:
                    apk_path = Path(directory, module + ".apk")
                    apk_path.write_bytes(artifact)
                    badging = subprocess.run([str(aapt), "dump", "badging", str(apk_path)],
                                             capture_output=True, check=True, text=True, timeout=30).stdout
                    self.assertIn("package: name='dev.astra.starter." + module + "'", badging)

    @unittest.skipUnless(has_android_sdk(), "Android SDK 36 and a JDK are required")
    def test_real_release_shrinker_removes_unused_resource(self):
        # The exact before/after configuration is also exercised by DroidReleaseShrinkerTest.
        root = WORKER.parents[4]
        fixture = json.loads((root / "app/src/test/resources/droid-shrink-fixture.json").read_text())
        with tempfile.TemporaryDirectory() as directory:
            workspace = Path(directory)
            for path, body in starter("android").items():
                target = workspace / path
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(body)
            for path in ("gradlew", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties"):
                target = workspace / path
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(root / path, target)
            # Pseudo-random bytes avoid a fixture where ordinary ZIP compression removes everything.
            import random
            random_source = random.Random(180)
            unused = workspace / "app/src/main/res/raw/unused_fixture.bin"
            unused.parent.mkdir(parents=True)
            unused.write_bytes(bytes(random_source.randrange(256) for _ in range(128 * 1024)))
            (workspace / "app/proguard-rules.pro").write_text("# No extra fixture keep rules needed.\n")
            def build(config, offline):
                (workspace / "app/build.gradle.kts").write_text(config)
                args = ["bash", "gradlew", "--no-daemon", "clean", "assembleRelease"]
                if offline:
                    args.append("--offline")
                result = subprocess.run(args, cwd=workspace, capture_output=True, timeout=600)
                self.assertEqual(result.returncode, 0, (result.stdout + result.stderr)[-5000:])
                apks = list((workspace / "app/build/outputs/apk/release").glob("*.apk"))
                self.assertEqual(len(apks), 1)
                data = apks[0].read_bytes()
                with zipfile.ZipFile(io.BytesIO(data)) as apk:
                    self.assertIsNone(apk.testzip())
                    self.assertIn("AndroidManifest.xml", apk.namelist())
                    self.assertIn("classes.dex", apk.namelist())
                return data
            baseline = build(fixture["before"], False)
            optimized = build(fixture["after"], False) # allow R8/AGP first-time downloads
            offline = build(fixture["after"], True)
            self.assertLess(len(optimized), len(baseline))
            self.assertLess(len(offline), len(baseline))


    def test_only_explicit_maven_throttling_can_retry(self):
        warning = (b"Could not resolve all artifacts for configuration 'classpath'.\n"
                   b"Could not GET 'https://repo.maven.apache.org/maven2/a/b.pom'. "
                   b"Received status code 429 from server: Too Many Requests")
        self.assertTrue(is_maven_central_throttle([(b"E", warning)]))
        self.assertFalse(is_maven_central_throttle([(b"E", warning.replace(b"429", b"503"))]))
        self.assertFalse(is_maven_central_throttle([(b"E", warning.replace(b"repo.maven.apache.org", b"example.org"))]))
        self.assertFalse(is_maven_central_throttle([(b"E", warning + b"\nExecution failed for task :app:compileDebugKotlin")]))
        self.assertFalse(is_maven_central_throttle([(b"A", b"bad zip"), (b"E", warning)]))
        self.assertFalse(is_maven_central_throttle([(b"D", warning)]))

    def test_editor_exports_independent_workspaces(self):
        with tempfile.TemporaryDirectory() as home:
            env = dict(os.environ, HOME=home, PATH=home)
            self.assertEqual(self.run_worker({"main.kt": "original"}, "editor", env)[0][0], b"E")
            host = Path(home, "code-server")
            host.touch(mode=0o700)
            copies = []
            for content in ("original", "replacement"):
                frames = self.run_worker({"src/main.kt": content}, "editor", env)
                self.assertEqual([part[0] for part in frames], [b"W", b"D"])
                folder = frames[0][1].decode()
                self.assertRegex(folder, r"^project-[a-z0-9_]{6,64}$")
                copies.append(Path(home, "AstraCode", folder, "src/main.kt"))
            self.assertEqual([p.read_text() for p in copies], ["original", "replacement"])

    def test_react_native_runs_locked_install_before_android_build(self):
        self.assertIn(b"package-lock.json", self.run_worker({"package.json": "{}"}, "react")[-1][1])
        with tempfile.TemporaryDirectory() as prefix:
            npm = Path(prefix, "npm")
            npm.write_text('#!/bin/sh\n[ "$1" = ci ] || exit 8\ntouch android/dependencies-ready\n')
            npm.chmod(0o700)
            frames = self.run_worker({"package-lock.json": "{}", "android/gradlew": """
set -e
test -e dependencies-ready
echo "w: file://$PWD/app/src/React.kt:3:2 A warning"
mkdir -p app/build/outputs/apk/debug
printf built > app/build/outputs/apk/debug/app-debug.apk
"""}, "react", dict(os.environ, PATH=prefix+os.pathsep+os.environ["PATH"]))
        self.assertIn((b"A", b"built"), frames)
        self.assertIn(b"w: android/app/src/React.kt:3:2 A warning", b"".join(d for k, d in frames if k == b"L"))

    @unittest.skipUnless(sys.platform.startswith("linux"),
                         "Native-vs-desktop ELF fixture uses the host's Linux Python executable")
    def test_native_android_rejects_desktop_aapt2_but_preserves_host_and_native_selection(self):
        worker = runpy.run_path(str(WORKER))
        host = worker["elf_identity"](sys.executable)
        self.assertIsNotNone(host, "Host Python ELF identity must be readable")
        self.assertIsNotNone(host[2], "Host test requires dynamically linked Linux Python")
        self.assertFalse(worker["bionic_linker"](host[2]))
        runtime = (host[0], host[1], "/system/bin/linker64" if host[0] == 2 else "/system/bin/linker")
        self.assertFalse(worker["android_aapt2_compatible"](sys.executable, runtime, True))
        # Minimal bounded ELF metadata only: this fixture must never be
        # executed while choosing an AAPT2 path.
        def fake_bionic(path, machine):
            wide = runtime[0] == 2
            header_size, segment_size = (64, 56) if wide else (52, 32)
            header = bytearray(header_size)
            header[:6] = b"\x7fELF" + bytes([runtime[0], 1])
            struct.pack_into("<H", header, 18, machine)
            struct.pack_into("<Q" if wide else "<I", header, 32 if wide else 28, header_size)
            struct.pack_into("<HH", header, 54 if wide else 42, segment_size, 1)
            segment = bytearray(segment_size)
            struct.pack_into("<I", segment, 0, 3)
            interp = runtime[2].encode() + b"\0"
            struct.pack_into("<Q" if wide else "<I", segment, 8 if wide else 4, header_size + segment_size)
            struct.pack_into("<Q" if wide else "<I", segment, 32 if wide else 16, len(interp))
            path.write_bytes(header + segment + interp)
            path.chmod(0o700)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            sdk = root / "sdk"
            desktop = sdk / "build-tools/36.0.0/aapt2"
            desktop.parent.mkdir(parents=True)
            shutil.copyfile(sys.executable, desktop)
            desktop.chmod(0o700)
            env = {"PATH": str(root / "absent"), "ANDROID_HOME": str(sdk),
                   "ANDROID_SDK_ROOT": str(root / "stale")}
            self.assertEqual(worker["select_aapt2"](str(sdk), env, True, runtime), (None, True),
                             "Desktop ELF must not become an Android override")
            self.assertEqual(worker["select_aapt2"](str(sdk), env, False, host), (str(desktop), False))
            native = root / "packages/bin/aapt2"
            native.parent.mkdir(parents=True)
            fake_bionic(native, runtime[1])
            self.assertEqual(worker["elf_identity"](native), runtime)
            self.assertEqual(worker["select_aapt2"](str(sdk), dict(env, PREFIX=str(native.parent.parent)),
                                                   True, runtime), (str(native), False))
            wrong = sdk / "build-tools/37.0.0/aapt2"
            wrong.parent.mkdir(parents=True)
            fake_bionic(wrong, (runtime[1] + 1) % 65536)
            self.assertEqual(worker["select_aapt2"](str(sdk), env, True, runtime), (None, True),
                             "Wrong-architecture Android ELF must not be selected")
            wrong.unlink()
            # Ensure the actual command builder rejects incompatible automatic
            # overrides rather than handing Gradle a known desktop executable.
            globals_ = worker["command"].__globals__
            with mock.patch.dict(globals_, {"native_android": lambda *_: True,
                                           "elf_identity": worker["elf_identity"]}):
                # The real host interpreter identity here is glibc, but its
                # architecture is the simulated Android process architecture.
                with self.assertRaisesRegex(RuntimeError, "incompatible AAPT2"):
                    worker["command"]("debug", root, env)
                self.assertEqual(env["ANDROID_HOME"], env["ANDROID_SDK_ROOT"])
                (root / "gradle.properties").write_text("android.aapt2FromMavenOverride=/reviewed/native/aapt2\n")
                args = worker["command"]("debug", root, env)
                self.assertFalse(any(x.startswith("-Pandroid.aapt2FromMavenOverride=") for x in args))
            host_args = worker["command"]("debug", root, env)
            self.assertIn("-Pandroid.aapt2FromMavenOverride=" + str(desktop), host_args)

    def test_compiler_path_split_across_writes_and_final_line_without_newline(self):
        frames = self.run_worker({"gradlew": """
printf 'e: file://%s' "$(dirname "$PWD")"
sleep 0.1
printf '/%s/src/Main.kt:3:5 Missing import' "$(basename "$PWD")"
exit 1
"""})
        self.assertEqual(b"e: src/Main.kt:3:5 Missing import", b"".join(d for k, d in frames if k == b"L"))
        self.assertEqual(b"E", frames[-1][0])

    def test_carriage_return_progress_streams_before_command_completion(self):
        # Progress-only carriage returns from real CLIs must reach the UI
        # while the command is still running, not at EOF or after 8 KiB.
        with tempfile.TemporaryDirectory() as folder:
            release = Path(folder, "release")
            env = dict(os.environ, ASTRA_PROGRESS_RELEASE=str(release))
            archive = io.BytesIO()
            with zipfile.ZipFile(archive, "w") as project:
                project.writestr("gradlew", r"""
printf 'Building file://%s' "$(dirname "$PWD")"
sleep 0.1
printf '/%s/src/Main.kt \360' "$(basename "$PWD")"
sleep 0.1
printf '\237\214\215\r'
while [ ! -e "$ASTRA_PROGRESS_RELEASE" ]; do sleep 0.05; done
printf '\nBuild finished\n'
""")
            source = archive.getvalue()
            with socket.socket() as listener:
                listener.settimeout(5)
                listener.bind(("127.0.0.1", 0))
                listener.listen(1)
                args = [sys.executable, "-I", "-c", WORKER.read_text(), str(listener.getsockname()[1]), "test"]
                with subprocess.Popen(args, stdin=subprocess.PIPE, env=env) as process:
                    try:
                        process.stdin.write(b"one-use-test-ticket\n")
                        process.stdin.close()
                        sock, _ = listener.accept()
                        with sock, sock.makefile("rb") as response:
                            sock.settimeout(3)
                            self.assertEqual(response.read(19), b"one-use-test-ticket")
                            sock.sendall(struct.pack(">Q", len(source)) + source)
                            kind, length = struct.unpack(">cI", response.read(5))
                            self.assertEqual(b"L", kind)
                            # Both path and UTF-8 fragments were split across pipe reads.
                            # Android decodes each frame on its own.
                            self.assertEqual("Building src/Main.kt 🌍\r", response.read(length).decode("utf-8"))
                            self.assertIsNone(process.poll())
                            self.assertFalse(release.exists())
                            release.touch()
                            logs = []
                            while True:
                                kind, length = struct.unpack(">cI", response.read(5))
                                payload = response.read(length)
                                if kind != b"L":
                                    self.assertEqual((b"D", b""), (kind, payload))
                                    break
                                logs.append(payload.decode("utf-8"))
                            self.assertEqual("\nBuild finished\n", "".join(logs))
                        self.assertEqual(0, process.wait(timeout=5))
                    finally:
                        release.touch()

    def test_long_diagnostics_keep_transport_limit(self):
        frames = self.run_worker({"gradlew": "printf '%019000d' 1\nexit 1\n"})
        logs = [data for kind, data in frames if kind == b"L"]
        self.assertTrue(all(len(chunk) <= 8192 for chunk in logs))
        self.assertEqual(19000, sum(map(len, logs)))

    def test_long_diagnostic_keeps_split_utf8_and_workspace_prefix(self):
        # An 8 KiB unterminated line previously forced the next raw pipe
        # read onto the wire, even when a character or path ended mid-token.
        # Every frame must decode independently, just as in Android.
        prefix = b"0" * 8191 + b"1"
        for wrapper, expected in (
            (r"""
printf '%08192d' 1
sleep 0.1
printf '\360'
sleep 0.1
printf '\237\214\215'
exit 1
""", prefix + "🌍".encode("utf-8")),
            ("""
printf '%08192d' 1
sleep 0.1
printf 'e: file://%s' "$(dirname "$PWD")"
sleep 0.1
printf '/%s/src/Main.kt:3:5 Missing import' "$(basename "$PWD")"
exit 1
""", prefix + b"e: src/Main.kt:3:5 Missing import"),
            ("""
printf '%08192d' 1
sleep 0.1
printf 'e: %s/' "$PWD"
sleep 0.1
printf 'src/Main.kt:3:5 Missing import'
exit 1
""", prefix + b"e: src/Main.kt:3:5 Missing import"),
        ):
            with self.subTest(expected=expected[-40:]):
                frames = self.run_worker({"gradlew": wrapper})
                logs = [data for kind, data in frames if kind == b"L"]
                self.assertTrue(all(0 < len(chunk) <= 8192 for chunk in logs))
                self.assertEqual(expected.decode("utf-8"), "".join(chunk.decode("utf-8") for chunk in logs))
                self.assertEqual(b"E", frames[-1][0])

    @unittest.skipUnless(sys.platform.startswith("linux") and Path("/proc/self/stat").is_file(),
                         "Linux process state is needed to confirm the wrapper exited before cancellation")
    def test_cancel_cleans_group_after_leader_exits_while_child_holds_output(self):
        # Queue cancellation before the worker can observe the leader's exit.
        # SIGSTOP targets only this disposable fixture worker, not its owned
        # shell group. This keeps the original cancellation-after-real-exit
        # assertion deterministic now that normal completion also cleans an
        # exited leader whose descendants retain stdout.
        with tempfile.TemporaryDirectory() as folder:
            release = Path(folder, "release")
            leader_release = Path(folder, "leader-release")
            marker = Path(folder, "unexpected-child-write")
            env = dict(os.environ, ASTRA_CANCEL_RELEASE=str(release),
                       ASTRA_CANCEL_LEADER_RELEASE=str(leader_release),
                       ASTRA_CANCEL_MARKER=str(marker))
            archive = io.BytesIO()
            with zipfile.ZipFile(archive, "w") as project:
                project.writestr("gradlew", r"""
(
    while [ ! -e "$ASTRA_CANCEL_RELEASE" ]; do sleep 0.05; done
    printf 'child survived' > "$ASTRA_CANCEL_MARKER"
) &
printf 'leader:%s\n' "$$"
while [ ! -e "$ASTRA_CANCEL_LEADER_RELEASE" ]; do sleep 0.02; done
exit 0
""")
            source = archive.getvalue()

            def wait_state(pid, allowed):
                stat = Path("/proc", str(pid), "stat")
                deadline = time.monotonic() + 5
                while time.monotonic() < deadline:
                    if stat.read_text().rsplit(")", 1)[1].strip().split()[0] in allowed:
                        return
                    time.sleep(0.02)
                self.fail("Expected real process state: " + str(allowed))

            try:
                with socket.socket() as listener:
                    listener.settimeout(5)
                    listener.bind(("127.0.0.1", 0))
                    listener.listen(1)
                    args = [sys.executable, "-I", "-c", WORKER.read_text(), str(listener.getsockname()[1]), "debug"]
                    with subprocess.Popen(args, stdin=subprocess.PIPE, env=env) as process:
                        process.stdin.write(b"one-use-test-ticket\n")
                        process.stdin.close()
                        sock, _ = listener.accept()
                        with sock, sock.makefile("rb") as response:
                            sock.settimeout(8)
                            self.assertEqual(response.read(19), b"one-use-test-ticket")
                            sock.sendall(struct.pack(">Q", len(source)) + source)
                            kind, length = struct.unpack(">cI", response.read(5))
                            self.assertEqual(b"L", kind)
                            pid = int(response.read(length).strip().split(b":", 1)[1])
                            os.kill(process.pid, signal.SIGSTOP)
                            try:
                                wait_state(process.pid, {"T", "t"})
                                leader_release.touch()
                                wait_state(pid, {"Z"})
                                # Cancellation is readable before the worker
                                # resumes and observes the unreaped leader.
                                sock.sendall(b"cancel")
                            finally:
                                # Even an assertion failure must not leave a
                                # stopped process or an unreleased wrapper.
                                leader_release.touch()
                                os.kill(process.pid, signal.SIGCONT)
                            kind, length = struct.unpack(">cI", response.read(5))
                            self.assertEqual((b"E", b"Build cancelled"), (kind, response.read(length)))
                        self.assertEqual(1, process.wait(timeout=5))
                release.touch()
                deadline = time.monotonic() + 1
                while not marker.exists() and time.monotonic() < deadline:
                    time.sleep(0.02)
                self.assertFalse(marker.exists(), "Cancelled build child survived its exited leader")
            finally:
                leader_release.touch()
                release.touch()

    def test_cancel_after_command_closes_output_but_keeps_running(self):
        # A quiet wrapper may close both outputs while it continues doing work.
        # The previous worker waited for the leader for up to 30 minutes,
        # ignoring client cancellation after the pipe reached EOF.
        with tempfile.TemporaryDirectory() as folder:
            ready = Path(folder, "ready")
            release = Path(folder, "release")
            marker = Path(folder, "unexpected-write")
            env = dict(os.environ, ASTRA_CANCEL_READY=str(ready),
                       ASTRA_CANCEL_RELEASE=str(release), ASTRA_CANCEL_MARKER=str(marker))
            archive = io.BytesIO()
            with zipfile.ZipFile(archive, "w") as project:
                project.writestr("gradlew", r"""
printf 'closing output\n'
exec >/dev/null 2>&1
: > "$ASTRA_CANCEL_READY"
while [ ! -e "$ASTRA_CANCEL_RELEASE" ]; do sleep 0.05; done
printf 'command survived' > "$ASTRA_CANCEL_MARKER"
""")
            source = archive.getvalue()
            with socket.socket() as listener:
                listener.settimeout(5)
                listener.bind(("127.0.0.1", 0))
                listener.listen(1)
                args = [sys.executable, "-I", "-c", WORKER.read_text(), str(listener.getsockname()[1]), "test"]
                with subprocess.Popen(args, stdin=subprocess.PIPE, env=env) as process:
                    try:
                        process.stdin.write(b"one-use-test-ticket\n")
                        process.stdin.close()
                        sock, _ = listener.accept()
                        with sock, sock.makefile("rb") as response:
                            sock.settimeout(3)
                            self.assertEqual(response.read(19), b"one-use-test-ticket")
                            sock.sendall(struct.pack(">Q", len(source)) + source)
                            kind, length = struct.unpack(">cI", response.read(5))
                            self.assertEqual((b"L", b"closing output\n"), (kind, response.read(length)))
                            deadline = time.monotonic() + 5
                            while not ready.exists() and time.monotonic() < deadline:
                                time.sleep(0.02)
                            self.assertTrue(ready.exists(), "Command did not close its output")
                            # Permit the worker to observe the now-closed pipe.
                            time.sleep(0.25)
                            self.assertIsNone(process.poll(), "Worker finished before cancellation")
                            sock.sendall(b"cancel")
                            kind, length = struct.unpack(">cI", response.read(5))
                            self.assertEqual((b"E", b"Build cancelled"), (kind, response.read(length)))
                        self.assertEqual(1, process.wait(timeout=5))
                    finally:
                        # On assertion failure the old worker can still finish;
                        # never leave the fixture waiting for its 30-minute limit.
                        release.touch()
                self.assertFalse(marker.exists(), "Cancelled command continued to modify files")

    def test_normal_exit_cleans_group_after_child_redirects_output(self):
        # A wrapper can exit while a descendant has closed its inherited
        # output pipe. Returning completion must not leave that child running.
        for exit_code in (0, 9):
            with self.subTest(exit_code=exit_code), tempfile.TemporaryDirectory() as folder:
                ready = Path(folder, "ready")
                release = Path(folder, "release")
                marker = Path(folder, "unexpected-child-write")
                env = dict(os.environ, ASTRA_NORMAL_READY=str(ready),
                           ASTRA_NORMAL_RELEASE=str(release), ASTRA_NORMAL_MARKER=str(marker))
                script = r"""
(
    exec >/dev/null 2>&1
    : > "$ASTRA_NORMAL_READY"
    i=0
    while [ ! -e "$ASTRA_NORMAL_RELEASE" ] && [ "$i" -lt 200 ]; do
        sleep 0.05
        i=$((i+1))
    done
    [ ! -e "$ASTRA_NORMAL_RELEASE" ] || printf 'child survived' > "$ASTRA_NORMAL_MARKER"
) &
while [ ! -e "$ASTRA_NORMAL_READY" ]; do sleep 0.02; done
printf 'wrapper result\n'
""" + f"exit {exit_code}\n"
                try:
                    frames = self.run_worker({"gradlew": script}, profile="test", env=env)
                    self.assertTrue(ready.exists(), "Child never started")
                    self.assertEqual(b"wrapper result\n", b"".join(data for kind, data in frames if kind == b"L"))
                    self.assertEqual(frames[-1], (b"D", b"") if exit_code == 0
                                     else (b"E", b"Build exited with code 9"))
                finally:
                    release.touch()
                deadline = time.monotonic() + 1
                while not marker.exists() and time.monotonic() < deadline:
                    time.sleep(0.02)
                self.assertFalse(marker.exists(), "Build child survived its exited leader")

    def test_normal_exit_cleans_group_while_child_keeps_output_open(self):
        # Regression: an ordinary descendant inheriting stdout used to block
        # completion until the full build timeout, even after the leader exited.
        # Preserve all buffered/split UTF-8 and the real success/failure result.
        for exit_code in (0, 9):
            with self.subTest(exit_code=exit_code), tempfile.TemporaryDirectory() as folder:
                ready = Path(folder, "ready")
                release = Path(folder, "release")
                marker = Path(folder, "unexpected-child-write")
                env = dict(os.environ, ASTRA_HOLD_READY=str(ready),
                           ASTRA_HOLD_RELEASE=str(release), ASTRA_HOLD_MARKER=str(marker))
                script = r"""
(
    : > "$ASTRA_HOLD_READY"
    i=0
    while [ ! -e "$ASTRA_HOLD_RELEASE" ] && [ "$i" -lt 200 ]; do
        sleep 0.05
        i=$((i+1))
    done
    [ ! -e "$ASTRA_HOLD_RELEASE" ] || printf 'child survived' > "$ASTRA_HOLD_MARKER"
) &
while [ ! -e "$ASTRA_HOLD_READY" ]; do sleep 0.02; done
printf 'wrapper result\nfinal \360'
sleep 0.05
printf '\237\214\215'
""" + f"exit {exit_code}\n"
                try:
                    frames = self.run_worker({"gradlew": script}, profile="test", env=env, timeout=8)
                    self.assertTrue(ready.exists(), "Child never started")
                    logs = [data for kind, data in frames if kind == b"L"]
                    self.assertEqual("wrapper result\nfinal 🌍", "".join(x.decode("utf-8") for x in logs))
                    self.assertEqual(frames[-1], (b"D", b"") if exit_code == 0
                                     else (b"E", b"Build exited with code 9"))
                finally:
                    release.touch()
                deadline = time.monotonic() + 1
                while not marker.exists() and time.monotonic() < deadline:
                    time.sleep(0.02)
                self.assertFalse(marker.exists(), "Exited leader left its pipe-holding child alive")

    def test_inherited_ignored_sigchld_preserves_real_exit_result(self):
        frames = self.run_worker({"gradlew": "printf 'real output\n'; exit 9"},
                                 profile="test", ignore_sigchld=True)
        self.assertEqual(frames, [(b"L", b"real output\n"), (b"E", b"Build exited with code 9")])

    def test_unsupported_waitid_refuses_before_launching_project_command(self):
        worker = runpy.run_path(str(WORKER))
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            with mock.patch.object(os, "waitid", None, create=True), \
                    mock.patch.object(subprocess, "Popen") as launch:
                with self.assertRaisesRegex(RuntimeError, "waitid/WNOWAIT"):
                    worker["execute"](None, ["unused"], directory, {}, directory)
                launch.assert_not_called()

    def test_closed_output_still_waits_for_real_command_result(self):
        for exit_code in (0, 9):
            with self.subTest(exit_code=exit_code):
                frames = self.run_worker({"gradlew": f"exec >/dev/null 2>&1\nsleep 0.1\nexit {exit_code}\n"},
                                         profile="test")
                self.assertEqual(frames[-1], (b"D", b"") if exit_code == 0
                                 else (b"E", b"Build exited with code 9"))

    def test_debug_copy_log_and_binary_return(self):
        frames = self.run_worker({"gradlew": """
set -e
echo running "$@"
mkdir -p app/build/outputs/apk/debug
cp fixture.zip app/build/outputs/apk/debug/app-debug.apk
""", "fixture.zip": b"test-binary\x00"})
        self.assertIn(b"assembleDebug", frames[0][1])
        self.assertEqual(frames[-2:], [(b"A", b"test-binary\x00"), (b"D", b"")])

    def test_failure_or_missing_output_never_completes(self):
        for wrapper in ("exit 9", "exit 0"):
            frames = self.run_worker({"gradlew": wrapper})
            self.assertEqual(frames[-1][0], b"E")
            self.assertNotIn(b"A", dict(frames))

    def test_archive_escape_is_rejected_before_command(self):
        frames = self.run_worker({"../gradlew": "echo wrong"})
        self.assertEqual(frames, [(b"E", b"Invalid project path")])

    def test_gradle_test_needs_no_artifact(self):
        frames = self.run_worker({"gradlew": "echo testing"}, profile="test")
        self.assertEqual(frames[-1], (b"D", b""))
        self.assertNotIn(b"A", dict(frames))

    def test_editor_copy_round_trip_preserves_file_content(self):
        with tempfile.TemporaryDirectory() as home:
            Path(home, "code-server").touch(mode=0o700)
            env = dict(os.environ, HOME=home, PATH=home + os.pathsep + os.environ["PATH"])
            name = "src/🪐 résumé '1'.kt"
            frames = self.run_worker({name: "before"}, "editor", env)
            self.assertEqual([kind for kind, _ in frames], [b"W", b"D"])
            directory = frames[0][1].decode()
            file = Path(home, "AstraCode", directory, name)
            self.assertEqual("before", file.read_text())
            changed = "line one\ntext in अगला\r\n".encode()
            file.write_bytes(changed)
            source = WORKER.with_name("editor_read.py").read_text()
            response = subprocess.run(
                [sys.executable, "-I", "-c", source], env=env,
                input=json.dumps([directory, name]), capture_output=True, text=True, timeout=8, check=True,
            )
            digest, body = response.stdout.strip().split(":")
            self.assertEqual(hashlib.sha256(changed).hexdigest(), digest)
            self.assertEqual(changed, base64.b64decode(body, validate=True))
