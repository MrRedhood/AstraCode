"""Exercise actual owner-signed, non-debuggable release Toolchains and Quick Run.

No debug APK, instrumentation APK, adb root, run-as, private signing secret,
or fixture package database is used. All acquisition/restore occurs inside the
real app on the disposable main-push Android 13 emulator. Standard proves
pinned SDK *archives* and the intentional native-package limitation; Direct
also proves real authenticated native JDK/Android package installs and execution.
"""
import base64
from pathlib import Path
import os
import re
import shlex
import subprocess
import sys
import time
from xml.etree import ElementTree as ET
# The script runs both by path in APK jobs and as a package during Systems
# unittest discovery. Choose the appropriate import without masking errors.
if __package__:
    from . import test_direct_upgrade as ui
else:
    import test_direct_upgrade as ui

SDK_MANAGER = "Android SDK 36 manager"
SDK_COMPONENTS = ("platforms/android-36", "build-tools/36.0.0")
SDK_RECEIPT = "Pinned archive verified and cached. Restore it with the SDK manager when ready."
APT_RECEIPT = "Installed and verified package status."
JDK_MARKER = "ASTRA_OWNER_JDK_OK"
SDK_PLATFORM_MARKER = "P_OK"
MAX_QUICK_RUN_INPUT = 72
APK_PATHS = {
    "direct": Path("owner-dist/AstraCode-direct-release.apk"),
    "standard": Path("owner-dist/AstraCode-release.apk"),
}


def label(nodes, name, *, contains=False, enabled=True):
    return ui.choose_label(nodes, name, contains=contains, enabled=enabled, prefer_clickable=True)


def fresh(timeout=45):
    return ui.wait_for(lambda nodes: nodes if nodes else None,
                       "live app controls", timeout)


def swipe(nodes, direction):
    containers = [n for n in nodes if n.get("scrollable") == "true" and ui.node_bounds(n)]
    ui.require(containers, "Toolchains page has no scrollable surface")
    container = max(containers, key=lambda n: (ui.node_bounds(n)[2] - ui.node_bounds(n)[0]) *
                    (ui.node_bounds(n)[3] - ui.node_bounds(n)[1]))
    left, top, right, bottom = ui.node_bounds(container)
    x = (left + right) // 2
    delta = bottom - top
    ui.require(delta >= 120, "Toolchains scrolling surface too small")
    y1, y2 = (top + 4 * delta // 5, top + delta // 5)
    if direction == "up":
        y1, y2 = y2, y1
    ui.adb("shell", "input", "swipe", x, y1, x, y2, 440)
    time.sleep(.5)


def scroll_find(name, *, direction="down", contains=False, enabled=True, attempts=20, timeout=45):
    for _ in range(attempts):
        nodes = fresh(timeout)
        found = label(nodes, name, contains=contains, enabled=enabled)
        if found is not None:
            return found
        swipe(nodes, direction)
    # Use the same bounded diagnostics as the historical upgrade test.
    return ui.wait_for(lambda nodes: label(nodes, name, contains=contains, enabled=enabled), name, 5)


def tap_scroll(name, **kwargs):
    ui.tap_node(scroll_find(name, **kwargs))


def top(expanded, timeout=45):
    name = ("Hide " if expanded else "") + SDK_MANAGER
    return scroll_find(name, direction="up", timeout=timeout, enabled=False)


def card_target(nodes, target, phase, receipt=None):
    """Require the actual phase/receipt below the selected transfer identity.

    A same-name tool row elsewhere on the screen does not establish success,
    and an old completed APT receipt may not satisfy a new package action.
    Bounds are measured in the current UI, not stale or guessed tap pixels.
    """
    labels = [n for n in nodes if ui.named(n, target)]
    phases = [n for n in nodes if ui.named(n, phase)]
    receipts = [n for n in nodes if receipt is None or ui.named(n, target + " · " + receipt)]
    result = []
    for name in labels:
        nb = ui.node_bounds(name)
        if not nb:
            continue
        for state in phases:
            sb = ui.node_bounds(state)
            if not sb or not 0 <= sb[1] - nb[3] < 240:
                continue
            if receipt is None:
                result.append(state)
                continue
            for evidence in receipts:
                eb = ui.node_bounds(evidence)
                if eb and 0 <= eb[1] - sb[3] < 320:
                    result.append(state)
    return result[0] if len(result) == 1 else None


def transfer(target, receipt, *, sdk):
    # A real network acquisition may take time, and changing progress can make
    # UIAutomator temporarily unavailable. Once the card settles use actual
    # current layout, never stale screen data.
    top(sdk, timeout=25 * 60)
    # One shared transfer card is above the SDK manager in the actual
    # Toolchains surface. Move toward the top using current viewport bounds.
    for _ in range(2):
        swipe(fresh(25 * 60), "up")
    def completed(nodes):
        if card_target(nodes, target, "Needs attention") is not None:
            observed = [v[:180] for n in nodes for v in ui.labels(n) if v]
            raise RuntimeError(f"Actual {target} transfer failed: {observed[:35]}")
        # The completed receipt now includes the exact owning tool label.
        # This is also useful to screen-reader users who see a settled operation.
        return label(nodes, target + " · " + receipt, enabled=False)
    deadline = time.monotonic() + 25 * 60
    last = []
    while time.monotonic() < deadline:
        try:
            last = fresh(max(1, min(60, int(deadline - time.monotonic()))))
        except RuntimeError:
            ui.require(ui.adb("shell", "pidof", ui.PACKAGE).strip(), "Release app exited during transfer")
            continue
        result = completed(last)
        if result is not None:
            break
        # During acquisition do not scroll away from a live progress card;
        # once settled, its identity and phase remain stable. If the receipt
        # happens to be clipped at the lower edge, reveal it using a fresh
        # measured scroll surface rather than stale button coordinates.
        if label(last, "Completed", enabled=False) is not None:
            swipe(last, "down")
        time.sleep(1)
    else:
        ui.wait_for(completed, f"{target} exact completed transfer receipt", 5)
    print("Verified actual in-app transfer: " + target, flush=True)


def sdk_component(component):
    top(True)
    tap_scroll("Download " + component)
    ui.find_label("Download " + component + "?")
    ui.tap("Accept and download")
    transfer("Android SDK " + component, SDK_RECEIPT, sdk=True)
    tap_scroll("Restore cached " + component)
    ui.find_label("Restore verified cached Android SDK component?")
    ui.tap("Accept and restore locally")
    # Restoration runs locally and is bounded by the verified ZIP extractor.
    # The report is anchored below the dedicated SDK manager. Wait for the
    # original Restore action to be enabled again, then read exact result.
    restore = "Restore cached " + component
    top(True, timeout=180)
    scroll_find(restore, enabled=False, timeout=180)
    ui.wait_for(lambda nodes: label(nodes, restore), "restoration settled", 180)
    scroll_find("Restored local " + component + ".", contains=True, timeout=180)
    print("Verified actual SDK restore: " + component, flush=True)


def native(group):
    top(False)
    tap_scroll("Download " + group)
    ui.find_label("Install " + group + "?")
    ui.tap("Install", last=True)
    transfer(group, APT_RECEIPT, sdk=False)


def open_tools():
    ui.launch()
    ui.find_label("New Project")
    ui.drawer()
    ui.tap("Build & Run")
    ui.tap("Toolchains")
    ui.find_label(SDK_MANAGER)


def open_quick_run():
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.find_label("New Project")
    ui.drawer()
    ui.tap("Terminal")
    ui.tap("Quick Run")
    ui.find_label("Run", enabled=False)


def text_entry(text):
    # input text translates %s back to spaces. Quote the entire argument
    # for the adb shell, not the Python process or command being entered.
    ui.require("%s" not in text and "\n" not in text and "\r" not in text,
               "Unexpected fixture syntax")
    return "input text " + shlex.quote(text.replace(" ", "%s"))


def console_text(nodes):
    # Quick Run presents one ConsoleText between Output and the command input.
    # The input's leading "$" is NOT the empty console placeholder.
    heading = label(nodes, "Output", enabled=False)
    field = ui.choose(nodes, ui.editable)
    if heading is None or field is None:
        return None
    upper, lower = ui.node_bounds(heading), ui.node_bounds(field)
    if upper is None or lower is None:
        return None
    candidates = []
    for node in nodes:
        bounds = ui.node_bounds(node)
        text = node.get("text", "").strip()
        if (not ui.editable(node) and bounds and upper[3] <= bounds[1] < lower[1]
                and (text == "$" or text.startswith("$ "))):
            candidates.append(text)
    return candidates[0] if len(candidates) == 1 else None


def clear_quick_run_console():
    # This is a disposable release fixture; the real Quick Run Clear action
    # resets only retained display output (not the independent command field
    # or fixture files). Wait for Ready so no in-flight output can repopulate it.
    # The preceding command has already dismissed its IME before Run.
    # Do not issue a second Back from stale input-method state: both release
    # variants navigated to Home after an otherwise verified command.
    ui.find_label("Ready")
    ui.tap("Clear")
    ui.wait_for(lambda nodes: True if console_text(nodes) == "$" else None,
                "verified empty Quick Run console after actual Clear", 60)


def command_outcome(nodes, marker=None, failure=None, output_pattern=None, *, command=None):
    # Require exact observed result followed by its own exit status, not an
    # earlier command's completion, echoed instruction, or editable input.
    wanted_exit = "[exit 1 " if failure else "[exit 0 "
    transcript = console_text(nodes)
    if transcript is None:
        return None
    lines = [line.strip() for line in transcript.splitlines()]
    if command is not None and (not lines or lines[0] != "$ " + command):
        return None
    observed = [i for i, line in enumerate(lines)
                if (marker is not None and line == marker) or
                   (output_pattern is not None and re.fullmatch(output_pattern, line) is not None) or
                   (failure is not None and failure in line and not line.startswith("$ "))]
    if not observed:
        return None
    index = observed[-1]
    subsequent = next((line for line in lines[index + 1:]
                       if line.startswith("[exit ") or line.startswith("$ ")), "")
    return lines if subsequent.startswith(wanted_exit) else None


def empty_command_field(node):
    # Compose versions differ in whether an empty EditText exposes its hint.
    return node.get("text", "") in ("", "Type a command…")


def clear_quick_run_input():
    def current():
        return ui.edit_node(focused=True)

    def key(*events):
        ui.adb("shell", "input", "keyevent", *events)

    if empty_command_field(current()):
        return
    # Android 13 input supports a simultaneous Ctrl+A key combination.
    # Do not trust it blindly: some Compose/IME combinations ignore select-all.
    try:
        ui.adb("shell", "input", "keycombination", "113", "29")
        key("KEYCODE_DEL")
    except subprocess.SubprocessError:
        pass
    if empty_command_field(current()):
        return

    # MOVE_END can stop at a wrapped display line, not the end of the entire
    # input. Batch both directions in small groups, read the actual focused
    # field between groups, and require eventual empty state before typing.
    stagnant = 0
    for _ in range(80):
        before = current()
        if empty_command_field(before):
            return
        previous = before.get("text", "")
        ui.require(0 < len(previous) <= 512, "Unexpected previous Quick Run input")
        key("KEYCODE_MOVE_END")
        key(*(["KEYCODE_DEL"] * min(8, len(previous))))
        key(*(["KEYCODE_FORWARD_DEL"] * min(8, len(previous))))
        after = current()
        if empty_command_field(after):
            return
        remaining = after.get("text", "")
        ui.require(len(remaining) <= len(previous), "Unexpected Quick Run input growth during clearing")
        stagnant = stagnant + 1 if remaining == previous else 0
        ui.require(stagnant < 4, "Unable to clear Quick Run input using observed key events")
    raise RuntimeError("Quick Run input did not become empty")


def run_command(text, marker=None, failure=None, output_pattern=None):
    # Android input text can lose trailing characters on a long injection.
    # Use bounded commands and still require the exact full EditText value.
    ui.require(0 < len(text) <= MAX_QUICK_RUN_INPUT, "Quick Run fixture command exceeds input bound")
    clear_quick_run_console()
    field = ui.wait_for(lambda nodes: ui.choose(nodes, ui.editable), "Quick Run command input")
    ui.tap_node(field)
    ui.edit_node(focused=True)
    clear_quick_run_input()
    # Never type into a partially cleared previous command, even when an
    # Android key event reported success but only moved to the end of one
    # wrapped line or deleted a subset of the text.
    ui.require(empty_command_field(ui.edit_node(focused=True)),
               "Quick Run input not empty before entering fixture")
    ui.adb("shell", text_entry(text))
    ui.wait_for(lambda nodes: ui.choose(nodes, lambda n: ui.editable(n) and n.get("text") == text),
                "exact synthetic Quick Run command")
    ui.hide_keyboard()
    ui.tap("Run")
    latest = None
    def observed(nodes):
        nonlocal latest
        console = console_text(nodes)
        if console is not None:
            latest = console
        return command_outcome(nodes, marker, failure, output_pattern, command=text)
    try:
        lines = ui.wait_for(observed, "actual Quick Run result and exit status", 180)
    except RuntimeError:
        # Contains only our bounded synthetic commands on a clean emulator.
        print("Quick Run actual console on failure: " + repr((latest or "<unavailable>")[-800:]), flush=True)
        raise
    print("Verified Quick Run command outcome: " + (marker or failure or output_pattern) +
          " · actual transcript " + repr("\n".join(lines)[-800:]), flush=True)
    return lines


def native_fixture_commands():
    # Stage base64 in short individually verified commands. The actual Java
    # runtime marker never occurs literally in the editor. Each command is
    # checked for its own distinct observed output and exit status.
    source = 'class F { public static void main(String[] a) { System.out.println("' + JDK_MARKER + '"); } }'
    data = base64.b64encode(source.encode()).decode()
    for index, offset in enumerate(range(0, len(data), 32)):
        chunk = data[offset:offset + 32]
        marker = "PART_" + str(index) + "_OK"
        redirect = ">" if index == 0 else ">>"
        yield f"echo {chunk} {redirect} F.b64 && echo {marker}", marker
    yield "base64 -d F.b64 > F.java && echo SOURCE_OK", "SOURCE_OK"


def sdk_fixture_commands():
    # Separately establish each restored component from the ordinary shell.
    # Each path stays below the bounded input length.
    yield ('test -s "$ANDROID_HOME/platforms/android-36/android.jar" && echo P_OK', SDK_PLATFORM_MARKER)
    yield ('test -s "$ANDROID_HOME/build-tools/36.0.0/lib/d8.jar" && echo B_OK', "B_OK")


def installed_jdk17_commands():
    # Both JDKs can coexist, and Android tools dependencies can select 21
    # for the unqualified PATH command. Exercise the installed 17 binaries
    # directly, rather than treating the unrelated default as an install error.
    yield ('"$PREFIX/lib/jvm/java-17-openjdk/bin/javac" F.java && echo J17_OK', "J17_OK")
    yield ('"$PREFIX/lib/jvm/java-17-openjdk/bin/java" F', JDK_MARKER)


def native_version_commands():
    # Match the real version of the installed package, not an alternative.
    # Each command runs on a cleared console and must have its own exit 0.
    yield ('"$PREFIX/lib/jvm/java-17-openjdk/bin/javac" -version 2>&1', r"javac 17(?:\.[0-9][^\r\n]*)?")
    yield ("aapt2 version 2>&1", r".*Android Asset Packaging Tool.*")


def verify_native_execution():
    for text, marker in native_fixture_commands():
        run_command(text, marker=marker)
    for text, marker in installed_jdk17_commands():
        run_command(text, marker=marker)
    for text, pattern in native_version_commands():
        run_command(text, output_pattern=pattern)


def smoke(variant):
    ui.ci_guard()
    ui.require(ui.adb("shell", "getprop", "ro.kernel.qemu").strip() == b"1" and
               ui.adb("shell", "getprop", "ro.build.version.sdk").strip() == b"33",
               "Expected fresh disposable API 33 Actions emulator")
    ui.require("package:" + ui.PACKAGE not in
               ui.adb("shell", "pm", "list", "packages", ui.PACKAGE).decode().splitlines(),
               "Expected empty release smoke emulator")
    direct = variant == "direct"
    path = APK_PATHS[variant]
    ui.verify_apk(path, 20, "1.2.2", target_sdk=28 if direct else 36)
    ui.adb("shell", "wm", "size", "864x1536")
    ui.adb("shell", "wm", "density", "320")
    ui.adb("shell", "cmd", "connectivity", "airplane-mode", "disable")
    ui.adb("shell", "svc", "wifi", "enable")
    result = ui.adb("install", "--no-incremental", path, timeout=150).decode()
    ui.require("Success" in result, "Actual owner-signed release installation failed")
    ui.installed_identity(20, "1.2.2")
    open_tools()
    ui.tap(SDK_MANAGER)
    for component in SDK_COMPONENTS:
        sdk_component(component)
    # Independently inspect the actual persisted SDK paths and cached ZIP
    # digests via the app's read-only SDK manager, rather than trusting a
    # download notification or marking desktop binaries executable.
    top(True)
    tap_scroll("Inspect cached SDK 36 components")
    top(True, timeout=180)
    scroll_find("Inspect cached SDK 36 components", enabled=False)
    ui.wait_for(lambda nodes: label(nodes, "Inspect cached SDK 36 components"), "SDK inventory settled", 180)
    marker = "platforms/android-36 · installed component file visible · cached ZIP exact SHA verified"
    scroll_find(marker, contains=True, timeout=180)
    ui.wait_for(lambda nodes: label(nodes,
        "build-tools/36.0.0 · installed component file visible · cached ZIP exact SHA verified",
        contains=True), "both installed SDK component files and verified archive digests", 180)
    top(True)
    tap_scroll("Save selected local tool paths")
    scroll_find("Saved tool locations for this project.", contains=True, timeout=180)
    ui.tap_node(top(True))
    if direct:
        native("JDK 17")
        native("Android tools")
    else:
        scroll_find("Online native toolchains unavailable in this installation")
        # Standard is target 36: explicitly prove no misleading native install
        # path even though platform/build-tools archive restore is supported.
        print("Verified Standard's native-toolchain limitation is shown in Toolchains", flush=True)
    open_quick_run()
    if direct:
        verify_native_execution()
    else:
        run_command("pkg install openjdk-17",
                    failure="Online packages require the direct release in the primary Android profile.")
    # Verify real restored SDK proof files from the *ordinary* release terminal.
    # This is archive presence, not a claim Linux build-tools execute on Android.
    for text, marker in sdk_fixture_commands():
        run_command(text, marker=marker)
    ui.require(ui.adb("shell", "pidof", ui.PACKAGE).strip(), "Release app is not alive")
    print("PASS: actual owner-signed " + variant + " release managed SDK archive acquisition/restore and "
          + ("JDK compile/run + native AAPT2 version" if direct else "intentional native-package restriction") + ".", flush=True)


def selftest():
    leaf = lambda text, y: ET.fromstring(
        '<node text="' + text + '" enabled="true" bounds="[12,' + str(y) + '][300,' + str(y + 24) + ']"/>')
    phase = leaf("Completed", 115)
    receipt = leaf("JDK 17 · " + APT_RECEIPT, 220)
    old = leaf("JDK 17", 55)
    unrelated = leaf("Android tools", 400)
    ui.require(card_target([old, phase, receipt, unrelated], "Android tools", "Completed", APT_RECEIPT) is None,
               "Old JDK receipt was accepted as Android tools")
    ui.require(card_target([old, phase, receipt, unrelated], "JDK 17", "Completed", APT_RECEIPT) is phase,
               "Real transfer receipt not recognized")
    ui.require(card_target([old, phase], "JDK 17", "Completed", APT_RECEIPT) is None,
               "Phase alone accepted as verified install")
    # Actual output is anchored to its screen region. A leading icon, editor
    # text, an old marker, or an exit from a different command cannot pass.
    def console(value, input_text="$"):
        return [leaf("Output", 20),
                ET.Element("node", {"text": value, "enabled": "true", "bounds": "[12,65][300,165]"}),
                ET.Element("node", {"text": input_text, "class": "android.widget.EditText",
                                    "enabled": "true", "bounds": "[12,220][300,290]"}),
                leaf("$", 240)]
    ui.require(console_text(console("$ ")) == "$", "Actual empty console not recognized")
    # Regression: between commands the IME may still report stale visibility.
    # Clearing the output must never send Back or otherwise leave Quick Run.
    events = []
    original_ui = ui.find_label, ui.tap, ui.wait_for, ui.hide_keyboard
    try:
        ui.find_label = lambda name: events.append(("find", name))
        ui.tap = lambda name: events.append(("tap", name))
        def fake_wait(predicate, description, timeout):
            ui.require(predicate(console("$")) is True, "Expected verified cleared console")
            events.append(("verified", description))
        ui.wait_for = fake_wait
        def unexpected_back():
            raise AssertionError("Clear must not dismiss the IME or navigate back")
        ui.hide_keyboard = unexpected_back
        clear_quick_run_console()
        ui.require(events[:2] == [("find", "Ready"), ("tap", "Clear")] and len(events) == 3,
                   "Clear did not await Ready, tap the real control and verify empty output")
    finally:
        ui.find_label, ui.tap, ui.wait_for, ui.hide_keyboard = original_ui

    ui.require(console_text(console("$ echo old\nold\n[exit 0 · 1 ms]")) != "$",
               "Old console mistaken for clear based on input leading icon")
    ui.require(command_outcome(console("[exit 0 · 1 ms]\n$ echo "+SDK_PLATFORM_MARKER+"\n"+SDK_PLATFORM_MARKER),
                               SDK_PLATFORM_MARKER) is None, "Prior command exit accepted")
    ui.require(command_outcome(console("$ echo "+SDK_PLATFORM_MARKER+"\n[exit 0 · 1 ms]"),
                               SDK_PLATFORM_MARKER) is None, "Echoed command accepted as execution")
    ui.require(command_outcome(console("$ echo marker\n"+SDK_PLATFORM_MARKER+"\n[exit 0 · 1 ms]"),
                               SDK_PLATFORM_MARKER, command="echo marker") is not None,
               "Actual command outcome not accepted")
    ui.require(command_outcome(console("$ echo marker\n"+SDK_PLATFORM_MARKER+"\n[exit 0 · 1 ms]"),
                               SDK_PLATFORM_MARKER, command="different command") is None,
               "Wrong echoed command accepted")
    cmd = "echo x | base64 -d > X && echo 'safe'"
    ui.require(shlex.split(text_entry(cmd)) == ["input", "text", cmd.replace(" ", "%s")],
               "adb text-entry quoting lost command content")
    fixture = list(native_fixture_commands())
    sdk = list(sdk_fixture_commands())
    versions = list(native_version_commands())
    jdk = list(installed_jdk17_commands())
    ui.require(all(len(cmd) <= MAX_QUICK_RUN_INPUT for cmd, _ in fixture + sdk + versions + jdk),
               "Fixture command cannot be entered safely")
    encoded = "".join(shlex.split(cmd)[1] for cmd, _ in fixture[:-1])
    source = base64.b64decode(encoded, validate=True).decode()
    ui.require(source == 'class F { public static void main(String[] a) { System.out.println("' +
               JDK_MARKER + '"); } }' and len({mark for _, mark in fixture + sdk + versions}) == len(fixture + sdk + versions),
               "Staged source or unique command evidence was lost")
    # Verify the exact clean-console version evidence and its own exit status.
    for (command, pattern), good, bad in zip(
            versions, ("javac 17.0.15", "Android Asset Packaging Tool (aapt) 2.19"),
            ("javac 21.0.13.1", "unrelated executable")):
        for value, exit_code, expected in ((good, 0, True), (bad, 0, False), (good, 1, False)):
            transcript = f"$ {command}\n{value}\n[exit {exit_code} · 1 ms]"
            ui.require((command_outcome(console(transcript), output_pattern=pattern, command=command)
                        is not None) == expected, "Version output or exit accepted incorrectly")
    # Reproduce the previous failure: MOVE_END reaches only a wrapped line
    # and multi-key delivery drops some events. Ctrl+A is ignored. The
    # clear routine must inspect real field state and remove the remainder.
    prior = "echo old base64 > F.b64 && echo PART_0_OK"
    state = {"text": prior, "cursor": 0}
    def fake_node(*, focused=False):
        return ET.Element("node", {"text": state["text"], "focused": str(focused).lower()})
    def fake_adb(*args):
        if "keycombination" in args:
            return b""
        for event in args[3:6]:
            value, cursor = state["text"], state["cursor"]
            if event == "KEYCODE_MOVE_END":
                state["cursor"] = min(len(value), 16)
            elif event == "KEYCODE_DEL" and cursor:
                state.update(text=value[:cursor - 1] + value[cursor:], cursor=cursor - 1)
            elif event == "KEYCODE_FORWARD_DEL" and cursor < len(value):
                state["text"] = value[:cursor] + value[cursor + 1:]
        return b""
    original_edit_node, original_adb = ui.edit_node, ui.adb
    try:
        ui.edit_node, ui.adb = fake_node, fake_adb
        clear_quick_run_input()
        ui.require(state["text"] == "", "Partially dropped clear events left stale command text")
    finally:
        ui.edit_node, ui.adb = original_edit_node, original_adb
    print("Signed toolchain smoke selectors and adb argument quoting passed.")


# Systems' module unittest discovery exercises the same fixture validation.
def load_tests(loader, tests, pattern):
    import unittest
    tests.addTest(unittest.FunctionTestCase(selftest))
    return tests


if __name__ == "__main__":
    if sys.argv[1:] == ["selftest"]:
        selftest()
    elif len(sys.argv) == 2 and sys.argv[1] in APK_PATHS:
        smoke(sys.argv[1])
    else:
        raise SystemExit("Expected selftest, direct or standard")
