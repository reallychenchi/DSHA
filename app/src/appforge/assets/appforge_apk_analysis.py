"""受管 APK 的有界、只读确定性扫描；不解释或执行 APK/Skill 中的脚本。"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import sys
import zipfile
import xml.etree.ElementTree as ET

from appforge_dex_analysis import DexError, inspect_dex

ANDROID = "{http://schemas.android.com/apk/res/android}"
SCHEMA = 1
MAX_APK_BYTES = 64 * 1024 * 1024
MAX_DEX_BYTES = 32 * 1024 * 1024
MAX_XML_BYTES = 2 * 1024 * 1024
MAX_SOURCE_BYTES = 512 * 1024
MAX_TOTAL_BYTES = 64 * 1024 * 1024
MAX_FILES = 12_000
MAX_CANDIDATES = 20_000
MAX_MODEL_CANDIDATES = 64
MAX_MODEL_BYTES = 64 * 1024
MAX_REFERENCE_BYTES = 1024 * 1024
MAX_REPORT_BYTES = 16 * 1024 * 1024
RESOURCE_NAME = re.compile(r"[a-zA-Z_][a-zA-Z0-9_]*")
PACKAGE_NAME = re.compile(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+")
CLASS_SEGMENT = re.compile(r"[A-Za-z_$][A-Za-z0-9_$]*")
SENSITIVE = re.compile(
    r"sk-[A-Za-z0-9_-]{8,}|(?:api[_-]?key|token|password|secret|authorization)\s*[=:]\s*[^\s,;]{4,}"
    r"|(?:https?|file)://|/(?:data|sdcard|storage|root|Users|home)/|[A-Za-z]:[\\/]"
    r"|[A-Fa-f0-9]{32,}|[A-Za-z0-9_+/=-]{48,}"
    r"|[A-Za-z0-9.+_-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}", re.IGNORECASE)
SENSITIVE_ROLE = re.compile(r"api.?key|password|passphrase|secret|token|credential|private.?key|client.?id", re.IGNORECASE)


def plain_string(value):
    # Android 字符串还解释引用、转义、引号及格式占位符；首版只改无歧义的文字。
    return (isinstance(value, str) and len(value.encode("utf-8")) <= 2048
            and value == value.strip() and not any(char in value for char in "\\\"'%\n\r\t")
            and not value.startswith(("@", "?"))
            and all(ord(char) >= 32 for char in value))


class AnalysisError(ValueError):
    pass


def digest(data):
    return hashlib.sha256(data).hexdigest()


class Tree:
    """描述符和规范路径双重检查；不是针对同 UID 任意代码的内核沙箱。"""
    def __init__(self, root, maximum_total=MAX_TOTAL_BYTES):
        self.root = Path(root).absolute()
        if self.root.resolve(strict=True) != self.root:
            raise AnalysisError("APPFORGE_ANALYSIS_PATH_REJECTED")
        self.identity = self.root.lstat()
        if not stat.S_ISDIR(self.identity.st_mode):
            raise AnalysisError("APPFORGE_ANALYSIS_PATH_REJECTED")
        self.total = 0
        self.maximum_total = maximum_total

    def verify(self):
        current = self.root.lstat()
        if not stat.S_ISDIR(current.st_mode) or (current.st_dev, current.st_ino) != \
                (self.identity.st_dev, self.identity.st_ino) or self.root.resolve(strict=True) != self.root:
            raise AnalysisError("APPFORGE_ANALYSIS_PATH_REJECTED")

    def paths(self):
        self.verify()
        result = []
        count = 0
        for directory, folders, files in os.walk(self.root, followlinks=False):
            for name in folders + files:
                count += 1
                if count > MAX_FILES:
                    raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
                path = Path(directory, name)
                relative = path.relative_to(self.root).as_posix()
                if "\\" in relative or any(ord(char) < 32 or 0xd800 <= ord(char) <= 0xdfff for char in relative):
                    raise AnalysisError("APPFORGE_ANALYSIS_PATH_REJECTED")
                info = path.lstat()
                if not stat.S_ISDIR(info.st_mode) and not stat.S_ISREG(info.st_mode):
                    raise AnalysisError("APPFORGE_ANALYSIS_PATH_REJECTED")
                if stat.S_ISREG(info.st_mode):
                    result.append(relative)
                    if len(result) > MAX_FILES:
                        raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
        self.verify()
        return sorted(result)

    def read(self, relative, maximum):
        self.verify()
        path = self.root / relative
        if Path(relative).is_absolute() or ".." in Path(relative).parts or path.resolve(strict=True) != path:
            raise AnalysisError("APPFORGE_ANALYSIS_PATH_REJECTED")
        before = path.lstat()
        if not stat.S_ISREG(before.st_mode) or before.st_size > maximum:
            raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        try:
            current = os.fstat(fd)
            if not stat.S_ISREG(current.st_mode) or (before.st_dev, before.st_ino, before.st_size) != \
                    (current.st_dev, current.st_ino, current.st_size):
                raise AnalysisError("APPFORGE_ANALYSIS_INPUT_CHANGED")
            with os.fdopen(fd, "rb", closefd=False) as stream:
                data = stream.read(maximum + 1)
            after = path.lstat()
            if len(data) != current.st_size or (after.st_dev, after.st_ino, after.st_size, after.st_mtime_ns) != \
                    (before.st_dev, before.st_ino, before.st_size, before.st_mtime_ns) \
                    or path.resolve(strict=True) != path:
                raise AnalysisError("APPFORGE_ANALYSIS_INPUT_CHANGED")
        finally:
            os.close(fd)
        self.total += len(data)
        if self.total > self.maximum_total:
            raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
        self.verify()
        return data


def inventory(tree):
    rows = []
    for path in tree.paths():
        data = tree.read(path, MAX_TOTAL_BYTES)
        rows.append({"file": path, "bytes": len(data), "sha256": digest(data)})
    tree.verify()
    return rows


def xml(data):
    try:
        text = data.decode("utf-8-sig")
        if re.search(r"<!\s*(?:DOCTYPE|ENTITY)\b", text, re.IGNORECASE):
            raise AnalysisError("APPFORGE_ANALYSIS_XML_UNSUPPORTED")
        return ET.fromstring(text)
    except (UnicodeError, ET.ParseError) as failure:
        raise AnalysisError("APPFORGE_ANALYSIS_XML_INVALID") from failure


def manifest(tree):
    data = tree.read("AndroidManifest.xml", MAX_XML_BYTES)
    root = xml(data)
    package = root.get("package", "")
    if root.tag != "manifest" or len(package) > 255 or not PACKAGE_NAME.fullmatch(package):
        raise AnalysisError("APPFORGE_ANALYSIS_MANIFEST_INVALID")
    apps = root.findall("application")
    if len(apps) != 1:
        raise AnalysisError("APPFORGE_ANALYSIS_MANIFEST_INVALID")
    application = apps[0]
    components = []
    for node in application:
        if node.tag in {"activity", "activity-alias", "service", "receiver", "provider"}:
            row = {"type": node.tag, "name": node.get(ANDROID + "name", ""),
                   "exported": node.get(ANDROID + "exported"),
                   "authorities": node.get(ANDROID + "authorities"),
                   "targetActivity": node.get(ANDROID + "targetActivity")}
            components.append(row)
    return {"packageName": package, "decodedVersionCode": root.get(ANDROID + "versionCode"),
            "label": application.get(ANDROID + "label"), "fileSha256": digest(data),
            "components": components,
            "permissions": sorted(node.get(ANDROID + "name", "") for node in root
                                  if node.tag in {"uses-permission", "uses-permission-sdk-23"}),
            "sharedUserId": root.get(ANDROID + "sharedUserId"),
            "hasPackagePermissions": any(node.tag in {"permission", "permission-group", "permission-tree"}
                or any(key == ANDROID + "permission" and (value == package or value.startswith(package + "."))
                       for key, value in node.attrib.items())
                or node.tag.startswith("uses-permission") and node.get(ANDROID + "name", "").startswith(package + ".")
                for node in root.iter()),
            "hasInstrumentation": bool(root.findall("instrumentation")),
            "split": root.get("split"), "hasCode": application.get(ANDROID + "hasCode", "true")}


def resources(tree, paths):
    rows = []
    for path in paths:
        if not re.fullmatch(r"res/values(?:-[A-Za-z0-9_+.-]+)?/[^/]+\.xml", path):
            continue
        data = tree.read(path, MAX_XML_BYTES)
        root = xml(data)
        if root.tag != "resources":
            raise AnalysisError("APPFORGE_ANALYSIS_XML_INVALID")
        for node in root:
            kind = node.get("type") if node.tag == "item" else node.tag
            name = node.get("name", "")
            if kind not in {"bool", "string"} or not RESOURCE_NAME.fullmatch(name):
                continue
            plain = not list(node)
            value = node.text or ""
            supported = plain and (value in {"true", "false"} if kind == "bool" else plain_string(value))
            rows.append({"kind": "resource-" + kind, "name": name, "file": path,
                         "qualifier": path.split("/")[1], "value": value if plain else None,
                         "fileSha256": digest(data), "supported": supported,
                         "reason": "" if supported else "NON_LITERAL_OR_COMPLEX_RESOURCE"})
            if len(rows) > MAX_CANDIDATES:
                raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
    counts = {}
    for row in rows:
        key = (row["kind"], row["name"], row["qualifier"])
        counts[key] = counts.get(key, 0) + 1
    for row in rows:
        if counts[(row["kind"], row["name"], row["qualifier"])] != 1:
            row.update(supported=False, reason="RESOURCE_MATCH_NOT_UNIQUE")
    return rows


def smali_methods(tree, paths):
    rows = []
    for path in paths:
        if not re.fullmatch(r"smali(?:_classes(?:[2-9]|[1-9][0-9]+))?/[^\\]+\.smali", path):
            continue
        data = tree.read(path, MAX_SOURCE_BYTES)
        try:
            text = data.decode("utf-8")
        except UnicodeError as failure:
            raise AnalysisError("APPFORGE_ANALYSIS_CODE_INVALID") from failure
        classes = re.findall(r"^\.class\s+(?:[^\r\n]*\s+)?(L[^\s;]+;)[^\S\r\n]*$", text, re.MULTILINE)
        if len(classes) != 1:
            raise AnalysisError("APPFORGE_ANALYSIS_CODE_INVALID")
        for match in re.finditer(r"^\.method\s+([^\r\n]+)\r?\n([\s\S]*?)^\.end method[^\S\r\n]*(?:\r?\n|$)", text, re.MULTILINE):
            signature, body = match.group(1), match.group(2)
            parts = signature.split()
            if not parts or not re.fullmatch(r"[^\s<>()]+\(\)Z", parts[-1]):
                continue
            instructions = [line.strip() for line in body.splitlines()
                            if line.strip() and not line.lstrip().startswith(('#', '.line ', '.prologue', '.locals ', '.registers '))]
            constant = len(instructions) == 2 and re.fullmatch(r"const(?:/4|/16)?\s+([vp][0-9]+),\s*(0x[01]|[01])", instructions[0])
            supported = bool(constant and instructions[1] == "return " + constant.group(1)
                             and not set(parts[:-1]).intersection({"native", "abstract"}))
            value = int(constant.group(2), 0) == 1 if supported else None
            rows.append({"kind": "boolean-method", "classDescriptor": classes[0], "method": parts[-1],
                         "file": path, "fileSha256": digest(data),
                         "methodSha256": digest(match.group(0).encode("utf-8")),
                         "value": value, "supported": supported,
                         "reason": "" if supported else "METHOD_IS_NOT_A_PURE_BOOLEAN_CONSTANT"})
            if len(rows) > MAX_CANDIDATES:
                raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
    counts = {}
    for row in rows:
        key = (row["classDescriptor"], row["method"])
        counts[key] = counts.get(key, 0) + 1
    for row in rows:
        if counts[(row["classDescriptor"], row["method"])] != 1:
            row.update(supported=False, reason="METHOD_MATCH_NOT_UNIQUE")
    return rows


def references(jadx, candidates):
    used = 0
    names = {}
    for row in candidates:
        needle = ("R." + row["kind"].split("-", 1)[1] + "." + row["name"]
                  if row["kind"].startswith("resource-") else row["method"].split("(")[0] + "(")
        names.setdefault(needle, []).append(row)
        row["references"] = []
    for path in jadx.paths():
        if not path.endswith(".java"):
            continue
        data = jadx.read(path, MAX_SOURCE_BYTES)
        try:
            text = data.decode("utf-8")
        except UnicodeError as failure:
            raise AnalysisError("APPFORGE_ANALYSIS_CODE_INVALID") from failure
        lines = text.splitlines()
        file_sha = digest(data)
        for number, line in enumerate(lines):
            tokens = set()
            for match in re.finditer(r"\bR\.(bool|string)\.([A-Za-z_][A-Za-z0-9_]*)|\b([A-Za-z_$][A-Za-z0-9_$]*)\s*\(", line):
                tokens.add("R." + match[1] + "." + match[2] if match[1] else match[3] + "(")
            for needle in tokens:
                matched = names.get(needle, [])
                snippet = "\n".join(lines[max(0, number - 2):number + 4])[:512]
                size = len(snippet.encode("utf-8"))
                for row in matched:
                    if used + size > MAX_REFERENCE_BYTES:
                        return {"codeReferenceBytes": used, "codeReferenceBudgetReached": True}
                    row["references"].append({"file": path, "fileSha256": file_sha,
                                              "line": number + 1, "excerpt": snippet,
                                              "kind": "readable-name-token-hint"})
                    used += size
                # 同名方法很多时，已达每项上限的候选不再反复遍历。
                if matched:
                    names[needle] = [row for row in matched if len(row["references"]) < 4]
    return {"codeReferenceBytes": used, "codeReferenceBudgetReached": False}


def sensitive_identifier(candidate):
    fields = [str(candidate.get(key, "")) for key in ("name", "qualifier", "method", "classDescriptor")]
    identifier = " ".join(fields)
    if SENSITIVE_ROLE.search(identifier):
        return True
    descriptor = fields[-1]
    if descriptor.startswith("L") and descriptor.endswith(";"):
        segments = descriptor[1:-1].split("/")
        if segments and all(CLASS_SEGMENT.fullmatch(part) for part in segments):
            # 正常类路径由多个标识符组成；不能把整条路径拼成疑似 Base64 凭据。
            # 各段中的密钥/长令牌仍检查；未知格式、字面量与代码证据保持原规则。
            return any(SENSITIVE.search(value) for value in fields[:-1] + segments)
    return bool(SENSITIVE.search(identifier))


def remote_summary(report):
    """模型仅接收单独构造的白名单字段；本地扫描 JSON 不直接上传。"""
    rows, omitted = [], 0
    for candidate in sorted(report["candidates"], key=lambda row: (not bool(row["references"]), row["id"])):
        if not candidate["supported"]:
            continue
        row = {key: candidate[key] for key in ("id", "kind", "value")}
        if candidate["kind"].startswith("resource-"):
            row.update(name=candidate["name"], qualifier=candidate["qualifier"])
        else:
            row.update(classDescriptor=candidate["classDescriptor"], method=candidate["method"])
        # 源文件路径、行号和私有根不发往模型；只保留通过敏感检查的有限代码摘要。
        row["evidence"] = [reference["excerpt"] for reference in candidate["references"]
                           if not SENSITIVE.search(reference["excerpt"])]
        literal = candidate["value"]
        # 已知字段中的候选摘要是公开的完整性标识，不能误当成凭据再全部过滤。
        if sensitive_identifier(candidate) or isinstance(literal, str) and SENSITIVE.search(literal):
            omitted += 1
            continue
        rows.append(row)
    bounded_rows, used = [], 0
    for row in rows:
        size = len(json.dumps(row, ensure_ascii=False).encode("utf-8"))
        # 固定摘要字段预留 2 KiB；预算不足不截断 JSON 或候选值。
        if len(bounded_rows) < MAX_MODEL_CANDIDATES and used + size <= MAX_MODEL_BYTES - 2048:
            bounded_rows.append(row)
            used += size
    sdk = sorted({hint["id"] for dex in report["dex"] for hint in dex.get("sdkHints", [])})
    return {"schema": SCHEMA, "packageName": report["manifest"]["packageName"],
            "sdkHints": sdk, "sdkHintsAreProof": False, "candidates": bounded_rows,
            "omittedSensitiveCandidates": omitted,
            "omittedBudgetCandidates": len(rows) - len(bounded_rows),
            "codeReferencesAreHints": True}


def inspect(apk, decoded, readable, expected_sha):
    apk = Path(apk).absolute()
    source = Tree(apk.parent, maximum_total=2 * MAX_APK_BYTES)
    data = source.read(apk.name, MAX_APK_BYTES)
    if not re.fullmatch(r"[a-f0-9]{64}", expected_sha) or digest(data) != expected_sha:
        raise AnalysisError("APPFORGE_ANALYSIS_INPUT_CHANGED")
    decoded, readable = Tree(decoded), Tree(readable)
    decoded_files = inventory(Tree(decoded.root))
    paths = decoded.paths()
    info = manifest(decoded)
    candidates = resources(decoded, paths) + smali_methods(decoded, paths)
    if len(candidates) > MAX_CANDIDATES:
        raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
    reference_limits = references(readable, candidates)
    for row in candidates:
        identity = {key: value for key, value in row.items() if key != "references"}
        row["id"] = digest(json.dumps(identity, sort_keys=True, ensure_ascii=False).encode("utf-8"))
    if len({row["id"] for row in candidates}) != len(candidates):
        raise AnalysisError("APPFORGE_ANALYSIS_MATCH_NOT_UNIQUE")
    dex_files = []
    dex_bytes = 0
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        if len(entries) > MAX_FILES or len({entry.filename for entry in entries}) != len(entries):
            raise AnalysisError("APPFORGE_ANALYSIS_ARCHIVE_INVALID")
        for entry in entries:
            if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex", entry.filename):
                dex_bytes += entry.file_size
                if entry.file_size > MAX_DEX_BYTES or dex_bytes > MAX_TOTAL_BYTES:
                    raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
                with archive.open(entry) as stream:
                    payload = stream.read(MAX_DEX_BYTES + 1)
                if len(payload) != entry.file_size:
                    raise AnalysisError("APPFORGE_ANALYSIS_ARCHIVE_INVALID")
                dex_files.append({"file": entry.filename, **inspect_dex(payload)})
    # 扫描期间 APK 被替换、解码目录被换代时不发布旧结果。
    if digest(source.read(apk.name, MAX_APK_BYTES)) != expected_sha:
        raise AnalysisError("APPFORGE_ANALYSIS_INPUT_CHANGED")
    decoded.verify()
    readable.verify()
    if inventory(Tree(decoded.root)) != decoded_files:
        raise AnalysisError("APPFORGE_ANALYSIS_INPUT_CHANGED")
    report = {"schema": SCHEMA, "inputSha256": expected_sha, "manifest": info,
              "dex": dex_files, "candidates": candidates, "decodedFiles": decoded_files,
              "limits": {"maxApkBytes": MAX_APK_BYTES, "maxDexBytes": MAX_DEX_BYTES,
                         "maxCandidates": MAX_CANDIDATES, "maxModelBytes": MAX_MODEL_BYTES,
                         **reference_limits}}
    report["modelSummary"] = remote_summary(report)
    if len(json.dumps(report, ensure_ascii=False).encode("utf-8")) > MAX_REPORT_BYTES:
        raise AnalysisError("APPFORGE_ANALYSIS_LIMIT")
    return report


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--decoded", required=True)
    parser.add_argument("--jadx", required=True)
    parser.add_argument("--sha256", required=True)
    args = parser.parse_args()
    try:
        report = inspect(args.apk, args.decoded, args.jadx, args.sha256)
        print(json.dumps(report, ensure_ascii=False, sort_keys=True, separators=(",", ":")))
    except (AnalysisError, DexError) as failure:
        raise SystemExit(str(failure))
    except zipfile.BadZipFile as failure:
        raise SystemExit("APPFORGE_ANALYSIS_ARCHIVE_INVALID") from failure
    except OSError as failure:
        raise SystemExit("APPFORGE_ANALYSIS_IO") from failure


if __name__ == "__main__":
    if os.environ.get("APPFORGE_TOOL_RECEIPTS") == "1":
        print("APPFORGE_PYTHON_RUNTIME " + ".".join(map(str, sys.version_info[:3])), file=sys.stderr, flush=True)
    main()
