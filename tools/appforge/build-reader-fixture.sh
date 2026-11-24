#!/usr/bin/env bash
# 自有通用分析样本；不覆盖旧夹具，也不保存测试私钥。
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd)
fixture="$repo/tools/appforge/reader-fixture"
fixture_package=${1-org.appforge.samples.reader}
minimum_sdk=30
target_sdk=34
required_library=''
fixture_label='AppForge Signer Fixture'
if [[ $# -gt 1 ]] || { [[ "$fixture_package" != org.appforge.samples.reader ]] &&
    [[ "$fixture_package" != org.appforge.samples.legacyreader ]] &&
    [[ "$fixture_package" != org.appforge.samples.installrejection ]] &&
    [[ "$fixture_package" != org.appforge.samples.missinglibrary ]] &&
    ! [[ "$fixture_package" =~ ^org\.appforge\.signerprobe\.[a-z][a-z0-9_]*$ ]]; }; then
  echo 'APPFORGE_FIXTURE_ARGUMENTS: optional package must be an owned reader, legacyreader, installrejection, missinglibrary or org.appforge.signerprobe.<name>' >&2
  exit 2
fi
if [[ "$fixture_package" == org.appforge.samples.missinglibrary ]]; then
  fixture_label='AppForge Missing Library Fixture'
  required_library='org.appforge.qa.requiredlibrary.r20261124'
fi
if [[ "$fixture_package" == org.appforge.samples.installrejection ]]; then
  minimum_sdk=21
  target_sdk=22
  fixture_label='AppForge Install Rejection Fixture'
fi
if [[ "$fixture_package" == org.appforge.samples.legacyreader ]]; then
  minimum_sdk=21
  fixture_label='AppForge Legacy Reader Fixture'
fi
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set Android SDK path}}
tools="$sdk/build-tools/37.0.0"
platform="$sdk/platforms/android-34/android.jar"
java_bin="${JAVA_HOME:?Set JAVA_HOME to JDK 17}/bin"
mkdir -p "$repo/build/appforge"
work=$(mktemp -d "$repo/build/appforge/reader-fixture.XXXXXX")
if [[ "$fixture_package" != org.appforge.samples.reader ]]; then
  python3 - "$fixture" "$work/fixture-source" "$fixture_package" "$minimum_sdk" "$fixture_label" "$target_sdk" "$required_library" <<'PY'
from pathlib import Path
import shutil,sys
source,target,package,minimum,label=Path(sys.argv[1]),Path(sys.argv[2]),sys.argv[3],int(sys.argv[4]),sys.argv[5]
target_sdk=int(sys.argv[6])
required_library=sys.argv[7]
shutil.copytree(source,target)
for name in ('AndroidManifest.xml','ReaderActivity.java'):
    path=target/name
    text=path.read_text()
    if text.count('org.appforge.samples.reader') != 1:
        raise SystemExit('APPFORGE_FIXTURE_SOURCE_CHANGED')
    path.write_text(text.replace('org.appforge.samples.reader',package))
path=target/'AndroidManifest.xml'
text=path.read_text()
if text.count('minSdkVersion="30"') != 1 or text.count('targetSdkVersion="34"') != 1:
    raise SystemExit('APPFORGE_FIXTURE_SOURCE_CHANGED')
text=text.replace('minSdkVersion="30"', 'minSdkVersion="'+str(minimum)+'"') \
         .replace('targetSdkVersion="34"', 'targetSdkVersion="'+str(target_sdk)+'"')
if required_library:
    application='<application android:label="@string/reader_title" android:allowBackup="false">'
    if text.count(application) != 1:
        raise SystemExit('APPFORGE_FIXTURE_SOURCE_CHANGED')
    text=text.replace(application, application+'\n        <uses-library android:name="'+required_library+'" android:required="true" />')
path.write_text(text)
path=target/'res/values/reader.xml'
text=path.read_text()
if text.count('AppForge Reader Fixture') != 1:
    raise SystemExit('APPFORGE_FIXTURE_SOURCE_CHANGED')
path.write_text(text.replace('AppForge Reader Fixture',label))
PY
  fixture="$work/fixture-source"
fi
package_path=${fixture_package//.//}
key_dir=$(mktemp -d)
trap 'rm -f "$key_dir/fixture.p12"; rmdir "$key_dir"' EXIT
cd "$work"
mkdir generated classes dex
"$tools/aapt2" compile --dir "$fixture/res" -o resources.zip
"$tools/aapt2" link -I "$platform" --manifest "$fixture/AndroidManifest.xml" \
  --java generated -A "$fixture/assets" -o unsigned.apk resources.zip
"$java_bin/javac" -J-Xmx256m --release 8 -classpath "$platform" -d classes \
  "$fixture/ReaderActivity.java" "generated/$package_path/R.java"
"$tools/d8" --min-api "$minimum_sdk" --lib "$platform" --output dex "classes/$package_path/"*.class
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
