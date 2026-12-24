#!/usr/bin/env bash
# Authorized owner-key signing, only in the main-push CI step; never distribute private material.
set +x
set -euo pipefail
umask 077
fail() { echo "::error::Owner release signing or verification failed."; exit 1; }
[[ "${GITHUB_EVENT_NAME:-}" == push && "${GITHUB_REF:-}" == refs/heads/main ]] || fail
[[ $# == 2 ]] || fail
input="$1"
output="$2"
[[ "$input" == app/build/outputs/apk/release/app-release-unsigned.apk ]]
[[ "$output" == owner-dist/AstraCode-release.apk || "$output" == owner-dist/AstraCode-direct-release.apk ]] || fail
[[ -f "$input" && ! -L "$input" && -n "${ASTRA_KEYSTORE_BASE64:-}" && -n "${ASTRA_STORE_PASSWORD:-}" && -n "${ASTRA_KEY_PASSWORD:-}" && "${ASTRA_KEY_ALIAS:-}" == astracode ]] || fail
sdk="$ANDROID_HOME/build-tools/36.0.0"
tmp=$(mktemp -d "$RUNNER_TEMP/astra-owner-signing.XXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p owner-dist
[[ ! -e "$output" && ! -L "$output" ]] || fail
if ! python3 -c 'import os,base64,sys; b=base64.b64decode("".join(os.environ["ASTRA_KEYSTORE_BASE64"].split()),validate=True); assert 0 < len(b) <= 65536; open(sys.argv[1],"xb").write(b)' "$tmp/owner.p12" 2>/dev/null; then fail; fi
chmod 600 "$tmp/owner.p12"
if ! keytool -exportcert -keystore "$tmp/owner.p12" -storetype PKCS12 -alias "$ASTRA_KEY_ALIAS" -storepass:env ASTRA_STORE_PASSWORD -file "$tmp/public.der" >/dev/null 2>&1; then fail; fi
expected="603A3F9AF8BD2AC924180E26709953E4438ECF781D289866D78264B230B6F3FA"
fingerprint=$(sha256sum "$tmp/public.der" | cut -d ' ' -f 1 | tr '[:lower:]' '[:upper:]')
[[ "$fingerprint" == "$expected" ]] || fail
unzip -tq "$input" >/dev/null
"$sdk/zipalign" -c 4 "$input" >/dev/null
"$sdk/aapt" dump badging "$input" > "$tmp/input.badging"
if ! "$sdk/apksigner" sign --ks "$tmp/owner.p12" --ks-type PKCS12 --ks-key-alias "$ASTRA_KEY_ALIAS" --ks-pass env:ASTRA_STORE_PASSWORD --key-pass env:ASTRA_KEY_PASSWORD --v4-signing-enabled false --out "$tmp/signed.apk" "$input" >/dev/null 2>&1; then fail; fi
# Private signing material is no longer required after signing.
rm -f -- "$tmp/owner.p12"
unset ASTRA_KEYSTORE_BASE64 ASTRA_STORE_PASSWORD ASTRA_KEY_PASSWORD
unzip -tq "$tmp/signed.apk" >/dev/null
"$sdk/zipalign" -c 4 "$tmp/signed.apk" >/dev/null
"$sdk/apksigner" verify --verbose --print-certs "$tmp/signed.apk" > "$tmp/verification"
[[ "$(grep -c '^Signer #[0-9][0-9]* certificate SHA-256 digest:' "$tmp/verification")" == 1 ]] || fail
actual=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' "$tmp/verification" | tr '[:lower:]' '[:upper:]')
[[ "$actual" == "$expected" ]] || fail
"$sdk/aapt" dump badging "$tmp/signed.apk" > "$tmp/output.badging"
package_before=$(grep '^package: ' "$tmp/input.badging")
package_after=$(grep '^package: ' "$tmp/output.badging")
[[ "$package_before" == "$package_after" && "$package_after" =~ ^package:\ name=\'com\.astracode\'\ versionCode=\'[0-9]+\'\ versionName=\'[^\']+\' ]] || fail
if grep -q '^application-debuggable' "$tmp/output.badging"; then fail; fi
cp -- "$tmp/signed.apk" "$output"
cmp -s -- "$tmp/signed.apk" "$output" || fail
echo "Verified owner-signed APK: $output"
echo "$package_after"
echo "Owner certificate SHA-256: $actual"
sha256sum "$output"
