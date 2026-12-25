"""Classify one fresh emulator UIAutomator dump for the offline smoke journey.

Only the exact unrelated Launcher or System UI Android ANR observed by CI may
provide a recovery tap target. System UI additionally requires matching process
evidence. All other app error dialogs remain failures, not dismissals.
"""
import re
import sys
import xml.etree.ElementTree as ET

STARTER = "dev.astra.starter"
LABEL = "AstraOfflineJourneyVerified"
LAUNCHER_TITLE = "Pixel Launcher isn't responding"
SYSTEM_UI_TITLE = "System UI isn't responding"


def bounds(node):
    match = re.fullmatch(r"\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]",
                         node.get("bounds", ""))
    if not match:
        return None
    x1, y1, x2, y2 = map(int, match.groups())
    return (x1, y1, x2, y2) if 0 <= x1 < x2 <= 10000 and 0 <= y1 < y2 <= 10000 else None


def inside(outer, inner):
    return (outer is not None and inner is not None
            and outer[0] <= inner[0] < inner[2] <= outer[2]
            and outer[1] <= inner[1] < inner[3] <= outer[3])


def is_system(node, resource_id):
    return node.get("package") == "android" and node.get("resource-id") == resource_id


def classify(root):
    if root.tag != "hierarchy" or root.get("rotation") not in {"0", "1", "2", "3"}:
        return "invalid"
    nodes = list(root.iter("node"))
    if not nodes:
        return "invalid"

    # Do not accept a foreground label with a visible app/system error dialog.
    # Recovery is allowed only for one of the two exact Android system ANRs.
    titles = [node for node in nodes if is_system(node, "android:id/alertTitle")]
    error_controls = [node for node in nodes if node.get("package") == "android"
                      and node.get("resource-id", "").startswith("android:id/aerr_")]
    error_titles = [node for node in titles if any(fragment in node.get("text", "").lower()
                    for fragment in ("isn't responding", "is not responding", "keeps stopping", "has stopped"))]
    if error_controls or error_titles:
        if len(titles) != 1 or titles[0].get("text") not in (LAUNCHER_TITLE, SYSTEM_UI_TITLE):
            return "other-anr"
        title = titles[0]
        if title.get("class") != "android.widget.TextView":
            return "other-anr"
        closes = [node for node in error_controls if is_system(node, "android:id/aerr_close")]
        waits = [node for node in error_controls if is_system(node, "android:id/aerr_wait")]
        if len(closes) != 1 or len(waits) != 1 or len(error_controls) != 2:
            return "other-anr"
        close, wait = closes[0], waits[0]
        for node, label in ((close, "Close app"), (wait, "Wait")):
            if not (node.get("text") == label and node.get("class") == "android.widget.Button"
                    and node.get("enabled") == "true" and node.get("clickable") == "true"):
                return "other-anr"
        # Verify the title and both buttons belong to one genuine Android
        # dialog panel; never tap an unrelated coordinate or a spoofed label.
        panels = [node for node in nodes if is_system(node, "android:id/parentPanel")
                  and all(candidate in list(node.iter("node")) for candidate in (title, close, wait))]
        if len(panels) != 1:
            return "other-anr"
        panel = panels[0]
        if any(node.get("package") != "android" for node in panel.iter("node")):
            return "other-anr"
        if not all(inside(bounds(panel), bounds(node)) for node in (title, close, wait)):
            return "other-anr"
        # Launcher may be closed. For System UI, use only Wait, not a
        # process kill or restart of the emulator\'s critical system UI.
        launcher = title.get("text") == LAUNCHER_TITLE
        x1, y1, x2, y2 = bounds(close if launcher else wait)
        kind = "launcher-anr" if launcher else "system-ui-anr"
        return f"{kind} {(x1 + x2) // 2} {(y1 + y2) // 2}"

    if any(node.get("package") == STARTER and node.get("text") == LABEL
           and node.get("class") == "android.widget.TextView" and node.get("enabled") == "true"
           and node.get("visible-to-user", "true") == "true" and bounds(node) is not None
           for node in nodes):
        return "verified"
    return "pending"


def classify_file(path):
    try:
        return classify(ET.parse(path).getroot())
    except (OSError, ET.ParseError, ValueError):
        return "invalid"


APP_PROCESS = re.compile(r"^(?:dev\.astra\.starter|com\.astracode(?:\.[A-Za-z0-9_]+)*)(?::[A-Za-z0-9_.-]+)?$")
APP_TOKEN = re.compile(r"(?<![\w.])(?:dev\.astra\.starter|com\.astracode(?:\.[A-Za-z0-9_]+)*)(?![\w.])")
EVENT = re.compile(r"\bam_(?:anr|crash)\s*:\s*\[[^,\]]*,[^,\]]*,([^,\]]+)")


def app_fault_recorded(lines):
    """A relaunch must not hide a real AstraCode or starter ANR/crash."""
    for line in lines:
        if not re.search(r"\bam_(?:anr|crash)\b", line):
            continue
        event = EVENT.search(line)
        if event:
            if APP_PROCESS.fullmatch(event.group(1).strip().strip('"')):
                return True
        elif APP_TOKEN.search(line):
            # Unexpected event formatting with an application identifier is
            # ambiguous; refuse recovery rather than erase possible evidence.
            return True
    return False


def system_ui_anr_confirmed(lines):
    """Require the latest actual ANR event to identify Android System UI.
    Older or malformed ANR evidence cannot authorize an overlay tap."""
    latest = None
    for line in lines:
        if not re.search(r"\bam_anr\b", line):
            continue
        event = re.search(r"\bam_anr\s*:\s*\[[^,\]]*,[^,\]]*,([^,\]]+)", line)
        latest = event.group(1).strip().strip('"') if event else None
    return latest == "com.android.systemui"


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] in ("--app-faults", "--system-ui-anr"):
        try:
            with open(sys.argv[2], encoding="utf-8", errors="replace") as stream:
                if sys.argv[1] == "--app-faults":
                    print("app-fault" if app_fault_recorded(stream) else "clear")
                else:
                    events = list(stream)
                    print("confirmed" if system_ui_anr_confirmed(events) and not app_fault_recorded(events) else "unverified")
        except OSError:
            print("invalid")
    elif len(sys.argv) == 2:
        print(classify_file(sys.argv[1]))
    else:
        raise SystemExit("Usage: airplane_journey_ui.py <fresh-ui-dump.xml> | --app-faults/--system-ui-anr <event-log>")
