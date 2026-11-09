#!/usr/bin/env bash
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd)
fixture="$repo/tools/appforge/ad-fixture"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set Android SDK path}}
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-34/android.jar"
java_bin="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
mkdir -p "$repo/build/appforge"
work=$(mktemp -d "$repo/build/appforge/ad-fixture.XXXXXX")
cd "$work"
mkdir generated classes dex
"$tools/aapt2" compile --dir "$fixture/res" -o resources.zip
"$tools/aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" \
  --java generated -o unsigned.apk resources.zip
"$java_bin/javac" --release 8 -classpath "$platform" -d classes "$fixture/FixtureActivity.java" \
  generated/cn/appforge/sprint1/adfixture/R.java
"$tools/d8" --min-api 30 --output dex classes/cn/appforge/sprint1/adfixture/*.class
zip -q -j unsigned.apk dex/classes.dex
"$tools/zipalign" -f 4 unsigned.apk aligned.apk
key_dir=$(mktemp -d)
trap 'rm -f "$key_dir/fixture.p12"; rmdir "$key_dir"' EXIT
export APPFORGE_FIXTURE_PASSWORD
APPFORGE_FIXTURE_PASSWORD=$(openssl rand -hex 24)
"$java_bin/keytool" -genkeypair -keyalg RSA -keysize 2048 -validity 30 \
  -dname "CN=AppForge Ad Fixture" -alias fixture -keystore "$key_dir/fixture.p12" \
  -storepass:env APPFORGE_FIXTURE_PASSWORD
"$tools/apksigner" sign --ks "$key_dir/fixture.p12" --ks-pass env:APPFORGE_FIXTURE_PASSWORD \
  --v4-signing-enabled false --out original.apk aligned.apk
unset APPFORGE_FIXTURE_PASSWORD
"$tools/apksigner" verify original.apk
shasum -a 256 original.apk
printf '%s\n' "$work/original.apk"
