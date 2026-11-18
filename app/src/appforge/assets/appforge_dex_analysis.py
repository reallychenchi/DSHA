"""只读 DEX 类描述符分析。SDK 前缀仅为线索，不授权删除或修改代码。"""
import hashlib
import re
import struct
import zlib


class DexError(ValueError):
    pass


# 这是可解释的描述符前缀线索，不将前缀出现当成完整 SDK 集成或广告行为证明。
SDK_PREFIXES = {
    "google-mobile-ads": "Lcom/google/android/gms/ads/",
    "applovin": "Lcom/applovin/",
    "pangle": "Lcom/bytedance/sdk/openadsdk/",
    "unity-ads": "Lcom/unity3d/ads/",
    "meta-audience-network": "Lcom/facebook/ads/",
}
MAX_CLASSES = 50_000
MAX_STRINGS = 500_000
MAX_DESCRIPTOR_BYTES = 4096


def _u32(data, offset):
    if offset < 0 or offset + 4 > len(data):
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    return struct.unpack_from("<I", data, offset)[0]


def _table(data, count_at, offset_at, stride, maximum):
    count, offset = _u32(data, count_at), _u32(data, offset_at)
    if count > maximum:
        raise DexError("APPFORGE_ANALYSIS_DEX_LIMIT")
    if (count and (offset < 112 or offset + count * stride > len(data))) \
            or (not count and offset != 0):
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    return count, offset


def _descriptor(data, offset):
    # MUTF-8 的长度是 UTF-16 单元数；描述符中的补充字符必须成对解码。
    length, shift = 0, 0
    for _ in range(5):
        if offset >= len(data):
            raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
        byte = data[offset]
        offset += 1
        length |= (byte & 0x7f) << shift
        if byte < 128:
            break
        shift += 7
    else:
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    if length > MAX_DESCRIPTOR_BYTES:
        raise DexError("APPFORGE_ANALYSIS_DEX_DESCRIPTOR_LIMIT")
    end = data.find(b"\0", offset, min(len(data), offset + MAX_DESCRIPTOR_BYTES + 1))
    if end < 0:
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    encoded = data[offset:end]
    units, at = [], 0
    while at < len(encoded):
        first = encoded[at]
        at += 1
        if 0 < first < 128:
            value = first
        elif first & 0xe0 == 0xc0 and at < len(encoded):
            second = encoded[at]
            at += 1
            if second & 0xc0 != 0x80:
                raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
            value = ((first & 31) << 6) | (second & 63)
            if value < 128 and value != 0:
                raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
        elif first & 0xf0 == 0xe0 and at + 1 < len(encoded):
            second, third = encoded[at:at + 2]
            at += 2
            if second & 0xc0 != 0x80 or third & 0xc0 != 0x80:
                raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
            value = ((first & 15) << 12) | ((second & 63) << 6) | (third & 63)
            if value < 2048:
                raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
        else:
            raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
        units.append(value)
    if len(units) != length:
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    try:
        value = b"".join(struct.pack("<H", unit) for unit in units).decode("utf-16-le")
    except UnicodeError as error:
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID") from error
    if not re.fullmatch(r"L(?:[^/\s.;\[\x00\\]+/)*[^/\s.;\[\x00\\]+;", value):
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    return value


def inspect_dex(data):
    digest = hashlib.sha256(data).hexdigest()
    if len(data) < 112 or data[:4] != b"dex\n" or data[7] != 0:
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    if not re.fullmatch(rb"[0-9]{3}", data[4:7]):
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    version = data[4:7].decode("ascii")
    if version not in {"035", "037", "038", "039", "040"}:
        return {"sha256": digest, "version": version, "supported": False,
                "reason": "APPFORGE_ANALYSIS_DEX_VERSION_UNSUPPORTED"}
    if _u32(data, 32) != len(data) or _u32(data, 36) != 112 \
            or _u32(data, 40) != 0x12345678 \
            or _u32(data, 8) != zlib.adler32(memoryview(data)[12:]) & 0xffffffff \
            or data[12:32] != hashlib.sha1(memoryview(data)[32:]).digest():
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    strings, string_at = _table(data, 56, 60, 4, MAX_STRINGS)
    types, type_at = _table(data, 64, 68, 4, MAX_STRINGS)
    methods, _ = _table(data, 88, 92, 8, 65_536)
    classes, class_at = _table(data, 96, 100, 32, MAX_CLASSES)
    descriptors = []
    for number in range(classes):
        type_index = _u32(data, class_at + number * 32)
        if type_index >= types:
            raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
        string_index = _u32(data, type_at + type_index * 4)
        if string_index >= strings:
            raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
        descriptors.append(_descriptor(data, _u32(data, string_at + string_index * 4)))
    if len(set(descriptors)) != len(descriptors):
        raise DexError("APPFORGE_ANALYSIS_DEX_INVALID")
    hints = []
    for name, prefix in SDK_PREFIXES.items():
        matches = sorted(value for value in descriptors if value.startswith(prefix))
        if matches:
            hints.append({"id": name, "kind": "class-descriptor-prefix", "prefix": prefix,
                          "classCount": len(matches), "examples": matches[:4]})
    return {"sha256": digest, "version": version, "supported": True,
            "methodCount": methods, "classCount": classes,
            "classDescriptors": sorted(descriptors), "sdkHints": hints}
