#!/usr/bin/env bash
# 自有回环 WebView 对照夹具；不读取应用数据，不保留测试私钥。
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd)
fixture="$repo/tools/appforge/webview-probe"
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set Android SDK path}}
tools="$sdk/build-tools/37.0.0"
platform="$sdk/platforms/android-34/android.jar"
java_bin="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
mkdir -p "$repo/build/appforge"
work=$(mktemp -d "$repo/build/appforge/webview-probe.XXXXXX")
key_dir=$(mktemp -d)
trap 'rm -f "$key_dir/probe.p12"; rmdir "$key_dir"' EXIT
cd "$work"
mkdir generated classes dex
"$tools/aapt2" compile --dir "$fixture/res" -o resources.zip
"$tools/aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" --version-code 1 --version-name 1.0 \
  --java generated -o unsigned.apk resources.zip
"$java_bin/javac" -J-Xmx256m --release 8 -encoding UTF-8 -classpath "$platform" -d classes "$fixture/ProbeActivity.java"
"$tools/d8" --min-api 30 --output dex "classes/org/appforge/tests/webviewprobe/"*.class
zip -q -j unsigned.apk dex/classes.dex
"$tools/zipalign" -f -P 16 4 unsigned.apk aligned.apk
export APPFORGE_WEBVIEW_PROBE_PASSWORD
APPFORGE_WEBVIEW_PROBE_PASSWORD=$(openssl rand -hex 24)
"$java_bin/keytool" -genkeypair -keyalg RSA -keysize 2048 -validity 365 -dname "CN=AppForge WebView Probe" \
  -alias probe -keystore "$key_dir/probe.p12" -storepass:env APPFORGE_WEBVIEW_PROBE_PASSWORD >/dev/null 2>&1
"$tools/apksigner" sign --ks "$key_dir/probe.p12" --ks-pass env:APPFORGE_WEBVIEW_PROBE_PASSWORD \
  --v4-signing-enabled false --out probe.apk aligned.apk
unset APPFORGE_WEBVIEW_PROBE_PASSWORD
"$tools/apksigner" verify --verbose --print-certs probe.apk > signature.txt
"$tools/aapt2" dump badging probe.apk > identity.txt
shasum -a 256 probe.apk
printf '%s\n' "$work/probe.apk"
