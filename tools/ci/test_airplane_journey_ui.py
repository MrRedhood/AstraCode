import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

if __package__:
    from .airplane_journey_ui import app_fault_recorded, classify, classify_file
else:
    from airplane_journey_ui import app_fault_recorded, classify, classify_file

# Exact relevant attributes and bounds of the unrelated system dialog observed
# by the APK journey. The test changes one attribute at a time to prove refusal.
LAUNCHER = """<hierarchy rotation="0">
<node package="android" resource-id="android:id/parentPanel" bounds="[70,1021][1010,1443]">
 <node package="android" class="android.widget.TextView" resource-id="android:id/alertTitle"
       text="Pixel Launcher isn't responding" bounds="[133,1068][947,1131]" />
 <node package="android" class="android.widget.Button" resource-id="android:id/aerr_close"
       text="Close app" clickable="true" enabled="true" bounds="[70,1170][1010,1296]" />
 <node package="android" class="android.widget.Button" resource-id="android:id/aerr_wait"
       text="Wait" clickable="true" enabled="true" bounds="[70,1296][1010,1422]" />
</node>
</hierarchy>"""
LABEL = ('<node package="dev.astra.starter" class="android.widget.TextView" '
         'enabled="true" text="AstraOfflineJourneyVerified" bounds="[0,80][1080,2300]" />')


def parsed(xml):
    return classify(ET.fromstring(xml))


class AirplaneJourneyUiTest(unittest.TestCase):
    def test_only_exact_system_launcher_can_supply_close_coordinates(self):
        self.assertEqual(parsed(LAUNCHER), "launcher-anr 540 1233")
        for title in ("AstraCode isn't responding", "First app isn't responding",
                      "Pixel Launcher keeps stopping", "Another app isn't responding"):
            with self.subTest(title=title):
                self.assertEqual(parsed(LAUNCHER.replace("Pixel Launcher isn't responding", title)),
                                 "other-anr")

    def test_invalid_spoofed_or_ambiguous_dialog_never_produces_tap(self):
        variants = [
            LAUNCHER.replace('package="android" class="android.widget.TextView"',
                             'package="dev.astra.starter" class="android.widget.TextView"'),
            LAUNCHER.replace('resource-id="android:id/parentPanel"', 'resource-id="other"'),
            LAUNCHER.replace('text="Close app"', 'text="Wait"'),
            LAUNCHER.replace('enabled="true" bounds="[70,1170]', 'enabled="false" bounds="[70,1170]'),
            LAUNCHER.replace('bounds="[70,1170][1010,1296]"', 'bounds="[0,0][10,10]"'),
            LAUNCHER.replace('resource-id="android:id/aerr_wait"', 'resource-id="android:id/aerr_close"'),
            LAUNCHER.replace('resource-id="android:id/aerr_wait"', 'resource-id="android:id/aerr_other"'),
        ]
        for xml in variants:
            with self.subTest(xml=xml):
                self.assertEqual(parsed(xml), "other-anr")

    def test_success_requires_real_visible_label_in_exact_starter_package(self):
        self.assertEqual(parsed('<hierarchy rotation="0">' + LABEL + '</hierarchy>'), "verified")
        for bad in (LABEL.replace("dev.astra.starter", "android"),
                    LABEL.replace("AstraOfflineJourneyVerified", "Wrong label"),
                    LABEL.replace('bounds="[0,80][1080,2300]"', 'bounds="[0,0][0,0]"'),
                    LABEL.replace('enabled="true"', 'enabled="false"'),
                    LABEL.replace('class="android.widget.TextView"', 'class="android.widget.Button"')):
            self.assertEqual(parsed('<hierarchy rotation="0">' + bad + '</hierarchy>'), "pending")

    def test_label_behind_a_real_app_error_does_not_pass(self):
        overlay = LAUNCHER.replace("Pixel Launcher isn't responding", "First app isn't responding")
        self.assertEqual(parsed(overlay.replace("</hierarchy>", LABEL + "</hierarchy>")), "other-anr")

    def test_failed_or_invalid_dump_is_not_evidence(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "dump.xml"
            self.assertEqual(classify_file(path), "invalid")
            path.write_text("<malformed", encoding="utf-8")
            self.assertEqual(classify_file(path), "invalid")
        self.assertEqual(parsed('<hierarchy rotation="0"/>'), "invalid")
        self.assertEqual(parsed("<not-a-ui-dump/>"), "invalid")

    def test_app_fault_events_cannot_be_hidden_by_launcher_recovery(self):
        self.assertFalse(app_fault_recorded([
            "12-24 I am_anr: [0,321,com.google.android.apps.nexuslauncher,1,timeout]",
            "12-24 I am_anr: [0,321,com.google.android.apps.nexuslauncher,1,other com.astracode]",
        ]))
        for process in ("dev.astra.starter", "dev.astra.starter:worker", "com.astracode",
                        "com.astracode.preview11", "com.astracode.standalone:worker"):
            for tag in ("am_anr", "am_crash"):
                with self.subTest(process=process, tag=tag):
                    self.assertTrue(app_fault_recorded([f"12-24 I {tag}  : [0,999,{process},1,fixture]"]))
        self.assertTrue(app_fault_recorded(["unexpected am_anr format for dev.astra.starter"]))
        self.assertFalse(app_fault_recorded(["unrelated log mention dev.astra.starter"]))


if __name__ == "__main__":
    unittest.main()
