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


def tap(tree, text, *, last=False):
    nodes = list(tree.iter())
    for node in reversed(nodes) if last else nodes:
        if text in (node.get("text"), node.get("content-desc")) and node.get("package") == PACKAGE:
            x, y, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
            adb("shell", "input", "tap", (x + right) // 2, (y + bottom) // 2)
            return
    raise RuntimeError("Control missing " + text)


def main():
    DEST.mkdir(exist_ok=True)
    adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
    adb("shell", "wm", "size", "864x1536")
    adb("shell", "wm", "density", "320")
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/com.astracode.app.MainActivity")
    time.sleep(4)
    home = screen("home")
    for name, control in (("menu", "Open editor drawer"), ("chat", "Chat"), ("create", "New Project"),
                          ("files", "Projects")):
        tap(home, control)
        current = screen(name)
        if name == "menu":
            tap(current, "Terminal")
            terminal = screen("terminal")
            tap(terminal, "Run")
            screen("terminal")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
            tap(home, "Open editor drawer")
            profile = screen("menu")
            tap(profile, "Local profile")
            screen("settings")
        elif name == "chat":
            tap(current, "Models")
            screen("models")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
        elif name == "files":
            tap(current, "Open workspace explorer")
            screen("tree")
        if name != "files":
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)


    # Exercise the current UI through a real starter on the disposable emulator.
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1)
    tap(current, "Home")
    time.sleep(1)
    tap(home, "New Project")
    form = screen("create")
    tap(form, "Web")
    field = next(node for node in form.iter() if node.get("class") == "android.widget.EditText")
    x, y, right, bottom = map(int, re.findall(r"\d+", field.get("bounds")))
    adb("shell", "input", "tap", (x + right) // 2, (y + bottom) // 2)
    time.sleep(1)
    adb("shell", "input", "text", "Aurora")
    time.sleep(1)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ready = screen("starter")
    # The same label also appears in the non-interactive page heading.
    tap(ready, "Create Project", last=True)
    time.sleep(2)
    opened = screen("home-project")
    tap(opened, "Projects")
    project = screen("project")
    tap(project, "Open workspace explorer")
    screen("project-tree")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1)
    tap(project, "index.html")
    screen("editor")
    adb("shell", "wm", "size", "1514x1536")
    time.sleep(3)
    wide = screen("wide")
    if not any(node.get("text") == "Explorer" for node in wide.iter()):
        raise RuntimeError("Editor did not adapt to the expanded window")


def capture_chat():
    adb("shell", "wm", "size", "864x1536")
    adb("install", "-r", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    result = adb("shell", "am", "instrument", "-w", "-e", "captureSample", "true", "-e", "class",
                 PACKAGE + ".app.AiChatScreenUiTest#restoredResponseDisplaysActivityAndRichText",
                 PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner")
    if b"OK (1 test)" not in result:
        raise RuntimeError(result.decode(errors="replace")[-850:])
    adb("pull", "/sdcard/Android/data/" + PACKAGE + "/files/sample-chat.png", DEST / "sample-chat.png")


if __name__ == "__main__":
    try:
        main()
    finally:
        capture_chat()
