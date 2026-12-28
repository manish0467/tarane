#!/usr/bin/env bash
# Run only after verifying the stable release APK and its checksum.
set -euo pipefail
apk=${1:?Verified universal APK required}
output=$(realpath -m "${2:?New Pages output directory required}")
[[ ! -e "$output" && ${apk##*/} =~ ^tarane-[0-9]+\.[0-9]+\.[0-9]+-android-universal\.apk$ ]]
[[ ${FDROID_KEYSTORE_PASSWORD:?} =~ ^[a-f0-9]{64}$ && ${FDROID_KEY_ALIAS:?} == tarane-index ]]
fingerprint=adb60db78702c75d3f52aea9aa1aadfb9bd6195385a2275bdc94d162da6f76bd
umask 077
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{repo,metadata/app.tarane}
cp "$apk" "$work/repo/"
cp -r fastlane/metadata/android/. "$work/metadata/app.tarane/"
cp docs/icon.png "$work/icon.png"
cd "$work"
printf '%s' "${FDROID_KEYSTORE_BASE64:?}" | base64 --decode > repo.p12
cat > config.yml <<EOF
repo_url: "https://manish0467.github.io/tarane/fdroid/repo"
repo_name: "Tarane"
repo_icon: "icon.png"
repo_description: "Official stable Tarane releases for Android."
archive_older: 0
keystore: "repo.p12"
keystorepass: "$FDROID_KEYSTORE_PASSWORD"
repo_keyalias: "$FDROID_KEY_ALIAS"
keypass: "$FDROID_KEYSTORE_PASSWORD"
EOF
unset FDROID_KEYSTORE_BASE64 FDROID_KEYSTORE_PASSWORD FDROID_KEY_ALIAS
fdroid update --create-metadata --use-date-from-apk
test -s repo/index-v1.jar
rm -rf repo/status  # fdroidserver reports include local tool paths.
# The signed v2 entry commits to the index, which in turn commits to the APK.
signer=$(apksigner verify --min-sdk-version 23 --max-sdk-version 23 --print-certs repo/entry.jar)
test "$(sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' <<<"$signer")" = "$fingerprint"
python3 - "${apk##*/}" <<'PY'
import hashlib, json, pathlib, sys, zipfile
repo = pathlib.Path("repo")
with zipfile.ZipFile(repo / "entry.jar") as jar:
    entry = json.loads(jar.read("entry.json"))
index = (repo / "index-v2.json").read_bytes()
if hashlib.sha256(index).hexdigest() != entry["index"]["sha256"]:
    sys.exit("Index digest mismatch")
packages = json.loads(index)["packages"]
if set(packages) != {"app.tarane"}:
    sys.exit("Unexpected package list")
version, = packages["app.tarane"]["versions"].values()
apk = repo / sys.argv[1]
if version["file"]["name"] != "/" + apk.name or version["file"]["sha256"] != hashlib.sha256(apk.read_bytes()).hexdigest():
    sys.exit("Unexpected APK in index")
PY
mkdir -p "$output/fdroid"
cp -r repo "$output/fdroid/"
