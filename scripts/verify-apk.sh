#!/usr/bin/env bash
set -euo pipefail
apk=${1:?APK path required}
version=${2:?Version required}
tools=$(find "${ANDROID_HOME:?}/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
cert=c3f11e13700b029196a388d53dc4ccce15696b95347cf3e1601ef64353e99871
signers=$("$tools/apksigner" verify --print-certs "$apk")
test "$(sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' <<<"$signers")" = "$cert"
package=$("$tools/aapt2" dump badging "$apk" | sed -n '1p')
[[ "$package" == "package: name='app.tarane' "*"versionName='$version'"* ]]
for name in Inter-OFL.txt LICENSE NOTICE THIRD_PARTY.md THIRD_PARTY.txt; do
    unzip -p "$apk" "assets/licenses/$name" | grep . >/dev/null
done
