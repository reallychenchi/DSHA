"""结构化补丁：模型只选候选和值；先全量校验，再写全新的工作副本。"""
import argparse
import json
import os
from pathlib import Path
import re
import sys
import xml.parsers.expat
from xml.sax.saxutils import escape

from appforge_apk_analysis import (AnalysisError, Tree, digest, inventory, manifest, resources,
                                  smali_methods, plain_string, MAX_TOTAL_BYTES, SCHEMA as ANALYSIS_SCHEMA)
from appforge_apk_coexist import CoexistError, identity as coexist_identity, rewrite

SCHEMA = 2
MAX_CHANGES = 8
HEX = re.compile(r"[a-f0-9]{64}")
METHOD = re.compile(r"^\.method\s+([^\r\n]+)\r?\n([\s\S]*?)^\.end method[^\S\r\n]*(?:\r?\n|$)", re.MULTILINE)


class PatchError(ValueError):
    pass


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def candidate_identity(row):
    return {key: value for key, value in row.items() if key not in {"id", "references"}}


def after_value(candidate, value):
    kind = candidate["kind"]
    if kind == "boolean-method":
        valid = type(value) is bool
    elif kind == "resource-bool":
        valid = type(value) is str and value in {"true", "false"}
    elif kind == "resource-string":
        valid = plain_string(value)
    else:
        valid = False
    if not valid or type(value) is not type(candidate["value"]) or value == candidate["value"]:
        raise PatchError("APPFORGE_PATCH_VALUE_UNSUPPORTED")
    return value


def bind(report, selections):
    """返回本地生成的合同；不接受模型提供路径、前置条件或可执行片段。"""
    if report.get("schema") != ANALYSIS_SCHEMA or not HEX.fullmatch(report.get("inputSha256", "")):
        raise PatchError("APPFORGE_PATCH_REPORT_INVALID")
    if not isinstance(selections, list) or not 1 <= len(selections) <= MAX_CHANGES:
        raise PatchError("APPFORGE_PATCH_CHANGE_LIMIT")
    rows = report["candidates"]
    by_id = {row["id"]: row for row in rows}
    if len(by_id) != len(rows):
        raise PatchError("APPFORGE_PATCH_REPORT_INVALID")
    changes, seen = [], set()
    for selection in selections:
        if not isinstance(selection, dict) or set(selection) != {"candidateId", "after"}:
            raise PatchError("APPFORGE_PATCH_SELECTION_INVALID")
        identity = selection["candidateId"]
        if not isinstance(identity, str) or identity in seen or identity not in by_id:
            raise PatchError("APPFORGE_PATCH_SELECTION_INVALID")
        seen.add(identity)
        row = by_id[identity]
        if not row["supported"]:
            raise PatchError("APPFORGE_PATCH_CANDIDATE_UNSUPPORTED")
        changes.append({"candidateId": identity, "before": row["value"],
                        "after": after_value(row, selection["after"]),
                        "precondition": candidate_identity(row)})
    return {"schema": SCHEMA, "inputSha256": report["inputSha256"],
            "analysisSha256": digest(canonical(report)),
            "sourcePackage": report["manifest"]["packageName"],
            "identity": coexist_identity(report["manifest"]), "changes": changes}


def _resource_span(data, row):
    """用解析器定位唯一直属元素；只替换内容字节，保留同文件其他属性与注释。"""
    parser = xml.parsers.expat.ParserCreate()
    depth, active, spans = 0, None, []

    def start(tag, attrs):
        nonlocal depth, active
        depth += 1
        kind = attrs.get("type") if tag == "item" else tag
        if depth != 2 or kind != row["kind"].removeprefix("resource-") or attrs.get("name") != row["name"]:
            return
        begin = parser.CurrentByteIndex
        quote, end = None, begin
        while end < len(data):
            char = data[end]
            if quote is not None:
                if char == quote:
                    quote = None
            elif char in (34, 39):
                quote = char
            elif char == 62:
                break
            end += 1
        active = (begin, end + 1, tag, data[begin:end].rstrip().endswith(b"/"))

    def end(tag):
        nonlocal depth, active
        if depth == 2 and active:
            begin, content_at, original_tag, empty = active
            if tag != original_tag:
                raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
            spans.append((begin, content_at, parser.CurrentByteIndex, tag, empty))
            active = None
        depth -= 1

    parser.StartElementHandler, parser.EndElementHandler = start, end
    parser.Parse(data, True)
    if len(spans) != 1:
        raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
    return spans[0]


def replacement(data, row, after):
    if row["kind"].startswith("resource-"):
        begin, content_at, close_at, tag, empty = _resource_span(data, row)
        value = escape(after).encode("utf-8")
        if empty:
            opening = data[begin:content_at]
            opening = re.sub(rb"/\s*>$", b">", opening)
            return begin, close_at, opening + value + ("</" + tag + ">").encode()
        return content_at, close_at, value
    text = data.decode("utf-8")
    matches = [match for match in METHOD.finditer(text)
               if match.group(1).split()[-1] == row["method"]]
    if len(matches) != 1 or digest(matches[0].group(0).encode("utf-8")) != row["methodSha256"]:
        raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
    match = matches[0]
    constants = list(re.finditer(r"(?m)^\s*const(?:/4|/16)?\s+[vp][0-9]+,\s*(0x[01]|[01])\s*$", match.group(2)))
    if len(constants) != 1:
        raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
    constant = constants[0]
    start = match.start(2) + constant.start(1)
    stop = match.start(2) + constant.end(1)
    old = constant.group(1)
    value = ("0x" if old.startswith("0x") else "") + ("1" if after else "0")
    return len(text[:start].encode("utf-8")), len(text[:stop].encode("utf-8")), value.encode()


def prepare(tree, report, plan, approved_digest):
    if not isinstance(approved_digest, str) or not HEX.fullmatch(approved_digest) or digest(canonical(plan)) != approved_digest:
        raise PatchError("APPFORGE_PATCH_APPROVAL_MISMATCH")
    if not isinstance(plan, dict) or not isinstance(plan.get("changes"), list) \
            or any(not isinstance(row, dict) for row in plan["changes"]):
        raise PatchError("APPFORGE_PATCH_PLAN_INVALID")
    selections = [{"candidateId": row.get("candidateId"), "after": row.get("after")} for row in plan["changes"]]
    if canonical(bind(report, selections)) != canonical(plan):
        raise PatchError("APPFORGE_PATCH_PLAN_INVALID")
    paths = tree.paths()
    if inventory(Tree(tree.root)) != report.get("decodedFiles"):
        raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
    if manifest(tree) != report["manifest"]:
        raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
    actual = resources(tree, paths) + smali_methods(tree, paths)
    by_identity = {canonical(candidate_identity(row)): row for row in actual}
    changes, content = {}, {}
    selected_tree = Tree(tree.root)
    for change in plan["changes"]:
        row = by_identity.get(canonical(change["precondition"]))
        if row is None:
            raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
        path = row["file"]
        if path not in content:
            content[path] = selected_tree.read(path, MAX_TOTAL_BYTES)
        if digest(content[path]) != row["fileSha256"]:
            raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
        changes.setdefault(path, []).append(replacement(content[path], row, change["after"]))
    updated = {}
    for path, spans in changes.items():
        spans.sort(key=lambda item: item[0])
        if any(a[1] > b[0] for a, b in zip(spans, spans[1:])):
            raise PatchError("APPFORGE_PATCH_OVERLAPPING_CHANGES")
        data = content[path]
        for start, end, value in reversed(spans):
            data = data[:start] + value + data[end:]
        updated[path] = data
    original_manifest = selected_tree.read("AndroidManifest.xml", MAX_TOTAL_BYTES)
    if digest(original_manifest) != report["manifest"]["fileSha256"]:
        raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
    content["AndroidManifest.xml"] = original_manifest
    updated["AndroidManifest.xml"] = rewrite(original_manifest, report["manifest"])
    return paths, content, updated


def verify_apk(apk, expected):
    path = Path(apk).absolute()
    if digest(Tree(path.parent).read(path.name, MAX_TOTAL_BYTES)) != expected:
        raise PatchError("APPFORGE_PATCH_INPUT_CHANGED")


def apply(apk, decoded, output, report, plan, approved_digest):
    # 源解码树绝不修改；失败的新副本不返回完成回执，调用方不得拿它重建。
    verify_apk(apk, report["inputSha256"])
    tree = Tree(decoded)
    paths, original, updated = prepare(tree, report, plan, approved_digest)
    output = Path(output).absolute()
    if output.parent.resolve(strict=True) != output.parent or output.is_relative_to(tree.root):
        raise PatchError("APPFORGE_PATCH_OUTPUT_REJECTED")
    output.mkdir(mode=0o700, exist_ok=False)
    copy_tree = Tree(tree.root)
    files = []
    expected_files = {row["file"]: row for row in report["decodedFiles"]}
    for path in paths:
        data = copy_tree.read(path, MAX_TOTAL_BYTES)
        if len(data) != expected_files[path]["bytes"] or digest(data) != expected_files[path]["sha256"]:
            raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
        if path in original and data != original[path]:
            raise PatchError("APPFORGE_PATCH_PRECONDITION_FAILED")
        target = output / path
        target.parent.mkdir(parents=True, exist_ok=True)
        payload = updated.get(path, data)
        with target.open("xb") as stream:
            stream.write(payload)
        files.append({"file": path, "beforeSha256": digest(data), "afterSha256": digest(payload),
                      "changed": data != payload})
    after_tree = Tree(output)
    after_paths = after_tree.paths()
    if manifest(after_tree)["packageName"] != plan["identity"]["targetPackage"]:
        raise PatchError("APPFORGE_PATCH_POSTCONDITION_FAILED")
    rows = resources(after_tree, after_paths) + smali_methods(after_tree, after_paths)
    for change in plan["changes"]:
        expected = change["precondition"]
        # 值和摘要会随修改变化；其余候选身份须唯一且保持不变。
        keys = set(expected) - {"value", "fileSha256", "methodSha256"}
        matching = [row for row in rows if all(row.get(key) == expected[key] for key in keys)]
        if len(matching) != 1 or matching[0]["value"] != change["after"]:
            raise PatchError("APPFORGE_PATCH_POSTCONDITION_FAILED")
    # 原树在整个复制/修改过程中仍须满足审批时的前置条件。
    prepare(Tree(decoded), report, plan, approved_digest)
    after_files = inventory(Tree(output))
    if {row["file"]: row["sha256"] for row in after_files} != {row["file"]: row["afterSha256"] for row in files}:
        raise PatchError("APPFORGE_PATCH_POSTCONDITION_FAILED")
    verify_apk(apk, report["inputSha256"])
    return {"schema": SCHEMA, "planSha256": approved_digest,
            "inputSha256": report["inputSha256"], "status": "PATCH_VERIFIED", "files": files}


def load(path):
    source = Path(path).absolute()
    data = Tree(source.parent).read(source.name, 16 * 1024 * 1024)
    return json.loads(data)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("phase", choices=("identity", "bind", "apply"))
    parser.add_argument("--analysis", required=True)
    parser.add_argument("--selections")
    parser.add_argument("--plan")
    parser.add_argument("--approval")
    parser.add_argument("--decoded")
    parser.add_argument("--apk")
    parser.add_argument("--output")
    args = parser.parse_args()
    try:
        report = load(args.analysis)
        if args.phase == "identity":
            result = coexist_identity(report["manifest"])
        elif args.phase == "bind" and args.selections:
            result = bind(report, load(args.selections))
        elif args.phase == "apply" and all((args.plan, args.approval, args.apk, args.decoded, args.output)):
            result = apply(args.apk, args.decoded, args.output, report, load(args.plan), args.approval)
        else:
            raise PatchError("APPFORGE_PATCH_ARGUMENTS")
        print(canonical(result).decode())
    except (PatchError, AnalysisError, CoexistError) as failure:
        raise SystemExit(str(failure))
    except (OSError, ValueError, TypeError, KeyError, xml.parsers.expat.ExpatError) as failure:
        raise SystemExit("APPFORGE_PATCH_INPUT_INVALID") from failure


if __name__ == "__main__":
    if os.environ.get("APPFORGE_TOOL_RECEIPTS") == "1":
        print("APPFORGE_PYTHON_RUNTIME " + ".".join(map(str, sys.version_info[:3])), file=sys.stderr, flush=True)
    main()
