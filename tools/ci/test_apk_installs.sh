#!/usr/bin/env bash
# Only run on the fresh, disposable Actions emulator.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu)" == 1 ]]
for package in com.astracode com.astracode.preview com.astracode.standalone; do
  if adb shell pm path "$package" | grep -q '^package:'; then
    echo "Expected an empty emulator"
    exit 1
  fi
done

launch() {
  local variant="$1" package="$2" apk="${3:-dist/AstraCode-$1.apk}" start_log
  start_log="$RUNNER_TEMP/start-$variant"
  echo "Installing $variant as $package"
  # Install the entire artifact before measuring launch, not just the initial APK pages.
  adb install --no-incremental "$apk"
  adb shell pm path "$package" | grep -q '^package:'
  if ! adb shell am start -W -n "$package/com.astracode.app.MainActivity" | tee "$start_log" ||
     ! grep -q '^Status: ok' "$start_log"; then
    echo "::error::$variant did not report a successful cold launch"
    adb shell dumpsys activity top | tail -n 120 || true
    adb logcat -d -t 250 || true
    return 1
  fi
  sleep 3
  if ! adb shell pidof "$package"; then
    echo "::error::$variant process exited after opening the app"
    adb logcat -d -t 250 || true
    return 1
  fi
  adb shell am force-stop "$package"
}

launch release com.astracode
launch standalone com.astracode.standalone
launch preview com.astracode.preview
# Debug and release have the same ID but different certificates.
adb uninstall com.astracode
launch debug com.astracode
# Test the exact owner-signed standard APK on the same disposable emulator after the debug check.
if [[ "${GITHUB_EVENT_NAME:-}" == push && "${GITHUB_REF:-}" == refs/heads/main ]]; then
  [[ -f owner-dist/AstraCode-release.apk ]]
  adb uninstall com.astracode
  launch owner-release com.astracode owner-dist/AstraCode-release.apk
fi
