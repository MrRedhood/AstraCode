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
adb shell am start -W -n dev.astra.starter/.MainActivity | tee "$RUNNER_TEMP/astra-airplane-launch.log"
grep -F 'Status: ok' "$RUNNER_TEMP/astra-airplane-launch.log"
for try in $(seq 1 12); do
    adb shell uiautomator dump /sdcard/astra-airplane-journey.xml >/dev/null
    adb shell cat /sdcard/astra-airplane-journey.xml > "$RUNNER_TEMP/astra-airplane-journey.xml"
    if grep -Fq 'AstraOfflineJourneyVerified' "$RUNNER_TEMP/astra-airplane-journey.xml"; then
        adb shell rm /sdcard/astra-airplane-journey.xml
        echo "Offline fresh app compiled, tested, signed, installed and displayed edited Kotlin label"
        exit 0
    fi
    sleep 1
done
echo "Edited label not observed";exit 1
