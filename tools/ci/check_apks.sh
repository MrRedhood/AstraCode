#!/usr/bin/env bash
set -euo pipefail
sdk="$ANDROID_HOME/build-tools/36.0.0"
mkdir -p dist
for variant in debug preview release standalone; do
  apk="dist/AstraCode-$variant.apk"
  cp "app/build/outputs/apk/$variant/app-$variant.apk" "$apk"
  unzip -tq "$apk"
  "$sdk/zipalign" -c 4 "$apk"
  "$sdk/apksigner" verify --verbose --print-certs "$apk"
  report="$RUNNER_TEMP/$variant.txt"
  "$sdk/aapt" dump badging "$apk" > "$report"
  expected=com.astracode
  case "$variant" in
    preview|standalone) expected="com.astracode.$variant" ;;
  esac
  grep -F "package: name='$expected'" "$report"
  if [[ "$variant" == release || "$variant" == standalone ]]; then
    if grep -q '^application-debuggable' "$report"; then
      echo "::error::$variant must have debugging disabled"
      exit 1
    fi
  else
    grep '^application-debuggable' "$report"
  fi
done
grep -F "application-label:'AstraCode Preview'" "$RUNNER_TEMP/preview.txt"
grep -F "application-label:'AstraCode Standalone'" "$RUNNER_TEMP/standalone.txt"
{
  echo '### Android downloads'
  echo 'Open one APK directly. Standalone has separate storage and can coexist with the regular and Preview apps.'
  echo 'Both release builds use a temporary CI certificate for testing. Keep existing installations with important data.'
  echo '#### SHA-256'
  echo '```'
  sha256sum dist/*.apk
  echo '```'
} | tee -a "$GITHUB_STEP_SUMMARY"
