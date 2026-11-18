#!/usr/bin/env bash
# 仅构建自有、无界面的三成员夹具；不会安装或修改任何设备。
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd)
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set Android SDK path}}
tools="$sdk/build-tools/37.0.0"
platform=${APPFORGE_FIXTURE_PLATFORM:-"$sdk/platforms/android-37.0/android.jar"}
java_bin="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
fixture="$repo/tools/appforge/split-fixture"
if [[ ! -f "$platform" ]]; then
  printf 'Missing pinned Android platform: %s\n' "$platform" >&2
  exit 1
fi
mkdir -p "$repo/build/appforge"
work=$(mktemp -d "$repo/build/appforge/split-inventory-fixture.XXXXXX")
key_dir=$(mktemp -d)
trap 'rm -f "$key_dir/fixture.p12"; rmdir "$key_dir"' EXIT
export APPFORGE_FIXTURE_PASSWORD
APPFORGE_FIXTURE_PASSWORD=$(openssl rand -hex 24)
"$java_bin/keytool" -genkeypair -keyalg RSA -keysize 2048 -validity 30 \
  -dname "CN=AppForge Split Inventory Fixture" -alias fixture \
  -keystore "$key_dir/fixture.p12" -storepass:env APPFORGE_FIXTURE_PASSWORD
for member in base alpha beta; do
  "$tools/aapt2" link -I "$platform" --manifest "$fixture/$member.xml" \
    -o "$work/$member-unsigned.apk"
  "$tools/zipalign" -f -P 16 4 "$work/$member-unsigned.apk" "$work/$member-aligned.apk"
  "$tools/apksigner" sign --ks "$key_dir/fixture.p12" \
    --ks-pass env:APPFORGE_FIXTURE_PASSWORD --v4-signing-enabled false \
    --out "$work/$member.apk" "$work/$member-aligned.apk"
  "$tools/apksigner" verify --verbose --print-certs "$work/$member.apk" > "$work/$member-signature.txt"
  "$tools/zipalign" -c -P 16 4 "$work/$member.apk"
  "$tools/aapt" dump badging "$work/$member.apk" > "$work/$member-badging.txt"
done
unset APPFORGE_FIXTURE_PASSWORD
python3 - "$work" <<'PY'
import hashlib, json, re, sys, zipfile
from pathlib import Path
root = Path(sys.argv[1])
members = []
signer = None
for name in ['base', 'alpha', 'beta']:
    badging = (root / (name + '-badging.txt')).read_text()
    assert "package: name='cn.appforge.sprint1.splitinventoryqa'" in badging
    assert "versionCode='1'" in badging
    if name != 'base':
        assert "split='" + name + "'" in badging
    signature = (root / (name + '-signature.txt')).read_text()
    value = re.search(r'certificate SHA-256 digest: ([a-f0-9]{64})', signature).group(1)
    if signer is not None:
        assert value == signer
    signer = value
    file = root / (name + '.apk')
    members.append(dict(name=file.name, bytes=file.stat().st_size,
                        sha256=hashlib.sha256(file.read_bytes()).hexdigest()))
with zipfile.ZipFile(root / 'AppForge-SplitInventory.apks', 'w', zipfile.ZIP_STORED) as archive:
    for member in members:
        archive.write(root / member['name'], member['name'])
(root / 'expected.json').write_text(json.dumps(dict(
    packageName='cn.appforge.sprint1.splitinventoryqa', versionCode=1,
    signerSha256=signer, members=members), indent=2) + '\n')
print(root)
PY
