"""结构化补丁的审批、前后置条件、原件保全与不支持语义回归。"""
import copy
import importlib.util
from pathlib import Path
import sys
import unittest

fixture_spec = importlib.util.spec_from_file_location("analysis_fixture", Path(__file__).with_name("test-apk-analysis.py"))
fixture = importlib.util.module_from_spec(fixture_spec)
fixture_spec.loader.exec_module(fixture)
import appforge_apk_analysis as analysis
import appforge_apk_patch as patch


class PatchTest(unittest.TestCase):
    setUp = fixture.AnalysisTest.setUp
    scan = fixture.AnalysisTest.scan
    write_apk = fixture.AnalysisTest.write_apk

    def plan(self, pairs):
        report = self.scan()
        selections = []
        for name, after in pairs:
            row = next(row for row in report["candidates"] if row.get("name", row.get("method")) == name)
            selections.append({"candidateId": row["id"], "after": after})
        plan = patch.bind(report, selections)
        return report, plan, analysis.digest(patch.canonical(plan))

    def apply(self, report, plan, approval, output=None):
        return patch.apply(self.apk, self.decoded, output or self.root / "work", report, plan, approval)

    def test_method_and_string_patch_preserve_input_and_unselected_bytes(self):
        source = {p: p.read_bytes() for p in self.decoded.rglob("*") if p.is_file()}
        apk = self.apk.read_bytes()
        report, plan, approval = self.plan([("showSponsoredCard()Z", False), ("reader_title", "阅读器 & News")])
        receipt = self.apply(report, plan, approval)
        self.assertEqual("PATCH_VERIFIED", receipt["status"])
        self.assertEqual(apk, self.apk.read_bytes())
        for path, before in source.items():
            self.assertEqual(before, path.read_bytes())
        output = self.root / "work"
        smali = output / self.smali.relative_to(self.decoded)
        self.assertEqual(self.smali.read_bytes().replace(b"const/4 v0, 0x1", b"const/4 v0, 0x0"), smali.read_bytes())
        values = output / self.values.relative_to(self.decoded)
        self.assertIn("阅读器 &amp; News", values.read_text())
        self.assertIn('<bool name="promo_visible">true</bool>', values.read_text())
        self.assertEqual(2, sum(row["changed"] for row in receipt["files"]))

    def test_multiple_changes_in_one_xml_preserve_comments_attributes_and_unicode(self):
        self.values.write_text('''<resources><!-- 保留注释 -->
<item formatted="false" name="reader_title" type="string">Reader</item>
<bool name="promo_visible">true</bool></resources>''')
        report, plan, approval = self.plan([("reader_title", "New title"), ("promo_visible", "false")])
        self.apply(report, plan, approval)
        actual = (self.root / "work" / self.values.relative_to(self.decoded)).read_bytes()
        self.assertEqual(self.values.read_bytes().replace(b">Reader<", b">New title<").replace(b">true<", b">false<"), actual)

    def test_empty_string_element_is_expanded_without_changing_other_values(self):
        self.values.write_text('<resources><string name="reader_title" /><bool name="promo_visible">true</bool></resources>')
        report, plan, approval = self.plan([("reader_title", "Named")])
        self.apply(report, plan, approval)
        self.assertIn('<string name="reader_title" >Named</string>', (self.root / "work/res/values/config.xml").read_text())

    def test_approval_and_any_source_precondition_fail_before_creating_output(self):
        report, plan, approval = self.plan([("showSponsoredCard()Z", False)])
        with self.assertRaisesRegex(patch.PatchError, "APPROVAL_MISMATCH"):
            self.apply(report, plan, "0" * 64)
        self.smali.write_text(self.smali.read_text().replace(".locals 1", ".locals 2"))
        with self.assertRaisesRegex(patch.PatchError, "PRECONDITION_FAILED"):
            self.apply(report, plan, approval)
        self.assertFalse((self.root / "work").exists())

    def test_apk_changed_is_not_accepted_as_original(self):
        report, plan, approval = self.plan([("reader_title", "Changed")])
        self.apk.write_bytes(b"changed original")
        with self.assertRaisesRegex(patch.PatchError, "INPUT_CHANGED"):
            self.apply(report, plan, approval)
        self.assertFalse((self.root / "work").exists())

    def test_unselected_asset_change_after_analysis_is_not_an_approved_input(self):
        asset = self.decoded / "assets/owner.txt"
        asset.parent.mkdir()
        asset.write_text("approved asset")
        report, plan, approval = self.plan([("reader_title", "Changed")])
        asset.write_text("unapproved asset")
        with self.assertRaisesRegex(patch.PatchError, "PRECONDITION_FAILED"):
            self.apply(report, plan, approval)
        self.assertFalse((self.root / "work").exists())

    def test_model_cannot_supply_paths_scripts_or_preconditions(self):
        report = self.scan()
        row = next(row for row in report["candidates"] if row.get("name") == "reader_title")
        for extra in [{"file": "../other.xml"}, {"command": "echo anything"}, {"precondition": {}}]:
            with self.assertRaisesRegex(patch.PatchError, "SELECTION_INVALID"):
                patch.bind(report, [{"candidateId": row["id"], "after": "New", **extra}])

    def test_duplicate_noop_and_wrong_types_are_rejected(self):
        report = self.scan()
        row = next(row for row in report["candidates"] if row.get("method") == "showSponsoredCard()Z")
        selection = {"candidateId": row["id"], "after": False}
        with self.assertRaisesRegex(patch.PatchError, "SELECTION_INVALID"):
            patch.bind(report, [selection, selection])
        for value in [0, "false", True, None, {"code": "return false"}]:
            with self.assertRaisesRegex(patch.PatchError, "VALUE_UNSUPPORTED"):
                patch.bind(report, [{**selection, "after": value}])

    def test_android_references_escapes_and_format_strings_are_not_plain_literals(self):
        for value in ["@string/other", "?attr/title", r"a\nb", "Hello %s", "it's", 'a "b"', " padded "]:
            report = self.scan()
            row = next(row for row in report["candidates"] if row.get("name") == "reader_title")
            with self.assertRaisesRegex(patch.PatchError, "VALUE_UNSUPPORTED"):
                patch.bind(report, [{"candidateId": row["id"], "after": value}])
        self.values.write_text('<resources><string name="reader_title">@string/other</string></resources>')
        with self.assertRaisesRegex(patch.PatchError, "CANDIDATE_UNSUPPORTED"):
            self.plan([("reader_title", "New")])

    def test_nonconstant_method_cannot_become_arbitrary_code(self):
        with self.assertRaisesRegex(patch.PatchError, "CANDIDATE_UNSUPPORTED"):
            self.plan([("hasAccount()Z", False)])

    def test_tampered_bound_plan_is_rejected_even_with_new_approval_digest(self):
        report, plan, approval = self.plan([("reader_title", "Changed")])
        plan["changes"][0]["precondition"]["file"] = "../outside.xml"
        with self.assertRaisesRegex(patch.PatchError, "PLAN_INVALID"):
            self.apply(report, plan, analysis.digest(patch.canonical(plan)))

    def test_links_original_output_and_existing_output_are_rejected(self):
        report, plan, approval = self.plan([("reader_title", "Changed")])
        with self.assertRaisesRegex(patch.PatchError, "OUTPUT_REJECTED"):
            self.apply(report, plan, approval, self.decoded / "output")
        output = self.root / "existing"
        output.mkdir()
        sentinel = output / "keep.txt"
        sentinel.write_text("keep")
        with self.assertRaises(FileExistsError):
            self.apply(report, plan, approval, output)
        self.assertEqual("keep", sentinel.read_text())
        self.values.unlink()
        self.values.symlink_to(sentinel)
        with self.assertRaisesRegex(analysis.AnalysisError, "PATH_REJECTED"):
            self.apply(report, plan, approval)
        self.assertEqual("keep", sentinel.read_text())


if __name__ == "__main__":
    unittest.main()
