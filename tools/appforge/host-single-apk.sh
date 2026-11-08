#!/usr/bin/env bash
set -euo pipefail
umask 077

repo=$(cd "$(dirname "$0")/../.." && pwd)
fixture="$repo/tools/appforge/fixture"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_SDK_ROOT or ANDROID_HOME}}
java_bin="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
build_tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-34/android.jar"
aapt2="$build_tools/aapt2"
zipalign="$build_tools/zipalign"
apksigner="$build_tools/apksigner"

mkdir -p "$repo/build/appforge"
run=$(mktemp -d "$repo/build/appforge/host-single-apk.XXXXXX")
printf 'Evidence directory: %s\n' "$run"
cd "$run"
exec > >(tee "$run/run.log") 2>&1
export JAVA_HOME
export PATH="$java_bin:$PATH"

apktool --version
jadx --version
"$aapt2" version
"$apksigner" version
mkdir generated classes dex framework
"$aapt2" compile --dir "$fixture/res" -o resources.zip
"$aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" \
  --java generated -o original-unsigned.apk resources.zip
"$java_bin/javac" --release 8 -classpath "$platform" -d classes \
  "$fixture/FixtureActivity.java" generated/cn/appforge/sprint0/fixture/R.java
"$build_tools/d8" --min-api 30 --output dex classes/cn/appforge/sprint0/fixture/*.class
zip -q -j original-unsigned.apk dex/classes.dex

# These throwaway keys are generated per run and used only by this fixture.
fixture_password=$(openssl rand -hex 16)
export fixture_password
for identity in original rebuilt; do
  "$java_bin/keytool" -genkeypair -keyalg RSA -keysize 2048 -validity 30 \
    -dname "CN=AppForge Sprint 0 ${identity} fixture" -alias fixture \
    -keystore "$identity.p12" -storepass:env fixture_password
done

sign_fixture() {
  local name=$1
  "$zipalign" -P 16 -f 4 "$name-unsigned.apk" "$name-aligned.apk"
  "$apksigner" sign --ks "$name.p12" --ks-key-alias fixture \
    --ks-pass env:fixture_password --v4-signing-enabled false \
    --out "$name.apk" "$name-aligned.apk"
  "$zipalign" -c -P 16 4 "$name.apk"
  "$apksigner" verify --verbose --print-certs "$name.apk" > "$name.verify.txt"
  "$aapt2" dump badging "$name.apk" > "$name.badging.txt"
}

sign_fixture original
chmod a-w original.apk
shasum -a 256 original.apk > original.sha256
jadx --output-dir jadx original.apk
test -f jadx/sources/cn/appforge/sprint0/fixture/FixtureActivity.java
apktool d -p framework -o decoded original.apk
test -f decoded/smali/cn/appforge/sprint0/fixture/FixtureActivity.smali

python3 "$repo/tools/appforge/replace-fixture-message.py" decoded/res/values/strings.xml

apktool b -p framework --aapt "$aapt2" -o rebuilt-unsigned.apk decoded
sign_fixture rebuilt
unset fixture_password

for name in original rebuilt; do
  grep -q "^package: name='cn.appforge.sprint0.fixture' versionCode='1'" "$name.badging.txt"
  grep -q "^launchable-activity: name='cn.appforge.sprint0.fixture.FixtureActivity'" "$name.badging.txt"
  "$aapt2" dump resources "$name.apk" > "$name.resources.txt"
  grep -q "AppForge fixture $name" "$name.resources.txt"
done
original_signer=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' original.verify.txt)
rebuilt_signer=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' rebuilt.verify.txt)
test -n "$original_signer"
test -n "$rebuilt_signer"
test "$original_signer" != "$rebuilt_signer"
shasum -a 256 -c original.sha256
shasum -a 256 rebuilt.apk > rebuilt.sha256
printf 'PASS: host single APK decode, rebuild, alignment, signing and static resource verification\n'
