"""Capture sample screens on the disposable, empty Actions emulator."""
import re
import subprocess
import time
from pathlib import Path
from xml.etree import ElementTree

DEST = Path("ui-preview")
PACKAGE = "com.astracode"


def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], timeout=35)


def screen(label):
    time.sleep(1.1)
    adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
    tree = ElementTree.fromstring(adb("exec-out", "cat", "/sdcard/window.xml"))
    if not any(node.get("package") == PACKAGE for node in tree.iter()):
        raise RuntimeError("Expected AstraCode in the foreground")
    (DEST / (label + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
    return tree


def tap(tree, text):
    for node in tree.iter():
        if text in (node.get("text"), node.get("content-desc")) and node.get("package") == PACKAGE:
            x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            adb("shell", "input", "tap", (x + right) // 2, (y + bottom) // 2)
            return
    raise RuntimeError("Control missing " + text)


def main():
    DEST.mkdir(exist_ok=True)
    adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
    adb("shell", "wm", "size", "864x1536")
    adb("shell", "wm", "density", "360")
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/com.astracode.app.MainActivity")
    time.sleep(4)
    home = screen("home")
    for name, control in (("menu", "Open editor drawer"), ("chat", "Chat"), ("create", "New Project"),
                          ("files", "Projects")):
        tap(home, control)
        current = screen(name)
        if name == "menu":
            tap(current, "Terminal")
            screen("terminal")
        elif name == "chat":
            tap(current, "Models")
            screen("models")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
        if name != "files":
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)


if __name__ == "__main__":
    main()
