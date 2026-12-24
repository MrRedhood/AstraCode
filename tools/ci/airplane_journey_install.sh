#!/usr/bin/env bash
set -euo pipefail
apk="${RUNNER_TEMP:?}/astra-airplane-journey/journey.apk"
test -r "$apk"
# This test uses a fresh disposable starter package only.
cleanup(){ adb shell cmd connectivity airplane-mode disable >/dev/null || true; adb shell svc wifi enable >/dev/null || true; adb uninstall dev.astra.starter >/dev/null || true; }
trap cleanup EXIT
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
test "$(adb shell settings get global wifi_on | tr -d '\r')" = 0
adb install --no-streaming "$apk"
# A cold launch may otherwise be covered by keyguard/status bar or a prior sample's window.
# Only the disposable CI emulator is affected. The actual visible source label is still mandatory.
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard >/dev/null || true
adb shell cmd statusbar collapse >/dev/null || true
adb shell am start -S -W -n dev.astra.starter/.MainActivity | tee "$RUNNER_TEMP/astra-airplane-launch.log"
grep -F 'Status: ok' "$RUNNER_TEMP/astra-airplane-launch.log"
for try in $(seq 1 18); do
    # Never accept a previous dump after a timed-out or failed UIAutomator invocation.
    adb shell rm -f /sdcard/astra-airplane-journey.xml
    if timeout 10s adb shell uiautomator dump /sdcard/astra-airplane-journey.xml >/dev/null &&
       adb shell cat /sdcard/astra-airplane-journey.xml > "$RUNNER_TEMP/astra-airplane-journey.xml"; then
        if python3 - "$RUNNER_TEMP/astra-airplane-journey.xml" <<'PY'
import sys, xml.etree.ElementTree as ET
try:
    tree=ET.parse(sys.argv[1])
except (OSError, ET.ParseError):
    raise SystemExit(1)
label="AstraOfflineJourneyVerified"
assert any(node.attrib.get("package")=="dev.astra.starter" and node.attrib.get("text")==label for node in tree.iter("node"))
PY
        then
            adb shell pidof dev.astra.starter
            test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
            test "$(adb shell settings get global wifi_on | tr -d '\r')" = 0
            adb shell rm -f /sdcard/astra-airplane-journey.xml
            echo "Offline fresh app compiled, tested, signed, installed and displayed edited Kotlin label"
            exit 0
        fi
    fi
    sleep 1
done
echo "Edited label not observed on the disposable starter UI"
adb shell dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' || true
adb shell pidof dev.astra.starter || true
cat "$RUNNER_TEMP/astra-airplane-journey.xml" 2>/dev/null || true
adb logcat -d -t 100 || true
exit 1
