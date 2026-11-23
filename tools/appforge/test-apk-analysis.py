"""本地扫描合同：跨包名/版本、资源/Smali、输入完整性及模型摘要脱敏。"""
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import sys
import tempfile
import unittest
import zipfile
import zlib

ASSETS = Path(__file__).resolve().parents[2] / "app/src/appforge/assets"
sys.path.insert(0, str(ASSETS))
import appforge_apk_analysis as analysis
from appforge_dex_analysis import DexError, inspect_dex


def dex(descriptors):
    strings = len(descriptors)
    string_at, type_at, class_at = 112, 112 + strings * 4, 112 + strings * 8
    body_at = class_at + strings * 32
    result = bytearray(body_at)
    result[:8] = b"dex\n035\0"
    struct.pack_into("<III", result, 32, 0, 112, 0x12345678)
    for count_offset, offset_offset, offset in [(56, 60, string_at), (64, 68, type_at), (96, 100, class_at)]:
        struct.pack_into("<II", result, count_offset, strings, offset if strings else 0)
    for number, descriptor in enumerate(descriptors):
        assert len(descriptor) < 128
        struct.pack_into("<I", result, string_at + 4 * number, len(result))
        struct.pack_into("<I", result, type_at + 4 * number, number)
        struct.pack_into("<I", result, class_at + 32 * number, number)
        result.extend(bytes([len(descriptor)]) + descriptor.encode() + b"\0")
    struct.pack_into("<I", result, 32, len(result))
    result[12:32] = hashlib.sha1(result[32:]).digest()
    struct.pack_into("<I", result, 8, zlib.adler32(result[12:]) & 0xffffffff)
    return bytes(result)


class AnalysisTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.decoded, self.readable = self.root / "decoded", self.root / "jadx"
        (self.decoded / "res/values").mkdir(parents=True)
        (self.decoded / "smali/org/example").mkdir(parents=True)
        (self.readable / "sources/org/example").mkdir(parents=True)
        self.manifest = self.decoded / "AndroidManifest.xml"
        self.manifest.write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
 package="org.example.reader" android:versionCode="7"><application android:label="@string/reader_title">
 <activity android:name=".ReaderActivity" android:exported="true"/>
 </application></manifest>''')
        self.values = self.decoded / "res/values/config.xml"
        self.values.write_text('''<resources><bool name="promo_visible">true</bool>
 <string name="reader_title">Reader</string><string name="endpoint">https://private.invalid/path</string>
 </resources>''')
        self.smali = self.decoded / "smali/org/example/ReaderActivity.smali"
        self.smali.write_text('''.class public Lorg/example/ReaderActivity;
.super Landroid/app/Activity;
.method private showSponsoredCard()Z
 .locals 1
 .line 10
 const/4 v0, 0x1
 return v0
.end method
.method private hasAccount()Z
 .locals 1
 invoke-static {}, Lorg/example/Session;->ready()Z
 move-result v0
 return v0
.end method
''')
        self.java = self.readable / "sources/org/example/ReaderActivity.java"
        self.java.write_text('''package org.example;
class ReaderActivity {
 void render() {
  if (showSponsoredCard() && getResources().getBoolean(R.bool.promo_visible)) {
   addView(new TextView("Sponsored card"));
  }
 }
}''')
        self.apk = self.root / "input.apk"
        self.write_apk()

    def write_apk(self, payload=None):
        with zipfile.ZipFile(self.apk, "w") as archive:
            archive.writestr("classes.dex", payload or dex(["Lorg/example/ReaderActivity;"]))
            archive.writestr("AndroidManifest.xml", b"unit: native layer verifies binary manifest and signature")
        self.sha = hashlib.sha256(self.apk.read_bytes()).hexdigest()

    def scan(self):
        return analysis.inspect(self.apk, self.decoded, self.readable, self.sha)

    def test_non_fixture_identity_resources_and_real_method_structure(self):
        result = self.scan()
        self.assertEqual("org.example.reader", result["manifest"]["packageName"])
        self.assertEqual("7", result["manifest"]["decodedVersionCode"])
        resource = next(row for row in result["candidates"] if row.get("name") == "promo_visible")
        self.assertTrue(resource["supported"])
        self.assertEqual("true", resource["value"])
        self.assertTrue(resource["references"])
        method = next(row for row in result["candidates"] if row.get("method") == "showSponsoredCard()Z")
        self.assertTrue(method["supported"])
        self.assertTrue(method["value"])
        self.assertEqual(64, len(method["methodSha256"]))
        other = next(row for row in result["candidates"] if row.get("method") == "hasAccount()Z")
        self.assertFalse(other["supported"])
        self.assertEqual(1, result["dex"][0]["classCount"])
        self.assertGreaterEqual(len(result["modelSummary"]["candidates"]), 3)
        self.assertIn(method["id"], [row["id"] for row in result["modelSummary"]["candidates"]])

    def test_model_summary_omits_private_values_paths_and_source_identifiers(self):
        result = self.scan()
        summary = json.dumps(result["modelSummary"])
        self.assertNotIn("private.invalid", summary)
        self.assertNotIn("sources/org", summary)
        self.assertNotIn(str(self.root), summary)
        self.assertGreater(result["modelSummary"]["omittedSensitiveCandidates"], 0)
        self.assertFalse(result["modelSummary"]["sdkHintsAreProof"])
        self.java.write_text('''if (showSponsoredCard()) { String token = "private-test-value"; }''')
        summary = json.dumps(self.scan()["modelSummary"])
        self.assertNotIn("private-test-value", summary)

    def test_source_hash_change_and_links_are_rejected(self):
        self.apk.write_bytes(b"changed")
        with self.assertRaisesRegex(analysis.AnalysisError, "INPUT_CHANGED"):
            self.scan()
        self.write_apk()
        outside = self.root / "outside.xml"
        outside.write_text("<resources/>")
        self.values.unlink()
        self.values.symlink_to(outside)
        with self.assertRaisesRegex(analysis.AnalysisError, "PATH_REJECTED"):
            self.scan()

    def test_entity_expansion_and_ambiguous_resources_are_not_patchable(self):
        self.values.write_text('<!DOCTYPE resources [<!ENTITY x "value">]><resources><string name="x">&x;</string></resources>')
        with self.assertRaisesRegex(analysis.AnalysisError, "XML_UNSUPPORTED"):
            self.scan()
        self.values.write_text('<resources><bool name="promo_visible">true</bool></resources>')
        (self.decoded / "res/values/other.xml").write_text('<resources><bool name="promo_visible">true</bool></resources>')
        rows = [row for row in self.scan()["candidates"] if row.get("name") == "promo_visible"]
        self.assertEqual(2, len(rows))
        self.assertTrue(all(not row["supported"] and row["reason"] == "RESOURCE_MATCH_NOT_UNIQUE" for row in rows))

    def test_method_annotations_and_nonconstant_code_are_preserved_as_unsupported(self):
        self.smali.write_text(self.smali.read_text().replace(" .line 10", " .annotation runtime Lorg/example/Keep;\n .end annotation"))
        rows = [row for row in self.scan()["candidates"] if row["kind"] == "boolean-method"]
        self.assertTrue(all(not row["supported"] for row in rows))

    def test_sdk_prefix_only_records_a_class_hint(self):
        self.write_apk(dex(["Lcom/google/android/gms/ads/AdView;", "Lorg/example/ReaderActivity;"]))
        result = self.scan()
        self.assertEqual("google-mobile-ads", result["dex"][0]["sdkHints"][0]["id"])
        self.assertFalse(result["modelSummary"]["sdkHintsAreProof"])

    def test_malformed_dex_and_future_versions_do_not_become_valid_code(self):
        payload = bytearray(dex(["Lorg/example/ReaderActivity;"]))
        payload[-2] ^= 1
        with self.assertRaisesRegex(DexError, "DEX_INVALID"):
            inspect_dex(bytes(payload))
        payload[:8] = b"dex\n041\0"
        self.assertFalse(inspect_dex(bytes(payload))["supported"])
        payload[:8] = b"dex\n035\0"
        payload[56:64] = struct.pack("<II", 500_001, 112)
        payload[12:32] = hashlib.sha1(payload[32:]).digest()
        struct.pack_into("<I", payload, 8, zlib.adler32(payload[12:]) & 0xffffffff)
        with self.assertRaisesRegex(DexError, "DEX_LIMIT"):
            inspect_dex(bytes(payload))

    def test_report_is_deterministic_and_input_bytes_are_unchanged(self):
        before = self.apk.read_bytes()
        self.assertEqual(self.scan(), self.scan())
        self.assertEqual(before, self.apk.read_bytes())

    def test_multidex_ten_and_package_private_classes_are_scanned(self):
        secondary = self.decoded / "smali_classes10/org/example/Extra.smali"
        secondary.parent.mkdir(parents=True)
        secondary.write_text(self.smali.read_text().replace(".class public Lorg/example/ReaderActivity;", ".class Lorg/example/Extra;"))
        with zipfile.ZipFile(self.apk, "a") as archive:
            archive.writestr("classes10.dex", dex(["Lorg/example/Extra;"]))
        self.sha = hashlib.sha256(self.apk.read_bytes()).hexdigest()
        result = self.scan()
        self.assertEqual({"classes.dex", "classes10.dex"}, {row["file"] for row in result["dex"]})
        self.assertTrue(any(row.get("classDescriptor") == "Lorg/example/Extra;" for row in result["candidates"]))

    def test_short_credential_resources_are_not_sent_as_public_literals(self):
        self.values.write_text('<resources><string name="client_api_key">short-value</string></resources>')
        summary = self.scan()["modelSummary"]
        self.assertNotIn("short-value", json.dumps(summary))
        self.assertGreater(summary["omittedSensitiveCandidates"], 0)

    def test_long_structural_class_descriptor_keeps_the_supported_method_in_model_summary(self):
        descriptor = "Lorg/appforge/samples/replanprobe/ReaderActivity;"
        self.assertIsNotNone(analysis.SENSITIVE.search(descriptor))
        self.smali.write_text(self.smali.read_text().replace("Lorg/example/ReaderActivity;", descriptor))
        self.write_apk(dex([descriptor]))
        report = self.scan()
        method = next(row for row in report["candidates"] if row.get("method") == "showSponsoredCard()Z")
        self.assertTrue(method["supported"])
        sent = next((row for row in report["modelSummary"]["candidates"] if row["id"] == method["id"]), None)
        self.assertIsNotNone(sent, "A normal class namespace is not a secret token")
        self.assertEqual(descriptor, sent["classDescriptor"])
        self.assertNotIn("private.invalid", json.dumps(report["modelSummary"]))
        self.assertNotIn(str(self.root), json.dumps(report["modelSummary"]))

    def test_credential_class_parts_and_malformed_private_paths_remain_omitted(self):
        source = self.smali.read_text()
        descriptors = [
            "Lorg/example/" + "Q" * 48 + ";",
            "Lorg/example/" + "a1" * 16 + ";",
            "Lorg/example/ApiKeyHolder;",
            "Lorg/example/sk-synthetic-test-value;",
            "Lorg/example/data/user/0/Reader;",
        ]
        for descriptor in descriptors:
            with self.subTest(descriptor=descriptor):
                self.smali.write_text(source.replace("Lorg/example/ReaderActivity;", descriptor))
                self.write_apk(dex([descriptor]))
                report = self.scan()
                method = next(row for row in report["candidates"] if row.get("method") == "showSponsoredCard()Z")
                self.assertTrue(method["supported"])
                self.assertNotIn(method["id"], [row["id"] for row in report["modelSummary"]["candidates"]])
                self.assertGreater(report["modelSummary"]["omittedSensitiveCandidates"], 0)

    def test_global_reference_and_model_budgets_are_explicit(self):
        from unittest.mock import patch
        with patch.object(analysis, "MAX_REFERENCE_BYTES", 1):
            result = self.scan()
        self.assertTrue(result["limits"]["codeReferenceBudgetReached"])
        with patch.object(analysis, "MAX_MODEL_BYTES", 2048):
            result = self.scan()
        self.assertGreater(result["modelSummary"]["omittedBudgetCandidates"], 0)
        self.assertLessEqual(len(json.dumps(result["modelSummary"]).encode()), 2048)

    def test_invalid_dex_version_is_a_stable_parse_error(self):
        payload = bytearray(dex(["Lorg/example/ReaderActivity;"]))
        payload[4] = 255
        with self.assertRaisesRegex(DexError, "DEX_INVALID"):
            inspect_dex(bytes(payload))


if __name__ == "__main__":
    unittest.main()
