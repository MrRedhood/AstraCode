"""Verify the default launcher mark is safe for adaptive and themed icon masks."""
import math
from pathlib import Path
import re
import unittest
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2] / "app/src/main"
ANDROID = "{http://schemas.android.com/apk/res/android}"


def android(element, key):
    return element.attrib[ANDROID + key]


def read_resource(path):
    return ET.parse(ROOT / "res" / path).getroot()


def polygon_vertices(data):
    # The five mark facets are deliberately simple filled absolute polygons.
    # Their line segments remain inside a convex safe circle when all vertices do.
    tokens = re.findall(r"[MLHVZ]|-?\d+(?:\.\d+)?", data)
    assert re.sub(r"[\s,]+", "", data) == "".join(tokens)
    points = []
    x = y = 0.0
    i = 0
    while i < len(tokens):
        op = tokens[i]
        i += 1
        if op in ("M", "L"):
            x, y = map(float, tokens[i:i + 2])
            i += 2
        elif op == "H":
            x = float(tokens[i])
            i += 1
        elif op == "V":
            y = float(tokens[i])
            i += 1
        elif op == "Z":
            continue
        else:
            raise AssertionError("Unsupported icon facet operation: " + op)
        points.append((x, y))
    return points


class LauncherResourcesTest(unittest.TestCase):
    def test_adaptive_and_themed_mask_resource_wiring(self):
        manifest = ET.parse(ROOT / "AndroidManifest.xml").getroot()
        app = manifest.find("application")
        self.assertEqual("@mipmap/ic_launcher", android(app, "icon"))
        self.assertEqual("@mipmap/ic_launcher", android(app, "roundIcon"))
        for version in (26, 33):
            icon = read_resource(f"mipmap-anydpi-v{version}/ic_launcher.xml")
            self.assertEqual("adaptive-icon", icon.tag)
            for part in ("background", "foreground"):
                self.assertEqual("@drawable/astra_workstation_" + part,
                                 android(icon.find(part), "drawable"))
            if version >= 33:
                self.assertEqual("@drawable/astra_workstation_monochrome",
                                 android(icon.find("monochrome"), "drawable"))
            else:
                self.assertIsNone(icon.find("monochrome"))

    def test_launcher_facets_fit_safe_circle_and_monochrome_is_same_mark(self):
        vectors = {part: read_resource(f"drawable/astra_workstation_{part}.xml")
                   for part in ("background", "foreground", "monochrome")}
        for part, vector in vectors.items():
            self.assertEqual("vector", vector.tag, part)
            self.assertEqual("108dp", android(vector, "width"))
            self.assertEqual("108dp", android(vector, "height"))
            self.assertEqual(108.0, float(android(vector, "viewportWidth")))
            self.assertEqual(108.0, float(android(vector, "viewportHeight")))
        background = vectors["background"].find("path")
        self.assertEqual("M0,0H108V108H0Z", android(background, "pathData"))
        fore = vectors["foreground"].findall("path")
        mono = vectors["monochrome"].findall("path")
        self.assertEqual(5, len(fore))
        self.assertEqual([android(path, "pathData") for path in fore],
                         [android(path, "pathData") for path in mono])
        for path in mono:
            self.assertEqual("#FFFFFF", android(path, "fillColor"))
        for path in fore:
            self.assertNotIn(ANDROID + "strokeWidth", path.attrib)
            points = polygon_vertices(android(path, "pathData"))
            self.assertGreaterEqual(len(points), 4)
            for x, y in points:
                self.assertLessEqual(math.hypot(x - 54.0, y - 54.0), 33.0,
                                     f"Icon facet exceeds circular safe region: {(x, y)}")


if __name__ == "__main__":
    unittest.main()
