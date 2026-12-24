#!/usr/bin/env bash
# Real host/offline/emulator precursor; physical ARM64 on-phone build remains separate.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TEMP="${RUNNER_TEMP:?}/astra-airplane-journey"
test ! -e "$TEMP"
mkdir -p "$TEMP"
export ASTRA_JOURNEY_ROOT="$TEMP"
export ASTRA_REPO="$ROOT"
python3 - <<'PY'
from pathlib import Path
import os,json
root=Path(os.environ['ASTRA_REPO'])
out=Path(os.environ['ASTRA_JOURNEY_ROOT'])
files=json.loads((root/'app/src/main/assets/starters/android.json').read_text())
main='app/src/main/java/dev/astra/starter/MainActivity.kt'
for name,label in [('warm','AstraWarmFixture'),('offline','AstraOfflineJourneyVerified'),('missing','AstraMissingCacheMustFail')]:
    dest=out/name
    for rel,body in files.items():
        path=dest/rel
        path.parent.mkdir(parents=True,exist_ok=True)
        if rel==main:
            body=body.replace('class MainActivity : Activity()',f'const val VISIBLE_LABEL = "{label}"\n\nclass MainActivity : Activity()').replace('"Tap to count"','VISIBLE_LABEL')
        if rel=='app/build.gradle.kts':
            body += '\n dependencies { testImplementation("junit:junit:4.13.2") }\n'
        path.write_text(body)
    test=dest/'app/src/test/java/dev/astra/starter/LabelTest.kt'
    test.parent.mkdir(parents=True,exist_ok=True)
    test.write_text('package dev.astra.starter\nimport org.junit.Test\nimport org.junit.Assert.assertEquals\nclass LabelTest { @Test fun editedLabel() { assertEquals("'+label+'",VISIBLE_LABEL) } }\n')
PY
GRADLE_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
GRADLE="$(find "$GRADLE_HOME/wrapper/dists/gradle-9.3.1-bin" -path '*/gradle-9.3.1/bin/gradle' -type f -print -quit)"
test -n "$GRADLE" && test -x "$GRADLE"
# Online setup ONLY. Actual fresh project is never built before disconnection.
"$GRADLE" -p "$TEMP/warm" :app:testDebugUnitTest :app:assembleRelease --no-daemon --max-workers=2
cat > "$TEMP/isolated.sh" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
ip link set lo up
# Namespace must have only loopback, and no default route.
test "$(ip -o link show | wc -l)" -eq 1
test -z "$(ip route show default)"
exec runuser -u "$1" -- env HOME="$2" PATH="$3" JAVA_HOME="$4" ANDROID_HOME="$5" ANDROID_SDK_ROOT="$5" GRADLE_USER_HOME="$6" "$7" -p "$8" --offline --no-daemon --max-workers=2 :app:testDebugUnitTest :app:assembleRelease
SH
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}"
user="$(id -un)"
sudo unshare --net bash "$TEMP/isolated.sh" "$user" "$HOME" "$PATH" "$JAVA_HOME" "$sdk" "$GRADLE_HOME" "$GRADLE" "$TEMP/offline"
test -f "$TEMP/offline/app/build/test-results/testDebugUnitTest/TEST-dev.astra.starter.LabelTest.xml"
python3 - "$TEMP/offline/app/build/test-results/testDebugUnitTest/TEST-dev.astra.starter.LabelTest.xml" <<'PY'
import sys,xml.etree.ElementTree as ET
root=ET.parse(sys.argv[1]).getroot()
assert root.attrib['tests']=='1' and root.attrib['failures']=='0' and root.attrib['errors']=='0' and root.attrib.get('skipped','0')=='0'
PY
mkdir "$TEMP/empty-cache"
if sudo unshare --net bash "$TEMP/isolated.sh" "$user" "$HOME" "$PATH" "$JAVA_HOME" "$sdk" "$TEMP/empty-cache" "$GRADLE" "$TEMP/missing" > "$TEMP/missing.log" 2>&1; then
  echo "Unexpected success without dependency cache"; exit 1
fi
grep -Ei 'offline mode|not available for offline|No cached version|could not resolve|Plugin .* was not found' "$TEMP/missing.log"
test ! -e "$TEMP/missing/app/build/outputs/apk/release/app-release-unsigned.apk"
unsigned="$TEMP/offline/app/build/outputs/apk/release/app-release-unsigned.apk"
test -f "$unsigned"
unzip -tq "$unsigned"
# Disposable fixture key only; never the AstraCode production key.
keytool -genkeypair -keystore "$TEMP/fixture.p12" -storetype PKCS12 -storepass fixturepass -keypass fixturepass -alias offline-fixture -dname "CN=Astra Offline CI Fixture" -keyalg RSA -keysize 2048 -validity 1 -noprompt
"$sdk/build-tools/36.0.0/zipalign" -f 4 "$unsigned" "$TEMP/aligned.apk"
"$sdk/build-tools/36.0.0/apksigner" sign --ks "$TEMP/fixture.p12" --ks-pass pass:fixturepass --key-pass pass:fixturepass --out "$TEMP/journey.apk" "$TEMP/aligned.apk"
"$sdk/build-tools/36.0.0/apksigner" verify --verbose --print-certs "$TEMP/journey.apk"
"$sdk/build-tools/36.0.0/zipalign" -c 4 "$TEMP/journey.apk"
unzip -tq "$TEMP/journey.apk"
rm -f "$TEMP/fixture.p12"
