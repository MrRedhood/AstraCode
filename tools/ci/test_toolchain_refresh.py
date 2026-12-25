"""Exercise the actual managed signed-index refresh using a private fake APT runner."""
from pathlib import Path
import os
import subprocess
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
