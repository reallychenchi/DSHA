#!/usr/bin/env bash
# 自有编译拒绝输入：不安装、不触碰既有夹具或产品工具，测试私钥随进程清理。
set -euo pipefail
umask 077
repo=$(cd "$(dirname "$0")/../.." && pwd)
sdk="$ANDROID_HOME"
java_bin="$JAVA_HOME/bin"
tools="$sdk/build-tools/37.0.0"
platform="$sdk/platforms/android-34/android.jar"
helper="$repo/tools/appforge/duplicate-plural-fixture.py"
fixture_package=$(python3 -c 'import runpy,sys; print(runpy.run_path(sys.argv[1])["PACKAGE"])' "$helper")
package_path=$(printf '%s' "$fixture_package" | tr . /)
mkdir -p "$repo/build/appforge"
work=$(mktemp -d "$repo/build/appforge/compile-rejection-fixture.XXXXXX")
key_dir=$(mktemp -d)
trap 'rm -f "$key_dir/fixture.p12"; rmdir "$key_dir"' EXIT
python3 - "$repo/tools/appforge/reader-fixture" "$work/fixture-source" "$fixture_package" <<'PY'
from pathlib import Path
import shutil,sys
source,target,package=Path(sys.argv[1]),Path(sys.argv[2]),sys.argv[3]
shutil.copytree(source,target)
for name in ("AndroidManifest.xml", "ReaderActivity.java"):
    path=target/name
    text=path.read_text()
    if text.count("org.appforge.samples.reader") != 1:
        raise SystemExit("APPFORGE_COMPILE_FIXTURE_SOURCE_CHANGED")
    path.write_text(text.replace("org.appforge.samples.reader", package))
path=target/"res/values/reader.xml"
text=path.read_text()
if text.count("AppForge Reader Fixture") != 1:
    raise SystemExit("APPFORGE_COMPILE_FIXTURE_SOURCE_CHANGED")
path.write_text(text.replace("AppForge Reader Fixture", "AppForge Compile Rejection Fixture"))
(target/"res/values/compile-rejection.xml").write_text(
    '<resources><plurals name="compile_rejection_probe">'
    '<item quantity="one">One owned probe</item>'
    '<item quantity="other">Other owned probes</item></plurals></resources>\n')
PY
cd "$work"
mkdir generated classes dex
"$tools/aapt2" compile --dir fixture-source/res -o resources.zip
"$tools/aapt2" link -I "$platform" --manifest fixture-source/AndroidManifest.xml \
  --java generated -A fixture-source/assets -o control-unsigned.apk resources.zip
"$java_bin/javac" -J-Xmx256m --release 8 -encoding UTF-8 -classpath "$platform" -d classes \
  fixture-source/ReaderActivity.java "generated/$package_path/R.java"
"$tools/d8" --min-api 30 --output dex "classes/$package_path/"*.class
zip -q -j control-unsigned.apk dex/classes.dex
python3 "$helper" --input control-unsigned.apk --output rejection-unsigned.apk
export APPFORGE_COMPILE_FIXTURE_PASSWORD
APPFORGE_COMPILE_FIXTURE_PASSWORD=$(openssl rand -hex 24)
"$java_bin/keytool" -genkeypair -keyalg RSA -keysize 2048 -validity 365 \
  -dname "CN=AppForge Compile Rejection Fixture" -alias fixture \
  -keystore "$key_dir/fixture.p12" -storepass:env APPFORGE_COMPILE_FIXTURE_PASSWORD >/dev/null 2>&1
for kind in control rejection; do
  "$tools/zipalign" -f -P 16 4 "$kind-unsigned.apk" "$kind-aligned.apk"
  "$tools/apksigner" sign --ks "$key_dir/fixture.p12" --ks-pass env:APPFORGE_COMPILE_FIXTURE_PASSWORD \
    --v4-signing-enabled false --out "$kind.apk" "$kind-aligned.apk"
  "$tools/apksigner" verify --verbose --print-certs "$kind.apk" > "$kind-signature.txt"
  "$tools/zipalign" -c -P 16 4 "$kind.apk"
  "$tools/aapt2" dump badging "$kind.apk" > "$kind-identity.txt"
done
unset APPFORGE_COMPILE_FIXTURE_PASSWORD
python3 - "$fixture_package" "$helper" <<'PY'
from pathlib import Path
import hashlib,json,re,sys,zipfile
package,helper=sys.argv[1:]
def sha(path): return hashlib.sha256(Path(path).read_bytes()).hexdigest()
certificates=[];artifacts={}
for kind in ("control","rejection"):
    signature=Path(kind+"-signature.txt").read_text()
    certificates.append(set(re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})",signature)))
    if "package: name='"+package+"' versionCode='7'" not in Path(kind+"-identity.txt").read_text():
        raise SystemExit("APPFORGE_COMPILE_FIXTURE_IDENTITY")
    artifacts[kind]={"file":kind+".apk","sha256":sha(kind+".apk"),"bytes":Path(kind+".apk").stat().st_size}
if len(certificates[0]) != 1 or certificates[0] != certificates[1]:
    raise SystemExit("APPFORGE_COMPILE_FIXTURE_SIGNER")
with zipfile.ZipFile("control.apk") as a, zipfile.ZipFile("rejection.apk") as b:
    unchanged=("AndroidManifest.xml","classes.dex","assets/fixture-owner.txt")
    if not all(a.read(name)==b.read(name) for name in unchanged):
        raise SystemExit("APPFORGE_COMPILE_FIXTURE_OTHER_MEMBERS")
proof={"schema":1,"scope":"owned compile-rejection input; do not install; no successful-repair claim",
       "package":package,"versionCode":7,"artifacts":artifacts,"certificateSha256":next(iter(certificates[0])),
       "mutation":json.loads(Path("rejection-unsigned.mutation.json").read_text()),
       "helperSha256":sha(helper),"sourceFiles":{str(p):sha(p) for p in sorted(Path("fixture-source").rglob("*")) if p.is_file()},
       "temporaryPrivateKey":"deleted by builder exit trap; not a product signing identity"}
Path("fixture-proof.json").write_text(json.dumps(proof,indent=2)+"\n")
print(Path("rejection.apk").resolve())
PY
