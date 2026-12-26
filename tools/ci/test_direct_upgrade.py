"""Owner-signed Direct upgrade smoke, using only disposable Actions emulator data.

The pinned fixture is the actual main-push 1.2.1 Direct artifact delivered before
1.2.2. Seed real project/editor and encrypted unsent draft state using the old
UI, establish persistence on a cold restart, and upgrade in place. This is not
a test of sent provider conversations or every user's device/migration.
"""
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
from xml.etree import ElementTree as ET

PACKAGE = "com.astracode"
REPO = "MrRedhood/AstraCode"
RUN = 51837062570
ARTIFACT = 17868479706
HEAD = "ca8ac124b37b96b8f1eddb487a080112325a9190"
DIGEST = "aa8ad10cf4145932193b263ebb9f1b90aa70dda6cb8511ad4fef6f0cd13ed966"
SIZE = 169731932
CERT = "603a3f9af8bd2ac924180e26709953e4438ecf781d289866d78264b230b6f3fa"
EXPIRES = dt.datetime.fromisoformat("2027-01-08T19:48:20+00:00")
PROJECT = "UpgradeFixture20261225"
FILE_MARKER = "UpgradeFileMarker20261225"
DRAFT_MARKER = "UpgradeDraftMarker20261225"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def command(*args, timeout=45):
    return subprocess.check_output([str(a) for a in args], timeout=timeout)


def adb(*args, timeout=45):
    return command("adb", *args, timeout=timeout)


def ci_guard():
    require(os.environ.get("GITHUB_ACTIONS") == "true" and
            os.environ.get("GITHUB_EVENT_NAME") == "push" and
            os.environ.get("GITHUB_REF") == "refs/heads/main" and
            os.environ.get("GITHUB_REPOSITORY") == REPO,
            "Direct upgrade smoke is restricted to this repository's main push on Actions")


def baseline_path():
    return Path(os.environ["RUNNER_TEMP"]) / "astra-direct-upgrade-baseline.apk"


def verify_baseline_metadata(meta):
    run = meta.get("workflow_run") or {}
    require(meta.get("id") == ARTIFACT and meta.get("name") == "AstraCode-direct-release.apk" and
            meta.get("size_in_bytes") == SIZE and meta.get("digest") == "sha256:" + DIGEST and
            meta.get("expired") is False and run.get("id") == RUN and
            run.get("repository_id") == 1423531623 and run.get("head_repository_id") == 1423531623 and
            run.get("head_branch") == "main" and run.get("head_sha") == HEAD,
            "Historical Direct artifact metadata differs from the pinned owner release")
    require(dt.datetime.fromisoformat(meta["expires_at"].replace("Z", "+00:00")) == EXPIRES,
            "Historical Direct artifact expiry changed unexpectedly")


def file_digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def fetch():
    ci_guard()
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
        if dt.datetime.now(dt.timezone.utc) >= EXPIRES:
            # This is a finite historical release regression, not a permanent
            # dependence on an expiring Actions artifact or a successful test.
            print("::notice::Direct 1.2.1 -> 1.2.2 upgrade smoke NOT RUN: pinned artifact retention expired.")
            output.write("available=false\n")
            return
        endpoint = f"repos/{REPO}/actions/artifacts/{ARTIFACT}"
        # gh consumes the job-scoped actions:read token from GH_TOKEN. Do not
        # print it, download from a user-provided URL, or use signing secrets.
        verify_baseline_metadata(json.loads(command("gh", "api", endpoint, timeout=45)))
        path = baseline_path()
        require(not path.exists() and not path.is_symlink(), "Baseline destination is not fresh")
        try:
            # upload-artifact archive:false returns the original raw APK.
            # Enforce exact length/digest, and bound writes even if the response
            # differs from the immutable metadata.
            with subprocess.Popen(["timeout", "180", "gh", "api", endpoint + "/zip"], stdout=subprocess.PIPE) as process:
                try:
                    with path.open("xb") as dest:
                        remaining = SIZE
                        while remaining:
                            block = process.stdout.read(min(1024 * 1024, remaining))
                            require(block, "Baseline download ended early")
                            dest.write(block)
                            remaining -= len(block)
                        require(not process.stdout.read(1), "Baseline download exceeds pinned length")
                    require(process.wait(timeout=30) == 0, "Baseline download failed")
                finally:
                    if process.poll() is None:
                        process.kill()
                        process.wait()
            require(path.stat().st_size == SIZE and file_digest(path) == DIGEST,
                    "Historical Direct APK digest does not match the delivered raw APK")
        except BaseException:
            path.unlink(missing_ok=True)
            raise
        output.write("available=true\n")
    print("Verified exact 1.2.1 Direct artifact bytes; ready for in-place upgrade.")


def verify_apk(path, code, name, target_sdk=28):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "36.0.0"
    result = command(tools / "apksigner", "verify", "--verbose", "--print-certs", path, timeout=90).decode()
    signer = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$", result, re.M)
    require([s.lower() for s in signer] == [CERT], "APK is not signed solely with the pinned owner certificate")
    badging = command(tools / "aapt", "dump", "badging", path, timeout=60).decode()
    require(re.search(r"^package: name='com\.astracode' versionCode='" + str(code) +
                      r"' versionName='" + re.escape(name) + r"'", badging, re.M)
            and "application-debuggable" not in badging
            and f"targetSdkVersion:'{target_sdk}'" in badging,
            "Expected non-debuggable release APK identity/version/targetSdk")


def install(path, replace=False):
    args = ["install", "--no-incremental"]
    if replace:
        args.append("-r")
    result = adb(*args, path, timeout=150).decode()
    require("Success" in result, "ADB full APK install did not succeed")
    print("In-place owner-signed Direct update installed." if replace else "Historical Direct installed.")


def installed_identity(code, name):
    result = adb("shell", "dumpsys", "package", PACKAGE).decode()
    require(re.search(r"\bversionCode=" + str(code) + r"\b", result) and
            re.search(r"\bversionName=" + re.escape(name) + r"(?:\s|$)", result),
            "Installed package version differs from the expected Direct APK")
    found = re.search(r"\buserId=(\d+)", result)
    require(found, "No installed application UID")
    return found.group(1)


def launch():
    result = adb("shell", "am", "start", "-W", "-n", PACKAGE + "/com.astracode.app.MainActivity").decode()
    require(re.search(r"^Status: ok\s*$", result, re.M), "AstraCode failed to launch")
    require(adb("shell", "pidof", PACKAGE).strip(), "AstraCode process is not alive")


def restart():
    adb("shell", "am", "force-stop", PACKAGE)
    launch()


def node_bounds(node):
    values = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
    return values if len(values) == 4 and values[2] > values[0] and values[3] > values[1] else None


def labels(node):
    return [node.get(k, "").strip() for k in ("text", "content-desc")]


def named(node, label, contains=False):
    if contains:
        return any(label in value for value in labels(node))
    return any(label == value or label in value.splitlines() for value in labels(node))


def visible_nodes():
    path = f"/sdcard/astra-upgrade-{time.monotonic_ns()}.xml"
    try:
        adb("shell", "uiautomator", "dump", path, timeout=15)
        tree = ET.fromstring(adb("exec-out", "cat", path, timeout=5))
        return [n for n in tree.iter("node") if n.get("package") == PACKAGE and node_bounds(n)]
    finally:
        adb("shell", "rm", "-f", path, timeout=5)


def wait_for(predicate, description, timeout=40, *, snapshot=None):
    """Return a found node/list, or continue only on explicit None."""
    snapshot = visible_nodes if snapshot is None else snapshot
    end = time.monotonic() + timeout
    last = []
    while time.monotonic() < end:
        try:
            last = snapshot()
            result = predicate(last)
            # ElementTree leaf nodes (the usual UIAutomator buttons, text and
            # EditTexts) have zero children. Their bool value is false even
            # when the exact enabled control was found on the live screen.
            if result is not None:
                return result
        except (ET.ParseError, subprocess.SubprocessError):
            # Window transitions sometimes have no current accessibility root.
            # Never use stale bounds to choose an action.
            pass
        time.sleep(0.5)
    # This emulator was empty, and only synthetic fixture text was entered.
    # Restrict diagnostics to a bounded list from the app's visible nodes.
    observed = [(tuple(value[:100] for value in labels(n)), n.get("class", ""),
                 n.get("enabled"), n.get("clickable"), n.get("checkable"),
                 n.get("checked"), n.get("focused"), n.get("bounds"),
                 n.get("resource-id", ""), n.get("state-desc", n.get("state-description", "")))
                for n in last if any(labels(n)) or n.get("checkable") == "true"]
    checkable = [entry for entry in observed if entry[4] == "true"]
    raise RuntimeError(f"UI did not expose {description}. Last visible nodes "
                       f"(labels, class, enabled, clickable, checkable, checked, focused, bounds, resource-id, state): "
                       f"{observed[:32]}; checkable nodes: {checkable[:16]}")


def choose(nodes, predicate, last=False):
    matches = [n for n in nodes if predicate(n)]
    if not matches:
        return None
    # Duplicate title/footer text is common. Prioritize the bottom-most matching
    # control only when explicitly requested, e.g. Create Project action.
    return max(matches, key=lambda n: node_bounds(n)[1]) if last else matches[0]


def choose_label(nodes, label, contains=False, last=False, enabled=True, prefer_clickable=False):
    matches = [n for n in nodes if named(n, label, contains)
               and (not enabled or n.get("enabled") == "true")]
    if prefer_clickable:
        # Compose normally merges the label into its actual click target.
        # Some rows expose a separate enabled label child instead; its center
        # still lies inside the clickable row. Prefer the actual target when
        # available rather than tapping e.g. a duplicate dialog heading.
        clickable = [n for n in matches if n.get("clickable") == "true"]
        if clickable:
            matches = clickable
    return choose(matches, lambda n: True, last)


def find_label(label, contains=False, last=False, enabled=True, prefer_clickable=False):
    return wait_for(lambda nodes: choose_label(nodes, label, contains, last, enabled,
                                               prefer_clickable), label)


def verify_selector_contract():
    """Host regression for real XML leaf controls, no device or network."""
    disabled = ET.fromstring('<node content-desc="Open editor drawer" enabled="false" clickable="true" bounds="[0,0][48,48]"/>')
    leaf = ET.fromstring('<node content-desc="Open editor drawer" enabled="true" clickable="true" bounds="[0,0][48,48]"/>')
    heading = ET.fromstring('<node text="Create Project" enabled="true" clickable="false" bounds="[0,0][100,48]"/>')
    action = ET.fromstring('<node text="Create Project" enabled="true" clickable="true" bounds="[0,400][100,448]"/>')
    require(len(leaf) == 0, "Selector fixture must represent an XML leaf")
    require(choose_label([disabled], "Open editor drawer") is None, "Disabled drawer action accepted")
    found = wait_for(lambda nodes: choose_label(nodes, "Open editor drawer", prefer_clickable=True),
                     "enabled leaf control", snapshot=lambda: [disabled, leaf])
    require(found is leaf, "Enabled leaf control was not accepted")
    require(wait_for(lambda nodes: choose_label(nodes, "Create Project", last=True, prefer_clickable=True),
                     "actual create action", snapshot=lambda: [heading, action]) is action,
            "Duplicate heading won over enabled Create action")
    require(wait_for(lambda nodes: nodes if nodes else None,
                     "nonempty route list", snapshot=lambda: [leaf]) == [leaf],
            "Route list selector did not resolve")
    field = ET.fromstring('<node class="android.widget.EditText" text="UpgradeFileMarker20261225" enabled="true" focused="true" bounds="[0,0][100,48]"/>')
    source = ET.fromstring('<node class="android.widget.EditText" text="&lt;!doctype html&gt; Hello from UpgradeFileMarker20261225" enabled="true" bounds="[0,100][100,400]"/>')
    require(choose_source_editor([field], FILE_MARKER) is None,
            "A replacement input was incorrectly accepted as persisted HTML")
    require(choose_source_editor([field, source], FILE_MARKER) is source,
            "Real source fixture was not accepted")
    clean = ET.fromstring('<node text="FILE EDITOR" enabled="true" bounds="[0,0][100,48]"/>')
    dirty = ET.fromstring('<node text="Unsaved" enabled="true" bounds="[0,0][100,48]"/>')
    filename = ET.fromstring('<node text="index.html" enabled="true" bounds="[0,0][100,48]"/>')
    save = ET.fromstring('<node content-desc="Save" enabled="true" bounds="[100,0][148,48]"/>')
    require(edited_save_state([filename, clean, source, field]) == ("clean", None),
            "A completed autosave was not accepted")
    require(edited_save_state([filename, dirty, source, save]) == ("dirty", save),
            "A genuine dirty editor must use the actual Save action")
    require(edited_save_state([filename, clean, field]) is None,
            "A clean header with only a replacement field is not a saved source")
    require(edited_save_state([filename, dirty, source]) is None,
            "Dirty source without a Save action is not a save state")
    require(edited_save_state([filename, clean, dirty, source, save]) is None,
            "A transitional or conflicting save header must not pass")
    require(clean_source_editor([filename, dirty, source], "Hello from " + FILE_MARKER) is None,
            "Dirty source must not pass persisted edit checks")
    require(clean_source_editor([filename, clean, source], "Hello from " + FILE_MARKER) is source,
            "Exact clean source was not accepted")

    history = ET.fromstring('<node content-desc="History" enabled="true" bounds="[0,0][48,48]"/>')
    send = ET.fromstring('<node content-desc="Send message" enabled="false" bounds="[100,400][148,448]"/>')
    close_history = ET.fromstring('<node content-desc="Close history" enabled="true" bounds="[100,0][148,48]"/>')
    draft = ET.fromstring('<node class="android.widget.EditText" enabled="true" text="UpgradeDraftMarker20261225" focused="true" bounds="[0,400][100,448]"/>')
    require(choose_chat_composer([history, send, close_history, draft], DRAFT_MARKER) is None,
            "History drawer search was accepted as a chat draft")
    require(choose_chat_composer([history, send, draft, field], DRAFT_MARKER) is None,
            "Ambiguous editable fields were accepted as a chat draft")
    require(choose_chat_composer([history, send, draft], DRAFT_MARKER, focused=True) is draft,
            "Actual focused chat composer was not accepted")
    require(choose_chat_composer([history, send, draft], DRAFT_MARKER + "x") is None,
            "Non-exact draft text was accepted")
    drawer_close = ET.fromstring('<node content-desc="Close drawer" enabled="true" bounds="[596,88][644,136]"/>')
    old_chat = ET.fromstring('<node content-desc="Open AI chat" enabled="true" clickable="false" bounds="[510,1408][558,1456]"/>')
    new_chat = ET.fromstring('<node content-desc="Open AI chat" enabled="true" clickable="true" bounds="[510,1408][558,1456]"/>')
    disabled_chat = ET.fromstring('<node content-desc="Open AI chat" enabled="false" clickable="true" bounds="[510,1408][558,1456]"/>')
    global_chat = ET.fromstring('<node text="Chat" enabled="true" clickable="true" bounds="[0,250][100,300]"/>')
    for footer in (old_chat, new_chat):
        require(editor_chat_action([drawer_close, global_chat, footer]) is footer,
                "Actual editor footer Chat action was not selected")
    require(editor_chat_action([drawer_close, global_chat]) is None,
            "A global/Commands text Chat row was mistaken for the editor footer")
    require(editor_chat_action([drawer_close, disabled_chat]) is None,
            "Disabled editor Chat action accepted")
    require(editor_chat_action([old_chat]) is None,
            "Editor Chat outside its drawer was accepted")
    require(choose_chat_composer([history, send, drawer_close, draft], DRAFT_MARKER) is None,
            "Chat composer was accepted while editor drawer still open")
    recover = ET.fromstring('<node text="Recover drafts" enabled="true" bounds="[0,350][100,390]"/>')
    encrypted = ET.fromstring('<node text="Encrypted for 7 days · Turn off to clear" enabled="true" bounds="[0,390][100,420]"/>')
    # Compose 1.11.3 Role.Switch uses roleDescription rather than legacy
    # android.widget.Switch className. UIAutomator exposes the default View
    # class plus real toggle state. The fixture models that exact contract.
    switch_off = ET.fromstring('<node class="android.view.View" enabled="true" clickable="true" checkable="true" checked="false" bounds="[120,350][168,398]"/>')
    switch_on = ET.fromstring('<node class="android.view.View" enabled="true" clickable="true" checkable="true" checked="true" text="On" bounds="[120,350][168,398]"/>')
    legacy = ET.fromstring('<node class="android.widget.Switch" enabled="true" clickable="true" checkable="true" checked="false" text="Off" bounds="[120,350][168,398]"/>')
    filter_chip = ET.fromstring('<node class="android.view.View" enabled="true" clickable="true" checkable="true" checked="true" bounds="[120,40][168,88]"/>')
    disabled = ET.fromstring('<node class="android.view.View" enabled="false" clickable="true" checkable="true" checked="false" bounds="[120,350][168,398]"/>')
    decorative = ET.fromstring('<node class="android.view.View" enabled="true" clickable="false" checkable="true" checked="false" bounds="[120,350][168,398]"/>')
    left_toggle = ET.fromstring('<node class="android.view.View" enabled="true" clickable="true" checkable="true" checked="false" bounds="[0,350][48,398]"/>')
    duplicate = ET.fromstring('<node class="android.view.View" enabled="true" clickable="true" checkable="true" checked="false" bounds="[180,350][228,398]"/>')
    for footer in (switch_off, legacy):
        require(draft_recovery_switch([close_history, recover, filter_chip, footer]) is footer,
                "Actual history recovery switch could not be identified")
    for other in (filter_chip, disabled, decorative, left_toggle):
        require(draft_recovery_switch([close_history, recover, other]) is None,
                "Unrelated or non-actionable control was accepted")
    require(draft_recovery_switch([close_history, recover, switch_off, duplicate]) is None,
            "Ambiguous recovery footer toggles were accepted")
    require(draft_recovery_switch([close_history, recover, switch_off, encrypted], checked=True) is None,
            "Unchecked switch was mistaken for encrypted recovery opt-in")
    require(draft_recovery_switch([close_history, recover, switch_on], checked=True) is None,
            "Checked switch without encrypted status was accepted")
    require(draft_recovery_switch([close_history, recover, filter_chip, switch_on, encrypted], checked=True) is switch_on,
            "Actual opt-in switch and status were not accepted")
    require(draft_recovery_switch([recover, switch_on, encrypted], checked=True) is None,
            "Recovery switch outside History was accepted")
    # The historical empty Find field may have a visible floating label but
    # omit the placeholder and EditText until it is focused.
    find_label_node = ET.fromstring('<node text="Find" enabled="true" bounds="[20,40][100,80]"/>')
    replace_label_node = ET.fromstring('<node text="Replace with" enabled="true" bounds="[20,90][140,130]"/>')
    close_find = ET.fromstring('<node content-desc="Close find and replace" enabled="true" bounds="[200,40][248,88]"/>')
    html = ET.fromstring('<node class="android.widget.EditText" enabled="true" focused="true" text="&lt;!doctype html&gt; Hello from AstraCode" bounds="[0,180][300,600]"/>')
    search = ET.fromstring('<node class="android.widget.EditText" enabled="true" focused="true" text="AstraCode" bounds="[20,40][180,80]"/>')
    require(choose_find_input([html, find_label_node, close_find], "Find") is find_label_node,
            "Visible historical Find label was rejected")
    require(choose_find_input([html, replace_label_node, close_find], "Replace with") is replace_label_node,
            "Visible historical replacement label was rejected")
    require(choose_find_input([html, find_label_node], "Find") is None,
            "Unrelated Find label was accepted")
    require(choose_focused_find_field([html, close_find]) is None,
            "HTML source was accepted as a focused Find field")
    require(choose_focused_find_field([html, close_find, search], "AstraCode") is search,
            "Focused exact Find input not accepted")
    require(choose_focused_find_field([html, close_find, search], "Astra") is None,
            "Partial Find fixture was accepted")
    print("Verified UI selectors handle XML leaves, exact clean/dirty source state, editor drawer Chat action, encrypted opt-in and composer identity.", flush=True)


def tap_node(node):
    left, top, right, bottom = node_bounds(node)
    adb("shell", "input", "tap", (left + right) // 2, (top + bottom) // 2)


def tap(label, **kwargs):
    tap_node(find_label(label, prefer_clickable=True, **kwargs))


def editable(node):
    return node.get("class", "").endswith("EditText") and node.get("enabled") == "true"


def choose_source_editor(nodes, marker=None):
    # Search/replace inputs can also contain the sentinel, but only the real
    # HTML source buffer contains the scaffold's doctype.
    return choose(nodes, lambda n: editable(n) and named(n, "<!doctype html>", contains=True)
                  and (marker is None or named(n, marker, contains=True)))


def source_editor(marker=None):
    return wait_for(lambda nodes: choose_source_editor(nodes, marker),
                    "HTML source editor" if marker is None else "HTML source editor with persisted file marker")


def clean_source_editor(nodes, marker=None):
    source = choose_source_editor(nodes, marker)
    if source is None or choose_label(nodes, "index.html") is None:
        return None
    if choose_label(nodes, "FILE EDITOR") is None or choose_label(nodes, "Unsaved") is not None:
        return None
    return source


def edited_save_state(nodes):
    # The delivered old app enables autosave by default with a 300 ms debounce.
    # A UIAutomator dump can therefore find either the dirty edit or a completed
    # autosave. Require the genuine changed source in the same snapshot as the
    # header, never mistake a replacement input for the edited HTML.
    marker = "Hello from " + FILE_MARKER
    source = choose_source_editor(nodes, marker)
    if source is None or named(source, "Hello from AstraCode", contains=True):
        return None
    if choose_label(nodes, "index.html") is None:
        return None
    dirty = choose_label(nodes, "Unsaved") is not None
    clean = choose_label(nodes, "FILE EDITOR") is not None
    if clean and not dirty:
        return ("clean", None)
    if dirty and not clean:
        save = choose_label(nodes, "Save", prefer_clickable=True)
        if save is not None:
            return ("dirty", save)
    return None


def choose_chat_composer(nodes, marker=None, *, focused=False):
    # Both old and new ChatBar expose History and Send message. Wait until
    # the history drawer is actually gone; its own search box also accepts
    # arbitrary text, but is neither the composer nor a recovered draft.
    if (choose_label(nodes, "History", enabled=False) is None or
            choose_label(nodes, "Send message", enabled=False) is None or
            choose_label(nodes, "Close history", enabled=False) is not None or
            choose_label(nodes, "Close drawer", enabled=False) is not None):
        return None
    fields = [n for n in nodes if editable(n)]
    if len(fields) != 1:
        return None
    field = fields[0]
    if focused and field.get("focused") != "true":
        return None
    if marker is not None and field.get("text") != marker:
        return None
    return field


def chat_composer(marker=None, *, focused=False):
    return wait_for(lambda nodes: choose_chat_composer(nodes, marker, focused=focused),
                    "chat composer" if marker is None else "chat composer with exact unsent draft")


def edit_node(marker=None, *, focused=False):
    return wait_for(lambda nodes: choose(nodes, lambda n:
                    editable(n) and (not focused or n.get("focused") == "true") and
                    (marker is None or named(n, marker, contains=True))),
                    "editable field" if marker is None else "editable field with fixture marker")


def enter_fixture(node, value):
    tap_node(node)
    edit_node(focused=True)
    type_fixture(value)
    # Wait for actual focused field text, not just any matching sibling.
    edit_node(value, focused=True)


def choose_find_input(nodes, label):
    # Historical 1.2.1 may expose the empty field's label rather than its
    # placeholder/EditText in UIAutomator. Use only the actual visible
    # Find/Replace panel above the HTML buffer, never an unrelated search.
    source = choose_source_editor(nodes)
    if source is None or choose_label(nodes, "Close find and replace") is None:
        return None
    anchor = choose_label(nodes, label)
    if anchor is None or node_bounds(anchor)[3] > node_bounds(source)[1]:
        return None
    if label == "Find":
        placeholder = choose_label(nodes, "Find word, symbol, or line")
        if placeholder is not None and node_bounds(placeholder)[3] <= node_bounds(source)[1]:
            return placeholder
    return anchor


def choose_focused_find_field(nodes, marker=None):
    source = choose_source_editor(nodes)
    if source is None or choose_label(nodes, "Close find and replace") is None:
        return None
    fields = [n for n in nodes if editable(n) and n is not source
              and n.get("focused") == "true"
              and node_bounds(n)[3] <= node_bounds(source)[1]
              and (marker is None or named(n, marker))]
    return fields[0] if len(fields) == 1 else None


def enter_find_fixture(label, value):
    tap_node(wait_for(lambda nodes: choose_find_input(nodes, label),
                      "actual editor " + label + " input"))
    wait_for(choose_focused_find_field, "focused find/replace field, not source")
    type_fixture(value)
    wait_for(lambda nodes: choose_focused_find_field(nodes, value),
             "exact fixture in focused find/replace field")


def type_fixture(value):
    # Only our fixed alphanumeric sentinel strings, no generated shell text.
    require(re.fullmatch("[A-Za-z0-9]+", value) is not None, "Unsafe fixture input")
    adb("shell", "input", "text", value)


def hide_keyboard():
    state = adb("shell", "dumpsys", "input_method").decode(errors="replace")
    if "mInputShown=true" in state or "mIsInputViewShown=true" in state:
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.4)


def drawer():
    tap("Open editor drawer")
    find_label("Close drawer")


def home():
    drawer()
    tap("Home")
    find_label("New Project")


def project_file(marker=None, *, new=False):
    # Home is explicitly reopened after a cold restart; a stale/editor-only
    # view cannot pass the project identity or file-content checks.
    home()
    find_label(PROJECT, contains=True)
    tap("Files" if new else "Projects", last=True)
    find_label("index.html", contains=True)
    tap("index.html", contains=True)
    return wait_for(lambda nodes: clean_source_editor(nodes, marker),
                    "clean index.html editor with expected source")


def create_old_project():
    home()
    tap("New Project")
    find_label("Scaffold")
    tap("Templates")
    tap("HTML and CSS · Open Preview to see index.html", contains=True)
    find_label("Scaffold")
    tap_node(edit_node())
    type_fixture(PROJECT)
    edit_node(PROJECT)
    hide_keyboard()
    tap("Create Project", last=True)
    find_label(PROJECT, contains=True)
    project_file(new=True)
    # Seed through the real Find/Replace controls rather than guessing an
    # input coordinate in the transformed editor. This makes a genuine edit,
    # using the template's unique heading anchor and ordinary Save action.
    source_editor("Hello from AstraCode")
    tap("Find or replace")
    enter_find_fixture("Find", "AstraCode")
    hide_keyboard()
    find_label("1 matches")
    enter_find_fixture("Replace with", FILE_MARKER)
    hide_keyboard()
    find_label("1 matches")
    tap("Replace all")
    find_label("Replaced 1 occurrence(s).")
    find_label("0 matches")
    state, save = wait_for(edited_save_state, "actual replaced source and a dirty or clean save state")
    if state == "dirty":
        tap_node(save)
    # The old app may save before the button tap or before the first dump.
    # Neither branch can pass without the exact clean changed file in the
    # real editor; cold restart below independently proves persistence.
    edited = wait_for(lambda nodes: clean_source_editor(nodes, "Hello from " + FILE_MARKER),
                      "clean index.html with the actual saved replacement")
    require(not named(edited, "Hello from AstraCode", contains=True),
            "Original heading remains after the real replacement")
    print("Historical managed Web project and clean saved edit established (" +
          ("manual Save requested" if state == "dirty" else "automatic Save completed") + ").", flush=True)


def editor_chat_action(nodes):
    # A verified open file routes the top-left menu button to AstraEditorDrawer,
    # not MainMenu. Both the historical and current editor drawers expose the
    # fixed footer icon's exact accessibility description. The Files tab need
    # not expose the separate Commands tab's "Chat" text row.
    if choose_label(nodes, "Close drawer") is None:
        return None
    candidates = [n for n in nodes if n.get("content-desc", "").strip() == "Open AI chat"
                  and n.get("enabled") == "true"]
    clickable = [n for n in candidates if n.get("clickable") == "true"]
    return choose(clickable or candidates, lambda n: True)


def open_chat(*, new=False):
    # Every caller has just verified this actual saved project file. Keep the
    # migration journey bound to that editor drawer rather than the global menu.
    wait_for(lambda nodes: clean_source_editor(nodes, "Hello from " + FILE_MARKER),
             "clean project source before opening its AI chat")
    drawer()
    tap_node(wait_for(editor_chat_action, "Open AI chat in editor drawer"))
    find_label("History")
    if new:
        find_label("Project · " + PROJECT, contains=True)
    # Do not start the history interaction until the editor drawer has gone
    # and the genuine Chat composer is present.
    chat_composer()


def draft_recovery_switch(nodes, *, checked=False):
    # Both versions use a Material3 Switch to the right of Recover drafts.
    # Compose ui-android 1.11.3 (BOM 2026.06.00) exposes Role.Switch as
    # roleDescription, leaving className android.view.View; ToggleableState
    # supplies checkable/checked. UIAutomator does not dump roleDescription.
    # Identify the actual enabled, clickable checkable footer control by its
    # measured relation to the label, not a guessed pixel or global chip.
    recovery = choose_label(nodes, "Recover drafts")
    if choose_label(nodes, "Close history") is None or recovery is None:
        return None
    label = node_bounds(recovery)
    if label is None:
        return None
    switches = []
    for node in nodes:
        bounds = node_bounds(node)
        if (bounds is None or node.get("class") not in ("android.view.View", "android.widget.Switch")
                or node.get("checkable") != "true" or node.get("enabled") != "true"
                or node.get("clickable") != "true" or node.get("checked") not in ("true", "false")):
            continue
        if bounds[0] >= label[2] and min(bounds[3], label[3]) > max(bounds[1], label[1]):
            switches.append(node)
    if len(switches) != 1:
        return None
    if checked and (switches[0].get("checked") != "true" or
                    choose_label(nodes, "Encrypted for 7 days", contains=True) is None):
        return None
    return switches[0]


def create_old_draft():
    open_chat(new=True)
    tap("History")
    switch = wait_for(draft_recovery_switch, "encrypted draft recovery switch in History")
    if switch.get("checked") != "true":
        tap_node(switch)
    wait_for(lambda nodes: draft_recovery_switch(nodes, checked=True),
             "enabled encrypted draft recovery in History")
    tap("Close history")
    tap_node(chat_composer())
    chat_composer(focused=True)
    type_fixture(DRAFT_MARKER)
    chat_composer(DRAFT_MARKER, focused=True)
    hide_keyboard()
    chat_composer(DRAFT_MARKER)
    # No Send is tapped; no provider credentials/account or request is needed.
    time.sleep(2)
    print("Historical encrypted unsent draft entered without a provider request.", flush=True)


def check_persisted(*, new=False):
    project_file("Hello from " + FILE_MARKER, new=new)
    open_chat(new=new)
    chat_composer(DRAFT_MARKER)


def check_retired_routes():
    # The new drawer has no Workstations or Project planner routes. Inspect
    # across its actual scrollable body, not merely the first viewport.
    restart()
    home()
    drawer()
    seen = set()
    last = None
    for _ in range(9):
        nodes = wait_for(lambda current: current if current else None, "drawer route list")
        current = {value for n in nodes for value in labels(n) if value}
        seen.update(current)
        if current == last:
            break
        last = current
        scrolls = [n for n in nodes if n.get("scrollable") == "true"]
        if not scrolls:
            break
        scroll = max(scrolls, key=lambda n: (node_bounds(n)[2] - node_bounds(n)[0]) *
                                            (node_bounds(n)[3] - node_bounds(n)[1]))
        left, top, right, bottom = node_bounds(scroll)
        x = (left + right) // 2
        h = bottom - top
        require(h >= 60, "Drawer scroll surface is too small")
        adb("shell", "input", "swipe", x, top + 4 * h // 5, x, top + h // 5, 420)
        time.sleep(0.45)
    # Project commands is the final route in the scrolling body, proving we
    # inspected the lower drawer as well as its pinned footer.
    for title in ("Home", "Chat", "Browser", "Files", "Build & Run", "Terminal",
                  "Workspaces", "Source control", "Project commands", "Settings", "Help & Docs"):
        require(any(title == value or title in value.splitlines() for value in seen),
                "Retained drawer destination missing: " + title)
    for title in ("Workstations", "Project planner"):
        require(not any(title == value or title in value.splitlines() for value in seen),
                "Retired drawer destination still visible: " + title)
    tap("Close drawer")


def smoke(new):
    ci_guard()
    verify_selector_contract()
    require(adb("shell", "getprop", "ro.kernel.qemu").strip() == b"1" and
            adb("shell", "getprop", "ro.build.version.sdk").strip() == b"33",
            "Expected the disposable API 33 Actions emulator")
    installed = adb("shell", "pm", "list", "packages", PACKAGE).decode().splitlines()
    require("package:" + PACKAGE not in installed, "Expected an empty emulator")
    old = baseline_path()
    require(old.is_file() and old.stat().st_size == SIZE and file_digest(old) == DIGEST,
            "Pinned historical Direct APK is not available")
    verify_apk(old, 19, "1.2.1")
    verify_apk(new, 20, "1.2.2")
    adb("shell", "wm", "size", "864x1536")
    adb("shell", "wm", "density", "320")
    # No provider requests: the synthetic old conversation remains an unsent,
    # encrypted local draft. Device networking is disabled for this exercise.
    adb("shell", "svc", "wifi", "disable")
    adb("shell", "svc", "data", "disable")
    install(old)
    uid = installed_identity(19, "1.2.1")
    launch()
    create_old_project()
    create_old_draft()
    restart()
    check_persisted(new=True)
    print("1.2.1 cold restart verified managed project, saved edit and encrypted unsent draft.")
    adb("shell", "am", "force-stop", PACKAGE)
    install(new, replace=True)
    require(installed_identity(20, "1.2.2") == uid, "In-place upgrade changed the package UID")
    launch()
    check_persisted(new=True)
    check_retired_routes()
    print("PASS: actual owner-signed Direct 1.2.1 -> 1.2.2 in-place upgrade; project, saved edit, encrypted unsent draft and core drawer routes verified.")
    print("No provider requests sent. Sent conversation history and physical-phone migration were not exercised.")


if __name__ == "__main__":
    if sys.argv[1:] == ["selftest"]:
        verify_selector_contract()
    elif sys.argv[1:] == ["fetch"]:
        fetch()
    elif sys.argv[1:] == ["smoke", "owner-dist/AstraCode-direct-release.apk"]:
        smoke(Path(sys.argv[2]))
    else:
        raise SystemExit("Expected selftest, fetch or smoke owner-dist/AstraCode-direct-release.apk")
