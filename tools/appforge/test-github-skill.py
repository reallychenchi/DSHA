#!/usr/bin/env python3
import hashlib
import importlib.util
from pathlib import Path
import tempfile
import time
import unittest
import zipfile


SCRIPT = Path(__file__).resolve().parents[2] / "app/src/appforge/assets/appforge-github-skill.py"
SPEC = importlib.util.spec_from_file_location("github_skill", SCRIPT)
skill = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(skill)
BODY = b"---\nname: owned-fixture\ndescription: Local fixture\n---\nRead this.\n"


def blob(data):
    return hashlib.sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()


class ImportTest(unittest.TestCase):
    def test_pins_raw_urls_and_preserves_executable_review_flag(self):
        rows = (f"100644 blob {blob(BODY)}\towned/SKILL.md\0"
                f"100755 blob {blob(b'echo')}\towned/scripts/run\0").encode("ascii")
        files = skill.read_tree(rows, "owned")
        commit = "a" * 40
        seen = []

        def read(url, _deadline):
            seen.append(url)
            return BODY if url.endswith("SKILL.md") else b"echo"

        with tempfile.TemporaryDirectory() as temp:
            target = Path(temp) / "skill.zip"
            skill.create_zip(target, "owner", "repo", commit, "owned", files, time.monotonic() + 1, read)
            with zipfile.ZipFile(target) as archive:
                self.assertEqual(BODY, archive.read("SKILL.md"))
                self.assertEqual(0o100755, archive.getinfo("scripts/run").external_attr >> 16)
        self.assertEqual([f"https://raw.githubusercontent.com/owner/repo/{commit}/owned/{name}"
                          for name in ("SKILL.md", "scripts/run")], seen)

    def test_rejects_symlinks_submodules_and_escaping_paths(self):
        for row in (f"120000 blob {blob(BODY)}\towned/SKILL.md\0",
                    f"160000 commit {blob(BODY)}\towned/module\0",
                    f"100644 blob {blob(BODY)}\towned/../outside\0"):
            with self.assertRaises(skill.ImportErrorCode):
                skill.read_tree(row.encode("ascii"), "owned")

    def test_rejects_wrong_blob_even_when_size_matches(self):
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(skill.ImportErrorCode, "SKILL_GITHUB_INTEGRITY"):
                skill.create_zip(Path(temp) / "skill.zip", "owner", "repo", "a" * 40, "",
                                 {"SKILL.md": (blob(BODY), "100644")}, time.monotonic() + 1,
                                 lambda _url, _deadline: b"!" * len(BODY))


if __name__ == "__main__":
    unittest.main()
