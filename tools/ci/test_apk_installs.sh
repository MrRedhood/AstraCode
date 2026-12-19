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
  local variant="$1" package="$2"
  echo "Installing $variant as $package"
  adb install "dist/AstraCode-$variant.apk"
  adb shell am start -W -n "$package/com.astracode.app.MainActivity" | tee "$RUNNER_TEMP/start-$variant"
  grep -q 'Status: ok' "$RUNNER_TEMP/start-$variant"
  sleep 3
  adb shell pidof "$package"
  adb shell am force-stop "$package"
}

launch release com.astracode
launch standalone com.astracode.standalone
launch preview com.astracode.preview
# Debug and release have the same ID but different certificates.
adb uninstall com.astracode
launch debug com.astracode
