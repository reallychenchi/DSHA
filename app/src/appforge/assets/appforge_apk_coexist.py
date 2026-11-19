"""共存身份由可信规则计算；不允许模型选择覆盖目标或替换任意清单内容。"""
import re
import xml.parsers.expat
from xml.sax.saxutils import escape

SUFFIX = ".appforge"
ANDROID_URI = "http://schemas.android.com/apk/res/android"
MAX_PACKAGE = 255
PACKAGE = re.compile(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+")
CLASS_ATTRIBUTES = {"name", "backupAgent", "appComponentFactory", "manageSpaceActivity", "zygotePreloadName"}
COMPONENTS = {"activity", "activity-alias", "receiver", "service"}


class CoexistError(ValueError):
    pass


def target_package(source):
    if not isinstance(source, str) or not PACKAGE.fullmatch(source) or len(source) + len(SUFFIX) > MAX_PACKAGE:
        raise CoexistError("APPFORGE_COEXIST_PACKAGE_UNSUPPORTED")
    return source + SUFFIX


def identity(info):
    source = info["packageName"]
    if info.get("sharedUserId") is not None or info.get("split") is not None \
            or info.get("hasPackagePermissions") or info.get("hasInstrumentation") \
            or any(row["type"] == "provider" for row in info["components"]):
        # Authority/权限名还可能出现在 DEX、资源及资产中；没有引用证明就不改。
        raise CoexistError("APPFORGE_COEXIST_STRUCTURE_UNSUPPORTED")
    return {"sourcePackage": source, "targetPackage": target_package(source),
            "manifestSha256": info["fileSha256"]}


def qualify(source, value):
    if not value or len(value) > 512 or any(char.isspace() or ord(char) < 32 for char in value) \
            or any(char in value for char in "/\\;[]@?"):
        raise CoexistError("APPFORGE_COEXIST_COMPONENT_UNSUPPORTED")
    return source + value if value.startswith(".") else source + "." + value if "." not in value else value


def tag_end(data, start):
    quote = None
    for at in range(start, len(data)):
        char = data[at]
        if quote is not None:
            if char == quote:
                quote = None
        elif char in (34, 39):
            quote = char
        elif char == 62:
            return at + 1
    raise CoexistError("APPFORGE_COEXIST_MANIFEST_INVALID")


def rewrite(data, info):
    bound = identity(info)
    source, target = bound["sourcePackage"], bound["targetPackage"]
    parser = xml.parsers.expat.ParserCreate()
    replacements, depth, namespaces = [], 0, False

    def start(tag, attrs):
        nonlocal depth, namespaces
        depth += 1
        if depth == 1:
            if tag != "manifest" or attrs.get("package") != source \
                    or attrs.get("xmlns:android") != ANDROID_URI:
                raise CoexistError("APPFORGE_COEXIST_MANIFEST_INVALID")
            namespaces = True
        for name, value in attrs.items():
            if name == "xmlns:android" and value != ANDROID_URI \
                    or name.startswith("xmlns:") and value == ANDROID_URI and name != "xmlns:android":
                raise CoexistError("APPFORGE_COEXIST_NAMESPACE_UNSUPPORTED")
        updates = {}
        if depth == 1:
            updates["package"] = target
        if depth == 2 and tag == "application":
            for name in CLASS_ATTRIBUTES:
                if "android:" + name in attrs:
                    updates["android:" + name] = qualify(source, attrs["android:" + name])
        if depth == 3 and tag in COMPONENTS:
            if "android:name" not in attrs:
                raise CoexistError("APPFORGE_COEXIST_COMPONENT_UNSUPPORTED")
            for name in ("name", "targetActivity", "parentActivityName"):
                if "android:" + name in attrs:
                    updates["android:" + name] = qualify(source, attrs["android:" + name])
        affinity = attrs.get("android:taskAffinity")
        if affinity == source or affinity and affinity.startswith(source + "."):
            updates["android:taskAffinity"] = target + affinity[len(source):]
        begin = parser.CurrentByteIndex
        token = data[begin:tag_end(data, begin)]
        # Expat 已核验 XML；词法匹配仅用于保留其他字节和原始引号。
        seen = set()
        for match in re.finditer(rb'''([^\s=<>/]+)\s*=\s*(["'])(.*?)\2''', token, re.DOTALL):
            name = match[1].decode("utf-8")
            if name in updates and updates[name] != attrs.get(name):
                value = escape(updates[name], {'"': "&quot;", "'": "&apos;"}).encode("utf-8")
                replacements.append((begin + match.start(3), begin + match.end(3), value))
                seen.add(name)
        if any(name not in seen and updates[name] != attrs.get(name) for name in updates):
            raise CoexistError("APPFORGE_COEXIST_MANIFEST_INVALID")

    def end(_tag):
        nonlocal depth
        depth -= 1

    parser.StartElementHandler, parser.EndElementHandler = start, end
    # 本函数也拒绝 DTD；不能只依赖调用者前面已经解析过。
    if re.search(rb"<!\s*(?:DOCTYPE|ENTITY)\b", data, re.IGNORECASE):
        raise CoexistError("APPFORGE_COEXIST_MANIFEST_INVALID")
    parser.Parse(data, True)
    if not namespaces:
        raise CoexistError("APPFORGE_COEXIST_MANIFEST_INVALID")
    for begin, end, value in sorted(replacements, reverse=True):
        data = data[:begin] + value + data[end:]
    return data
