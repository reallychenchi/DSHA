#!/usr/bin/env bash
# 自有通用分析样本；不覆盖旧夹具，也不保存测试私钥。
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd)
fixture="$repo/tools/appforge/reader-fixture"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set Android SDK path}}
tools="$sdk/build-tools/37.0.0"
platform="$sdk/platforms/android-34/android.jar"
java_bin="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
mkdir -p "$repo/build/appforge"
work=$(mktemp -d "$repo/build/appforge/reader-fixture.XXXXXX")
key_dir=$(mktemp -d)
trap 'rm -f "$key_dir/fixture.p12"; rmdir "$key_dir"' EXIT
cd "$work"
mkdir generated classes dex
"$tools/aapt2" compile --dir "$fixture/res" -o resources.zip
"$tools/aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" \
  --java generated -A "$fixture/assets" -o unsigned.apk resources.zip
"$java_bin/javac" --release 8 -classpath "$platform" -d classes \
  "$fixture/ReaderActivity.java" generated/org/appforge/samples/reader/R.java
"$tools/d8" --min-api 30 --output dex classes/org/appforge/samples/reader/*.class
zip -q -j unsigned.apk dex/classes.dex
"$tools/zipalign" -f -P 16 4 unsigned.apk aligned.apk
export APPFORGE_READER_PASSWORD
APPFORGE_READER_PASSWORD=$(openssl rand -hex 24)
"$java_bin/keytool" -genkeypair -keyalg RSA -keysize 2048 -validity 365 \
  -dname "CN=AppForge Reader Fixture" -alias fixture -keystore "$key_dir/fixture.p12" \
  -storepass:env APPFORGE_READER_PASSWORD >/dev/null 2>&1
"$tools/apksigner" sign --ks "$key_dir/fixture.p12" --ks-pass env:APPFORGE_READER_PASSWORD \
  --v4-signing-enabled false --out original.apk aligned.apk
unset APPFORGE_READER_PASSWORD
"$tools/apksigner" verify --verbose --print-certs original.apk > signature.txt
"$tools/aapt2" dump badging original.apk > identity.txt
shasum -a 256 original.apk
printf '%s\n' "$work/original.apk"
