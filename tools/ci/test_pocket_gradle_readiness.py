"""Real Gradle fixture for the exact bundled offline artifact-readiness task.
Never bootstrap a distribution or contact a repository outside the temporary directory.
"""
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
INIT = ROOT / "app/src/main/assets/pocket-dependency-readiness.gradle"


def cached_gradle():
    props = (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text()
    match = re.search(r"/gradle-([0-9]+(?:\.[0-9]+){1,2})-(bin|all)\.zip", props)
    if not match or not shutil.which("java"):
        return None
    version, kind = match.groups()
    home = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
    candidates = sorted(home.glob(f"wrapper/dists/gradle-{version}-{kind}/*/gradle-{version}/bin/gradle"))
    return next((path for path in candidates if path.is_file()), None)


class PocketGradleArtifactReadinessTest(unittest.TestCase):
    def test_local_payload_resolution_and_missing_payload(self):
        gradle = cached_gradle()
        if gradle is None:
            self.skipTest("Exact Gradle distribution already cached by normal setup is required")
        self.assertTrue(INIT.is_file())
        with tempfile.TemporaryDirectory(prefix="astra-gradle-readiness-fixture-") as directory:
            root = Path(directory)
            app = root / "app"
            app.mkdir()
            (root / "settings.gradle").write_text("rootProject.name='readiness-fixture'\ninclude ':app'\n")
            repo = root / "repo"
            for package in ("present", "metadata-only"):
                module = repo / "fixture" / package / "1.0"
                module.mkdir(parents=True)
                (module / f"{package}-1.0.pom").write_text(
                    "<project><modelVersion>4.0.0</modelVersion>"
                    f"<groupId>fixture</groupId><artifactId>{package}</artifactId>"
                    "<version>1.0</version><packaging>jar</packaging></project>"
                )
            with zipfile.ZipFile(repo / "fixture/present/1.0/present-1.0.jar", "w") as jar:
                jar.writestr("fixture.txt", "real local dependency bytes")
            with zipfile.ZipFile(app / "local.jar", "w") as jar:
                jar.writestr("fixture.txt", "real local file dependency")

            def configure(extra):
                (app / "build.gradle").write_text(
                    "repositories { maven { url = uri(rootProject.file('repo')) } }\n"
                    "configurations {\n"
                    "  debugCompileClasspath { canBeResolved = true; canBeConsumed = false }\n"
                    "  debugRuntimeClasspath { canBeResolved = true; canBeConsumed = false }\n"
                    "  debugUnitTestRuntimeClasspath { canBeResolved = true; canBeConsumed = false }\n"
                    "}\n"
                    "dependencies {\n"
                    "  debugCompileClasspath 'fixture:present:1.0'\n"
                    "  debugRuntimeClasspath 'fixture:present:1.0'\n"
                    f"  debugRuntimeClasspath {extra}\n"
                    "}\n"
                )

            def run(*args):
                env = dict(os.environ, GRADLE_USER_HOME=str(root / "gradle-home"))
                return subprocess.run(
                    ["sh", str(gradle), "--offline", "--no-daemon", "--no-configuration-cache",
                     "--no-build-cache", "--console=plain", "--max-workers=1", *args],
                    cwd=root, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                    text=True, timeout=150, check=False,
                )

            def probe():
                return run("--init-script", str(INIT), ":app:astraOfflineArtifactReadiness")

            configure("files('local.jar')")
            ready = probe()
            self.assertEqual(ready.returncode, 0, ready.stdout[-5000:])
            markers = [line for line in ready.stdout.splitlines()
                       if line.startswith("ASTRA_DEPENDENCY_ARTIFACTS_OK:")]
            self.assertEqual(markers, [
                "ASTRA_DEPENDENCY_ARTIFACTS_OK:debugCompileClasspath:1",
                "ASTRA_DEPENDENCY_ARTIFACTS_OK:debugRuntimeClasspath:2",
                "ASTRA_DEPENDENCY_ARTIFACTS_OK:debugUnitTestRuntimeClasspath:0",
            ])

            # Gradle's graph report accepts a nonexistent file dependency. A payload probe must not.
            configure("files('absent.jar')")
            graph = run(":app:dependencies", "--configuration", "debugRuntimeClasspath")
            self.assertEqual(graph.returncode, 0, graph.stdout[-5000:])
            missing_file = probe()
            self.assertNotEqual(missing_file.returncode, 0, missing_file.stdout[-5000:])
            self.assertNotIn("ASTRA_DEPENDENCY_ARTIFACTS_OK:debugRuntimeClasspath:", missing_file.stdout)

            # A local Maven module can have metadata but no jar. Strict artifact resolution must fail.
            configure("'fixture:metadata-only:1.0'")
            missing_module = probe()
            self.assertNotEqual(missing_module.returncode, 0, missing_module.stdout[-5000:])
            self.assertNotIn("ASTRA_DEPENDENCY_ARTIFACTS_OK:debugRuntimeClasspath:", missing_module.stdout)


if __name__ == "__main__":
    unittest.main()
