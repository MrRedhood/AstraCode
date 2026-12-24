#!/usr/bin/env bash
set -euo pipefail
sdk="$ANDROID_HOME/build-tools/36.0.0"
mkdir -p dist
test_key="$RUNNER_TEMP/emulator-only.p12"
trap 'rm -f "$test_key"' EXIT
keytool -genkeypair -storetype PKCS12 -keystore "$test_key" -storepass android -keypass android \
  -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 30 -dname 'CN=Emulator Test Only' 
for variant in debug preview release standalone; do
  apk="dist/AstraCode-$variant.apk"
  if [[ "$variant" == release || "$variant" == standalone ]]; then
    # Only used on the disposable emulator. Never distribute this copy.
    "$sdk/apksigner" sign --ks "$test_key" --ks-key-alias androiddebugkey \
      --ks-pass pass:android --key-pass pass:android --out "$apk" \
      "app/build/outputs/apk/$variant/app-$variant-unsigned.apk"
  else
    cp "app/build/outputs/apk/$variant/app-$variant.apk" "$apk"
  fi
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
  echo 'Debug and preview can be installed directly. Main push additionally signs and verifies owner release artifacts with the existing private signing key.'
  echo 'Test copies of release and standalone stay on the runner.'
  echo '#### SHA-256'
  echo '```'
  sha256sum dist/AstraCode-{debug,preview}.apk
  echo '```'
} | tee -a "$GITHUB_STEP_SUMMARY"
