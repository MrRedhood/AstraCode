import hashlib
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JARS = {
    "antlr4-runtime-4.11.1.jar": (324039, "e06c6553c1ccc14d36052ec4b0fc6f13b808cf957b5b1dc3f61bf401996ada59"),
    "checker-qual-3.21.2.jar": (222142, "7e8554c902b9b839e61396cfe3a64c84ecabfb8eb652c410bfd8e4f5c1a8ece8"),
    "snakeyaml-engine-2.9.jar": (294658, "2f7a957461b6d70c0005e2c35b78a1c97bef6c446704c0ee9393ce98e4958ba8"),
    "tomlj-1.1.1.jar": (179432, "383b7c66966c42ee4913ec977a7b6573631866bddc5318ec4a6215b688dd0d6c"),
}


class VendoredParserDependenciesTest(unittest.TestCase):
    def test_exact_maven_artifacts_and_notices(self):
        libs = ROOT / "app/libs/parsers"
        notice = (ROOT / "app/src/main/assets/licenses/advanced-preview-parsers.txt").read_text(
            encoding="utf-8"
        )
        self.assertEqual(set(JARS), {jar.name for jar in libs.glob("*.jar")})
        for name, (length, digest) in JARS.items():
            with self.subTest(artifact=name):
                path = libs / name
                data = path.read_bytes()
                self.assertEqual(length, len(data))
                self.assertEqual(digest, hashlib.sha256(data).hexdigest())
                with zipfile.ZipFile(path) as jar:
                    self.assertIsNone(jar.testzip())
                    self.assertTrue(any(member.endswith(".class") for member in jar.namelist()))
                self.assertIn(name, notice)
                self.assertIn(digest, notice)
        self.assertIn("Apache License", notice)
        self.assertIn("Redistribution and use in source and binary forms", notice)
        self.assertIn("MIT License", notice)


if __name__ == "__main__":
    unittest.main()
