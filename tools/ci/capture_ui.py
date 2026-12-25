"""Capture sample screens on the disposable, empty Actions emulator."""
import re
import subprocess
import time
from pathlib import Path
from xml.etree import ElementTree

DEST = Path("ui-preview")
PACKAGE = "com.astracode"


def adb(*args, timeout=35):
    return subprocess.check_output(["adb", *map(str, args)], timeout=timeout)


def screen(label, expected=None):
    # UIAutomator can report success with no root during a window transition.
    # A previous screen's XML must never be reused to choose a tap target.
    for attempt in range(5):
        time.sleep(1.1)
        path = f"/sdcard/astra-{time.monotonic_ns()}.xml"
        try:
            adb("shell", "uiautomator", "dump", path)
            tree = ElementTree.fromstring(adb("exec-out", "cat", path))
            nodes = [n for n in tree.iter() if n.get("package") == PACKAGE]
            if not nodes or (expected and not any(
                expected in (n.get("text"), n.get("content-desc")) for n in nodes
            )):
                continue
            (DEST / (label + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
            return tree
        except (ElementTree.ParseError, subprocess.SubprocessError) as error:
            print(f"{label} — UI snapshot {attempt + 1} unavailable ({error})")
        finally:
            adb("shell", "rm", "-f", path)
    raise RuntimeError(f"Could not capture {label} with {expected or PACKAGE} visible")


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
    home = screen("home", "New Project")
    for name, control in (("menu", "Open editor drawer"), ("chat", "Chat"), ("create", "New Project")):
        # These are the unmodified clean-workspace screenshots. The project
        # screenshots below use the actual instrumented starter flow.
        tap(home, control)
        current = screen(name, {"menu": "Terminal", "chat": "Models", "create": "Scaffold"}[name])
        if name == "menu":
            tap(current, "Terminal")
            terminal = screen("termux", "Quick Run")
            tap(terminal, "Quick Run")
            terminal = screen("terminal", "Run")
            tap(terminal, "Run")
            screen("terminal")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
            home = screen("home", "New Project")
            tap(home, "Open editor drawer")
            drawer = screen("menu", "Settings")
            tap(drawer, "Settings")
            screen("settings", "Settings")
        elif name == "chat":
            tap(current, "Models")
            screen("models")
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(1)
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)


def capture_chat():
    adb("shell", "wm", "size", "864x1536")
    adb("install", "-r", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    result = adb("shell", "am", "instrument", "-w", "-e", "captureSample", "true", "-e", "class",
                 PACKAGE + ".app.AiChatScreenUiTest#restoredResponseDisplaysActivityAndRichText",
                 PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner")
    if b"OK (1 test)" not in result:
        raise RuntimeError(result.decode(errors="replace")[-850:])
    adb("pull", "/sdcard/Android/data/" + PACKAGE + "/files/sample-chat.png", DEST / "sample-chat.png")


WORKSPACE_CAPTURES = ("home-project", "project", "project-tree", "editor", "wide", "editor-restored", "build", "preview")


def capture_workspace():
    """Run the real managed Web-starter UI test with screenshot-only checkpoints."""
    adb("shell", "wm", "size", "864x1536")
    adb("shell", "wm", "density", "320")
    adb("install", "-r", "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk")
    device_dir = "/sdcard/Android/data/" + PACKAGE + "/files/"
    # This path belongs solely to the disposable test fixture. Remove exact
    # prior names, so a failed attempt can never reuse an earlier screenshot.
    for name in WORKSPACE_CAPTURES:
        adb("shell", "rm", "-f", device_dir + name + ".png")
        (DEST / (name + ".png")).unlink(missing_ok=True)
    result = b""
    invocation_error = None
    try:
        result = adb("shell", "am", "instrument", "-w", "-e", "captureWorkspaceScreens", "true",
                     "-e", "class", PACKAGE + ".app.MainActivityUiTest#webStarterCanBeFilteredAndRecoveryOpensWhileEditing",
                     PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner", timeout=120)
    except subprocess.SubprocessError as error:
        invocation_error = error
    missing = []
    for name in WORKSPACE_CAPTURES:
        local = DEST / (name + ".png")
        try:
            adb("pull", device_dir + name + ".png", local)
            if not local.is_file() or local.stat().st_size <= 8:
                raise OSError("Screenshot is empty")
            with local.open("rb") as stream:
                if stream.read(8) != b"\x89PNG\r\n\x1a\n":
                    raise OSError("Screenshot is not PNG")
        except (subprocess.SubprocessError, OSError) as error:
            local.unlink(missing_ok=True)
            print(f"Missing real workspace capture {name}: {error}")
            missing.append(name)
    if invocation_error or b"OK (1 test)" not in result or missing:
        raise RuntimeError("Workspace screenshot coverage incomplete (missing: " +
                           (", ".join(missing) or "none") + "). " +
                           (str(invocation_error) if invocation_error else result.decode(errors="replace")[-1200:]))
    print("Verified real managed Web project captures: " + ", ".join(WORKSPACE_CAPTURES))


if __name__ == "__main__":
    DEST.mkdir(exist_ok=True)
    errors = []
    for capture in (main, capture_chat, capture_workspace):
        try:
            capture()
        except Exception as error:
            # Keep successfully rendered routes for inspection, but annotate
            # missing coverage rather than pretending a complete capture.
            print(f"::error::{capture.__name__}: {error}")
            errors.append(capture.__name__)
    if errors:
        raise RuntimeError("Incomplete screenshot coverage: " + ", ".join(errors))
