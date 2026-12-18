"""Exercise the exact file reader used in the code-server round trip."""
import base64
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

READER = Path(__file__).resolve().parents[2] / "app/src/main/assets/editor_read.py"


class EditorReadTest(unittest.TestCase):
    def setUp(self):
        home = tempfile.TemporaryDirectory()
        self.addCleanup(home.cleanup)
        self.project = "project-abc_123"
        self.env = dict(os.environ, HOME=home.name)
        self.root = Path(home.name, "AstraCode", self.project)
        self.root.mkdir(parents=True)

    def read(self, path, project=None):
        return subprocess.run(
            [sys.executable, "-I", "-c", READER.read_text()],
            input=json.dumps([project or self.project, path]), env=self.env,
            text=True, capture_output=True, timeout=5,
        )

    def test_read_preserves_line_endings_unicode_and_empty_files(self):
        for data in (b"", "🪐 सूत्र\r\n".encode(), b"A" * 32768):
            path = "src /notes for 'test'.kt"
            (self.root / path).parent.mkdir(exist_ok=True)
            (self.root / path).write_bytes(data)
            result = self.read(path)
            self.assertEqual(0, result.returncode, result.stderr)
            checksum, encoded = result.stdout.strip().split(":")
            self.assertEqual(hashlib.sha256(data).hexdigest(), checksum)
            self.assertEqual(data, base64.b64decode(encoded, validate=True))

    def test_only_an_existing_regular_text_file_in_the_copy_is_read(self):
        (self.root / "docs").mkdir()
        file = self.root / "docs" / "file"
        file.write_text("data")
        (self.root / "alias").symlink_to(file)
        (self.root / "nested").symlink_to(file.parent, target_is_directory=True)
        for path in ("docs", "alias", "nested/file", "../file", "/file", "missing"):
            result = self.read(path)
            self.assertNotEqual(0, result.returncode, path)
            self.assertFalse(result.stdout)
        self.assertNotEqual(0, self.read("docs/file", "../" + self.project).returncode)
        for data in (b"\x00binary", b"\xff", b"x" * 32769):
            file.write_bytes(data)
            result = self.read("docs/file")
            self.assertNotEqual(0, result.returncode)
            self.assertFalse(result.stdout)
