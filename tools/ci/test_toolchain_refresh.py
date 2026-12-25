"""Exercise the actual managed signed-index refresh using a private fake APT runner."""
from pathlib import Path
import os
import subprocess
import shutil
import time
import tempfile
import unittest

SHELL = Path(__file__).resolve().parents[2] / "app/src/main/assets/astracode.bash"
PRIMARY = "deb https://packages.termux.dev/apt/termux-main stable main"
ALTERNATE = "deb https://packages-cf.termux.dev/apt/termux-main stable main"


class ToolchainRefreshTest(unittest.TestCase):
    def fixture(self, root, source=PRIMARY, success=ALTERNATE, extra=False):
        prefix = root / "prefix"
        (prefix / "bin").mkdir(parents=True)
        (prefix / "etc/apt/sources.list.d").mkdir(parents=True)
        (prefix / "var/lib/apt").mkdir(parents=True)
        sources = prefix / "etc/apt/sources.list"
        sources.write_text(source + "\n")
        if extra:
            (prefix / "etc/apt/sources.list.d/custom.list").write_text("deb https://example.org/apt stable main\n")
        apt = prefix / "bin/apt-get"
        apt.write_text("""#!/bin/bash
set -eu
[[ " $* " == *" APT::Update::Error-Mode=any "* && " $* " == *" update " ]] || exit 19
current=$(cat "$PREFIX/etc/apt/sources.list")
printf '%s\n' "$current" >> "$PREFIX/attempts"
[[ $current == "$SUCCESS_SOURCE" ]]
""")
        apt.chmod(0o700)
        env = dict(os.environ, PREFIX=str(prefix), HOME=str(root), ASTRA_APK="", SUCCESS_SOURCE=success)
        result = subprocess.run(["bash", "-c", 'source "$1"; _astra_signed_update update', "test", str(SHELL)],
                                env=env, text=True, capture_output=True, timeout=20)
        return prefix, sources, result

    def test_known_mirror_recovers_authenticated_update(self):
        with tempfile.TemporaryDirectory() as folder:
            prefix, sources, result = self.fixture(Path(folder))
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(ALTERNATE + "\n", sources.read_text())
            self.assertEqual([PRIMARY, ALTERNATE], (prefix / "attempts").read_text().splitlines())
            self.assertTrue((prefix / "var/lib/apt/astra-update").is_file())

    def test_exhausted_mirrors_restore_source_without_success_marker(self):
        with tempfile.TemporaryDirectory() as folder:
            prefix, sources, result = self.fixture(Path(folder), success="")
            self.assertNotEqual(0, result.returncode)
            self.assertEqual(PRIMARY + "\n", sources.read_text())
            self.assertEqual(4, len((prefix / "attempts").read_text().splitlines()))
            self.assertFalse((prefix / "var/lib/apt/astra-update").exists())

    def test_custom_or_additional_repository_is_never_replaced(self):
        for source, extra in [("deb https://example.org/apt stable main", False), (PRIMARY, True)]:
            with self.subTest(source=source, extra=extra), tempfile.TemporaryDirectory() as folder:
                prefix, sources, result = self.fixture(Path(folder), source=source, extra=extra)
                self.assertNotEqual(0, result.returncode)
                self.assertEqual(source + "\n", sources.read_text())
                self.assertEqual([source], (prefix / "attempts").read_text().splitlines())
                self.assertFalse((prefix / "var/lib/apt/astra-update").exists())


    def test_package_operations_keep_selected_jdk_and_sdk_paths(self):
        # Run the shipped shell functions in a private fixture. Substitute only
        # the fixed Android private native prefix, which does not exist on CI.
        # No real package manager, downloads, or system paths are modified.
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            native = root / "tx"
            prefix = native / "usr"
            core = root / "core"
            home = root / "home"
            (prefix / "bin").mkdir(parents=True)
            (prefix / "var/lib/apt").mkdir(parents=True)
            (core / "bin").mkdir(parents=True)
            home.mkdir()
            (home / ".astra-jdk").write_text("17\n")
            (prefix / "var/lib/apt/astra-update").write_text(str(int(time.time())) + "\n")
            for name in ("date", "cat", "rm"):
                (core / "bin" / name).symlink_to(shutil.which(name))
            for version in (17, 21):
                javac = prefix / f"lib/jvm/java-{version}-openjdk/bin/javac"
                javac.parent.mkdir(parents=True)
                javac.write_text("#!/bin/bash\nexit 0\n")
                javac.chmod(0o700)
            # Both package-manager paths must actually inherit the selected JDK
            # and SDK search paths. The update deliberately fails to exercise
            # the early-return path, before a final activation could repair it.
            runner = """#!/bin/bash
[[ "$JAVA_HOME" == "$PREFIX/lib/jvm/java-17-openjdk" ]] || exit 31
[[ "$(command -v javac)" == "$JAVA_HOME/bin/javac" ]] || exit 32
[[ ":$PATH:" == *":$HOME/android-sdk/platform-tools:"* ]] || exit 33
if [[ " $* " == *" update " ]]; then
    printf '%s\\n' update >> "$HOME/attempts"
    exit 19
fi
printf '%s\\n' "$1" >> "$HOME/attempts"
printf '%s\\n' "$1"
"""
            for name in ("apt-get", "apt-cache"):
                executable = prefix / "bin" / name
                executable.write_text(runner)
                executable.chmod(0o700)
            script = root / "astracode.bash"
            script.write_text(SHELL.read_text().replace("/data/data/com.astracode/tx", str(native)))
            env = dict(os.environ, HOME=str(home), PREFIX=str(prefix), ASTRA_CORE=str(core), ASTRA_APK="fixture.apk")
            result = subprocess.run(["bash", "-c", """
set -u
source "$1"
verify() {
    [[ "$JAVA_HOME" == "$PREFIX/lib/jvm/java-17-openjdk" ]] &&
    [[ "$(command -v javac)" == "$JAVA_HOME/bin/javac" ]] &&
    [[ ":$PATH:" == *":$HOME/android-sdk/platform-tools:"* ]] &&
    [[ ":$PATH:" == *":$HOME/android-sdk/cmdline-tools/latest/bin:"* ]]
}
verify || exit 101
pkg search fixture || exit 102
verify || exit 103
pkg install -y fixture || exit 104
verify || exit 105
if apt-get update; then exit 106; fi
verify || exit 107
""", "test", str(script)], env=env, text=True, capture_output=True, timeout=20)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(["search", "install"], result.stdout.splitlines())
            self.assertEqual(["search", "install", "update"], (home / "attempts").read_text().splitlines())
