#!/usr/bin/env python3
"""只为自有负向夹具复制一个 plurals 数量键；不是 APK 修复或通用修改入口。"""
import argparse
import copy
import hashlib
import json
import struct
import zipfile
from pathlib import Path

PACKAGE = "org.appforge.samples.replanprobe"
PROBE = "compile_rejection_probe"
OTHER, ONE = 0x01000004, 0x01000006
TABLE, POOL, PACKAGE_CHUNK, TYPE = 0x0002, 0x0001, 0x0200, 0x0201
MAX_BYTES = 1024 * 1024


def require(condition, reason):
    if not condition:
        raise ValueError("APPFORGE_COMPILE_FIXTURE_" + reason)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def chunks(data, start, end):
    while start < end:
        require(start + 8 <= end, "CHUNK_HEADER")
        kind, header, size = struct.unpack_from("<HHI", data, start)
        require(8 <= header <= size and start + size <= end, "CHUNK_BOUNDS")
        yield kind, header, size, start
        start += size
    require(start == end, "CHUNK_END")


def pool(data, start, end):
    kind, header, size = struct.unpack_from("<HHI", data, start)
    require(kind == POOL and header == 28 and start + size <= end, "POOL_HEADER")
    count, styles, flags, strings, unused = struct.unpack_from("<IIIII", data, start + 8)
    require(0 < count <= 64 and styles == 0 and flags & ~0x101 == 0, "POOL_LAYOUT")
    require(header + count * 4 <= strings <= size, "POOL_INDEX")

    def length(at, width):
        require(at + width <= start + size, "POOL_LENGTH")
        value = int.from_bytes(data[at:at + width], "little")
        mask = 1 << (width * 8 - 1)
        if value & mask:
            require(at + width * 2 <= start + size, "POOL_LENGTH")
            tail = int.from_bytes(data[at + width:at + width * 2], "little")
            return ((value & (mask - 1)) << (width * 8)) | tail, at + width * 2
        return value, at + width

    result = []
    for index in range(count):
        offset = struct.unpack_from("<I", data, start + header + index * 4)[0]
        at = start + strings + offset
        utf8 = bool(flags & 0x100)
        width = 1 if utf8 else 2
        characters, at = length(at, width)
        if utf8:
            size_bytes, at = length(at, 1)
        else:
            size_bytes = characters * 2
        require(at + size_bytes + width <= start + size
                and not any(data[at + size_bytes:at + size_bytes + width]), "POOL_STRING")
        value = bytes(data[at:at + size_bytes]).decode("utf-8" if utf8 else "utf-16-le")
        require(len(value.encode("utf-16-le")) // 2 == characters, "POOL_CHARACTERS")
        result.append(value)
    return result


def duplicate(data):
    # AOSP android-15.0.0_r1 ResourceTypes.h：只接受本夹具产生的普通、非稀疏表。
    require(len(data) <= MAX_BYTES and len(data) >= 12, "TABLE_SIZE")
    require(struct.unpack_from("<HHII", data) == (TABLE, 12, len(data), 1), "TABLE_HEADER")
    outer = list(chunks(data, 12, len(data)))
    packages = [row for row in outer if row[0] == PACKAGE_CHUNK]
    globals_ = [row for row in outer if row[0] == POOL]
    require(len(packages) == len(globals_) == 1, "PACKAGE_COUNT")
    global_values = pool(data, globals_[0][3], len(data))
    _, header, size, package = packages[0]
    require(header == 288 and struct.unpack_from("<I", data, package + 8)[0] == 0x7f, "PACKAGE_HEADER")
    name = struct.unpack_from("<128H", data, package + 12)
    require("".join(chr(char) for char in name[:name.index(0)]) == PACKAGE, "PACKAGE_NAME")
    require(struct.unpack_from("<I", data, package + 284)[0] == 0, "TYPE_OFFSET")
    types = pool(data, package + struct.unpack_from("<I", data, package + 268)[0], package + size)
    keys = pool(data, package + struct.unpack_from("<I", data, package + 276)[0], package + size)
    require(types.count("plurals") == 1 and keys.count(PROBE) == 1, "PROBE_NAME")
    type_id = types.index("plurals") + 1
    matches = []
    for kind, child_header, child_size, at in chunks(data, package + header, package + size):
        if kind != TYPE or data[at + 8] != type_id:
            continue
        require(data[at + 9] == 0 and child_header >= 20, "TYPE_LAYOUT")
        count, entries = struct.unpack_from("<II", data, at + 12)
        require(count == 1 and child_header + 4 <= entries <= child_size, "ENTRY_INDEX")
        offset = struct.unpack_from("<I", data, at + child_header)[0]
        entry = at + entries + offset
        require(entry + 40 <= at + child_size, "ENTRY_BOUNDS")
        entry_size, flags, key = struct.unpack_from("<HHI", data, entry)
        require(entry_size == 16 and flags == 1 and key < len(keys) and keys[key] == PROBE, "BAG_ENTRY")
        parent, items = struct.unpack_from("<II", data, entry + 8)
        require(parent == 0 and items == 2, "BAG_COUNT")
        values = {}
        for index in range(items):
            item = entry + entry_size + index * 12
            quantity, value_size, reserved, value_type, string = struct.unpack_from("<IHBBI", data, item)
            require(quantity not in values and value_size == 8 and reserved == 0 and value_type == 3,
                    "BAG_VALUE")
            require(string < len(global_values), "BAG_STRING")
            values[quantity] = (item, global_values[string])
        require(set(values) == {OTHER, ONE}, "QUANTITIES")
        require(values[ONE][1] == "One owned probe" and values[OTHER][1] == "Other owned probes",
                "PROBE_VALUES")
        matches.append(values[OTHER][0])
    require(len(matches) == 1, "PROBE_COUNT")
    changed = bytearray(data)
    struct.pack_into("<I", changed, matches[0], ONE)
    require(sum(before != after for before, after in zip(data, changed)) == 1, "CHANGE_COUNT")
    return bytes(changed), matches[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    require(args.input.is_file() and args.input.stat().st_size <= MAX_BYTES, "INPUT_SIZE")
    require(not args.output.exists(), "OUTPUT_EXISTS")
    proof_path = args.output.with_suffix(".mutation.json")
    require(not proof_path.exists(), "PROOF_EXISTS")
    original = args.input.read_bytes()
    with zipfile.ZipFile(args.input) as source:
        names = source.namelist()
        require(len(names) == len(set(names)) and set(names) == {
            "AndroidManifest.xml", "resources.arsc", "classes.dex", "assets/fixture-owner.txt"
        }, "UNSIGNED_MEMBERS")
        require(all(member.file_size <= MAX_BYTES for member in source.infolist())
                and sum(member.file_size for member in source.infolist()) <= MAX_BYTES * 2,
                "MEMBER_SIZE")
        changed, offset = duplicate(source.read("resources.arsc"))
        with zipfile.ZipFile(args.output, "x") as target:
            for member in source.infolist():
                target.writestr(copy.copy(member), changed if member.filename == "resources.arsc"
                                else source.read(member.filename))
        with zipfile.ZipFile(args.output) as output:
            require(all(output.read(name) == source.read(name) for name in names if name != "resources.arsc"),
                    "OTHER_MEMBERS_CHANGED")
    require(args.input.read_bytes() == original, "ORIGINAL_CHANGED")
    proof = {
        "schema": 1, "scope": "owned negative fixture only; never install or claim successful repair",
        "inputSha256": digest(original), "outputSha256": digest(args.output.read_bytes()),
        "package": PACKAGE, "changedMember": "resources.arsc", "changedBytes": 1,
        "quantityKeyOffset": offset, "beforeQuantityKey": OTHER, "afterQuantityKey": ONE,
        "unusedResource": PROBE, "otherMembersAndOriginalUnchanged": True,
    }
    with proof_path.open("x") as output:
        output.write(json.dumps(proof, indent=2) + "\n")
    print(args.output)


if __name__ == "__main__":
    main()
