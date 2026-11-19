#!/usr/bin/env python3
"""从锁定的上游资产生成仅供 AppForge 构建使用的离线工具包。"""
import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path, PurePosixPath
import re
import tarfile
import tempfile
import urllib.request
import zipfile

LOCK = Path(__file__).with_name("toolchain.lock.json")
ARCHIVE = "appforge-toolchain.bin"
INDEX = "appforge-toolchain.index"
IDENTITIES = "appforge-tool-identities.json"
MAX_DOWNLOAD = 100 * 1024 * 1024


def verify(file, spec):
    digest = hashlib.sha256()
    with file.open("rb") as stream:
        while block := stream.read(1024 * 1024):
            digest.update(block)
    if digest.hexdigest() != spec["sha256"]:
        raise ValueError(f"APPFORGE_TOOLCHAIN_INPUT_MISMATCH: {file.name}")


def source(inputs, spec, fetch):
    file = inputs / spec["file"]
    if not file.is_file():
        if not fetch:
            raise ValueError(f"APPFORGE_TOOLCHAIN_INPUT_MISSING: {file.name}; run prepare-toolchain.py --fetch")
        with tempfile.TemporaryDirectory(dir=inputs) as temporary:
            staged = Path(temporary) / file.name
            with urllib.request.urlopen(spec["url"], timeout=45) as response, staged.open("wb") as out:
                remaining = MAX_DOWNLOAD
                while block := response.read(1024 * 1024):
                    remaining -= len(block)
                    if remaining < 0:
                        raise ValueError(f"APPFORGE_TOOLCHAIN_DOWNLOAD_LIMIT: {file.name}")
                    out.write(block)
            verify(staged, spec)
            staged.replace(file)
    verify(file, spec)
    return file


def jre_files(archive):
    for member in archive.getmembers():
        name = PurePosixPath(member.name)
        if name.is_absolute() or ".." in name.parts or name.parts[0] != "jdk-17.0.21+9-jre":
            raise ValueError("APPFORGE_TOOLCHAIN_JRE_MEMBER")
        if member.isdir():
            continue
        if member.issym() and len(name.parts) > 2 and name.parts[1] == "legal":
            # 上游法律文本别名展开为等字节的普通文件。
            target = PurePosixPath(member.linkname)
            if len(target.parts) != 3 or target.parts[:2] != ("..", "java.base"):
                raise ValueError("APPFORGE_TOOLCHAIN_JRE_LINK")
            original = archive.getmember(f"{name.parts[0]}/legal/java.base/{target.name}")
            if not original.isfile():
                raise ValueError("APPFORGE_TOOLCHAIN_JRE_LINK")
            yield str(PurePosixPath("jre", *name.parts[1:])), False, archive.extractfile(original).read()
        elif member.isfile():
            yield str(PurePosixPath("jre", *name.parts[1:])), bool(member.mode & 0o100), archive.extractfile(member).read()
        else:
            raise ValueError("APPFORGE_TOOLCHAIN_JRE_TYPE")


def prepare(inputs, output, fetch):
    lock = json.loads(LOCK.read_text())
    if lock.pop("schema") != 1:
        raise ValueError("APPFORGE_TOOLCHAIN_LOCK")
    if fetch:
        inputs.mkdir(parents=True, exist_ok=True)
    pinned = {name: source(inputs, spec, fetch) for name, spec in lock.items()}
    output.mkdir(parents=True, exist_ok=True)
    if any(entry.name not in {ARCHIVE, INDEX, IDENTITIES} for entry in output.iterdir()):
        raise ValueError("APPFORGE_TOOLCHAIN_UNEXPECTED_OUTPUT")
    rows = {}
    with tempfile.TemporaryDirectory(dir=output.parent) as temporary:
        staged = Path(temporary)
        with (staged / ARCHIVE).open("wb") as file, gzip.GzipFile(
            filename="", mode="wb", fileobj=file, mtime=0
        ) as zipped, tarfile.open(fileobj=zipped, mode="w|", format=tarfile.USTAR_FORMAT) as bundle:
            def add(name, executable, contents):
                if name in rows or not re.fullmatch(r"[a-zA-Z0-9_./+-]+", name):
                    raise ValueError("APPFORGE_TOOLCHAIN_BUNDLE_MEMBER")
                item = tarfile.TarInfo(name)
                item.size = len(contents)
                item.mode = 0o700 if executable else 0o600
                bundle.addfile(item, io.BytesIO(contents))
                rows[name] = f"{len(contents)} {hashlib.sha256(contents).hexdigest()} {int(executable)} {name}\n"

            with tarfile.open(pinned["jre"], "r:gz") as archive:
                for entry in jre_files(archive):
                    add(*entry)
            with zipfile.ZipFile(pinned["jadx"]) as archive:
                add("lib/jadx.jar", False, archive.read("lib/jadx-1.5.6-all.jar"))
                add("licenses/jadx-LICENSE", False, archive.read("LICENSE"))
            add("lib/apktool.jar", False, pinned["apktool"].read_bytes())
            add("bin/aapt2", True, pinned["aapt2"].read_bytes())
            add("licenses/apktool-LICENSE", False, pinned["apktoolLicense"].read_bytes())
            add("licenses/aapt2-LICENSE", False, pinned["aapt2License"].read_bytes())
            add("licenses/upstream.json", False, LOCK.read_bytes())

        with (staged / INDEX).open("w", encoding="ascii", newline="\n") as index:
            index.writelines(rows[name] for name in sorted(rows))
        # 独立资产，不加入原归档/索引：旧任务持有的工具身份不因增加诊断而改变。
        versions = {
            "java": ("jre", "jre/bin/java", r"OpenJDK17U-jre_aarch64_linux_hotspot_(.+)\.tar\.gz"),
            "apktool": ("apktool", "lib/apktool.jar", r"apktool_(.+)\.jar"),
            "jadx": ("jadx", "lib/jadx.jar", r"jadx-(.+)\.zip"),
            "aapt2": ("aapt2", "bin/aapt2", None),
        }
        identities = {}
        for name, (upstream, member, pattern) in versions.items():
            spec = lock[upstream]
            match = re.fullmatch(pattern, spec["file"]) if pattern else re.search(r"/download/v([^/]+)/", spec["url"])
            if not match or not re.fullmatch(r"[0-9A-Za-z_.+-]{1,64}", match[1]):
                raise ValueError("APPFORGE_TOOLCHAIN_VERSION")
            identities[name] = {"file": member, "sha256": rows[member].split()[1], "version": match[1],
                                "upstreamSha256": spec["sha256"], "versionSource": "verified-release-asset"}
        (staged / IDENTITIES).write_text(json.dumps({"schema": 1,
            "toolchainSha256": hashlib.sha256((staged / INDEX).read_bytes()).hexdigest(), "tools": identities},
            sort_keys=True, separators=(",", ":")) + "\n")
        (staged / ARCHIVE).replace(output / ARCHIVE)
        (staged / INDEX).replace(output / INDEX)
        (staged / IDENTITIES).replace(output / IDENTITIES)
    print(f"AppForge toolchain: {len(rows)} files, {(output / ARCHIVE).stat().st_size} compressed bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs", type=Path, default=Path("build/appforge/toolchain-inputs"))
    parser.add_argument("--output", type=Path, default=Path("app/build/generated/appforgeToolchain"))
    parser.add_argument("--fetch", action="store_true", help="仅下载缺失的固定版本上游资产")
    options = parser.parse_args()
    try:
        prepare(options.inputs, options.output, options.fetch)
    except (OSError, ValueError, KeyError, tarfile.TarError, zipfile.BadZipFile) as failure:
        parser.exit(1, f"{failure}\n")
