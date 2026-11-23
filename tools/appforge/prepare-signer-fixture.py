#!/usr/bin/env python3
"""生成首次签名/恢复真机验收的自有输入；不调用 ADB，不访问 AppForge 密钥。"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

REPOSITORY = Path(__file__).resolve().parents[2]
SKILL = "appforge-signer-portability"
RECIPE_FILE = "recipes/" + SKILL + ".json"


def digest(path):
    result = hashlib.sha256()
    with Path(path).open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            result.update(block)
    return result.hexdigest()


def prepare(package):
    if not re.fullmatch(r"org\.appforge\.signerprobe\.[a-z][a-z0-9_]{0,63}", package):
        raise ValueError("APPFORGE_FIXTURE_ARGUMENTS")
    base = REPOSITORY / "build/appforge"
    base.mkdir(parents=True, exist_ok=True)
    output = Path(tempfile.mkdtemp(prefix="signer-fixture.", dir=base))
    result = subprocess.run(["bash", str(REPOSITORY / "tools/appforge/build-reader-fixture.sh"), package],
                            cwd=REPOSITORY, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=180)
    (output / "build-stdout.txt").write_text(result.stdout)
    (output / "build-stderr.txt").write_text(result.stderr)
    if result.returncode != 0:
        raise RuntimeError("APPFORGE_FIXTURE_BUILD_FAILED: " + str(output))
    lines = result.stdout.splitlines()
    original = Path(lines[-1]).resolve()
    if original.name != "original.apk" or original.parent.parent != base or not original.is_file():
        raise RuntimeError("APPFORGE_FIXTURE_OUTPUT")
    apk = output / "original.apk"
    shutil.copyfile(original, apk)
    signature = (original.parent / "signature.txt").read_text()
    badging = (original.parent / "identity.txt").read_text()
    certs = re.findall(r"certificate SHA-256 digest: ([a-f0-9]{64})", signature)
    if len(certs) != 1 or "Number of signers: 1" not in signature or not signature.startswith("Verifies\n"):
        raise RuntimeError("APPFORGE_FIXTURE_SIGNATURE")
    if not re.search(r"package: name='" + re.escape(package) + r"' versionCode='7'", badging):
        raise RuntimeError("APPFORGE_FIXTURE_IDENTITY")
    (output / "signature.txt").write_text(signature)
    (output / "identity.txt").write_text(badging)
    apk_sha = digest(apk)
    recipe = {"schemaVersion": 2, "executor": "appforge-structured-v2", "id": SKILL,
              "title": "自有签名恢复夹具：离线修改广告常量",
              "target": {"packageName": package, "versionCodes": [7], "originalSignerSha256": certs[0],
                         "apkSha256": apk_sha, "apkStructure": "single-apk"},
              "operations": [{"type": "boolean-method", "selector": {
                  "classDescriptor": "L" + package.replace(".", "/") + "/ReaderActivity;",
                  "method": "showSponsoredCard()Z"}, "from": True, "to": False}],
              "requiredTools": ["jadx", "apktool", "aapt2", "apksig"],
              "validation": {"buildSigned": False, "effectVerified": False,
                             "manualObservation": "NOT_TESTED", "testedDevices": 0}}
    document = ("---\nname: " + SKILL + "\ndescription: 自有临时用户或独立 QA 夹具的离线签名恢复验收。\nversion: 1.0.1\n---\n\n"
                "# 自有签名恢复夹具\n\n合同为 `appforge-structured-v2`。只接受随包 Recipe 精确绑定的 APK。"
                "仅在本轮专用的临时 Android 用户，或首次签名前已确认签名为空的独立 AppForge QA 实例中执行。"
                "保留原版和主用户数据，不覆盖既有签名，不调用远端模型。\n\n"
                "重新扫描并读取本文件，展示新计划并等待批准后，才修改 showSponsoredCard()Z 的常量。"
                "本机签名、安装和运行效果需分别核对。此输入准备不等于真机签名恢复通过。\n")
    files = {"SKILL.md": document.encode(), RECIPE_FILE: (json.dumps(recipe, ensure_ascii=False, indent=2) + "\n").encode()}
    archive = output / "AppForge-Signer-Portability.zip"
    with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_DEFLATED) as writer:
        for name, data in files.items():
            entry = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            entry.compress_type = zipfile.ZIP_DEFLATED
            entry.external_attr = 0o100644 << 16
            writer.writestr(entry, data)
    for name, data in files.items():
        path = output / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    source = REPOSITORY / "tools/appforge/reader-fixture"
    proof = {"scope": "owned input preparation only; no device, portable signing identity or runtime verification",
             "packageName": package, "targetPackage": package + ".appforge", "versionCode": 7,
             "sourceApkSha256": apk_sha, "originalSourceSignerSha256": certs[0],
             "skillZipSha256": digest(archive), "files": {name: hashlib.sha256(data).hexdigest() for name, data in files.items()},
             "sourceInputs": {str(path.relative_to(REPOSITORY)): digest(path) for path in sorted(source.rglob("*")) if path.is_file()},
             "builderSha256": digest(REPOSITORY / "tools/appforge/build-reader-fixture.sh"),
             "preparerSha256": digest(__file__), "originalBuildDirectory": str(original.parent)}
    (output / "fixture-proof.json").write_text(json.dumps(proof, ensure_ascii=False, indent=2) + "\n")
    return output


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", required=True, help="org.appforge.signerprobe.<new-owned-name>")
    args = parser.parse_args()
    print(prepare(args.package))
