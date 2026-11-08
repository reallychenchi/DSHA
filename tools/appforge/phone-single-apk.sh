#!/usr/bin/env bash
set -euo pipefail
umask 077

if [[ $# != 3 || ! "$2" =~ ^[a-f0-9]{64}$ ]]; then
  echo "Usage: bash phone-single-apk.sh INPUT_APK EXPECTED_SHA256 NEW_EVIDENCE_DIRECTORY" >&2
  exit 2
fi
if [[ "$(uname -s):$(uname -m)" != Linux:aarch64 ]]; then
  echo "This probe requires Linux arm64 in the phone's Standard Ubuntu environment." >&2
  exit 2
fi

for tool in jadx apktool aapt2 zipalign apksigner keytool python3 sha256sum; do
  command -v "$tool" >/dev/null || { echo "Missing required tool: $tool" >&2; exit 2; }
done
gnu_time=${APPFORGE_GNU_TIME:-/usr/bin/time}
test -x "$gnu_time"
probe_dir=$(cd "$(dirname "$0")" && pwd)
input=$(realpath "$1")
expected_hash=$2
if [[ "$expected_hash" != "$(sha256sum "$input" | cut -d ' ' -f 1)" ]]; then
  echo "Input APK SHA-256 mismatch." >&2
  exit 2
fi
mkdir -- "$3"
cd -- "$3"
exec > >(tee run.log) 2>&1

printf 'Kernel: %s\n' "$(uname -sm)"
df -Pk .
jadx --version
apktool --version
aapt2 version
apksigner version
cp -- "$input" original.apk
chmod a-w original.apk
printf '%s  %s\n' "$expected_hash" original.apk > original.sha256
sha256sum -c original.sha256
aapt2 dump badging original.apk > original.badging.txt
grep -q "^package: name='cn.appforge.sprint0.fixture' versionCode='1'" original.badging.txt
apksigner verify --print-certs original.apk > original.verify.txt

measure() {
  local stage=$1
  shift
  "$gnu_time" -f "$stage elapsed_s=%e peak_rss_kib=%M exit=%x" -a -o timings.txt "$@"
}

mkdir framework
measure jadx jadx --output-dir jadx original.apk
test -f jadx/sources/cn/appforge/sprint0/fixture/FixtureActivity.java
measure decode apktool d -p framework -o decoded original.apk
test -f decoded/smali/cn/appforge/sprint0/fixture/FixtureActivity.smali
python3 "$probe_dir/replace-fixture-message.py" decoded/res/values/strings.xml

measure rebuild apktool b -p framework --aapt "$(command -v aapt2)" -o unsigned.apk decoded
measure align zipalign -f 4 unsigned.apk aligned.apk

# Ephemeral signing material for the self-owned probe fixture.
fixture_password=$(python3 -c 'import secrets; print(secrets.token_hex(16))')
export fixture_password
trap 'rm -f -- probe-key.p12' EXIT
keytool -genkeypair -keyalg RSA -keysize 2048 -validity 30 -dname "CN=AppForge Sprint 0 Phone" \
  -alias fixture -keystore probe-key.p12 -storepass:env fixture_password
measure sign apksigner sign --ks probe-key.p12 --ks-key-alias fixture \
  --ks-pass env:fixture_password --out rebuilt.apk aligned.apk
unset fixture_password
zipalign -c 4 rebuilt.apk
apksigner verify --verbose --print-certs rebuilt.apk > rebuilt.verify.txt
aapt2 dump badging rebuilt.apk > rebuilt.badging.txt
grep -q "^package: name='cn.appforge.sprint0.fixture' versionCode='1'" rebuilt.badging.txt
grep -q "^launchable-activity: name='cn.appforge.sprint0.fixture.FixtureActivity'" rebuilt.badging.txt
aapt2 dump resources rebuilt.apk > rebuilt.resources.txt
grep -q 'AppForge fixture rebuilt' rebuilt.resources.txt

original_signer=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' original.verify.txt)
rebuilt_signer=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' rebuilt.verify.txt)
test -n "$original_signer"
test -n "$rebuilt_signer"
test "$original_signer" != "$rebuilt_signer"
sha256sum -c original.sha256
test "$expected_hash" = "$(sha256sum "$input" | cut -d ' ' -f 1)"
sha256sum rebuilt.apk > rebuilt.sha256
du -sk .
df -Pk .
printf 'PASS: phone-side static checks. Open the output APK through the system installer for runtime checks.\n'
