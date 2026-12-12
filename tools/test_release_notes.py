import json
import unittest
from generate_release_notes import parse_fragment, select_previous, render, manifest_notes, validate_release_manifests, MAX_MANIFEST_BYTES


class ReleaseNotesTest(unittest.TestCase):
    def test_select_previous_published_release(self):
        tags = [{"tag_name": f"v1.1.0-release.{n}", "draft": n == 30, "prerelease": False} for n in (27, 29, 30, 31)]
        self.assertEqual("v1.1.0-release.29", select_previous(tags, "v1.1.0-release.31"))

    def test_bilingual_summary_and_no_private_history(self):
        entry = parse_fragment(json.dumps(dict(category="fix", zh="修复更新", en="Fix updates")))
        result = render("v1.1.0-release.30", "v1.1.0-release.29", [entry], 4, 100000030, "a"*64)
        self.assertIn("修复更新", result)
        self.assertIn("Fix updates", result)
        self.assertIn("Previous stable release", result)
        self.assertNotIn("yagay/Xhongguo/compare", result)
        with self.assertRaises(ValueError):
            parse_fragment(json.dumps(dict(category="fix", zh="修复", en="")))

    def test_release_notes_accept_build_assigned_version_code(self):
        tag = "v1.1.0-release.37"
        code = 297075000
        manifest = {"tag": tag, "versionName": tag[1:], "versionCode": code}
        self.assertEqual(code, validate_release_manifests(tag, code, [manifest, dict(manifest)]))
        for wrong_value in (100000037, code+1, str(code)):
            with self.assertRaises(ValueError):
                validate_release_manifests(tag, code, [manifest, dict(manifest, versionCode=wrong_value)])
        with self.assertRaises(ValueError):
            validate_release_manifests(tag, code, [manifest, dict(manifest, tag="v1.1.0-release.38")])
        with self.assertRaises(ValueError):
            validate_release_manifests(tag, code, [manifest, dict(manifest, versionName="1.1.0-test.10")])

    def test_legacy_manifest_bound(self):
        for notes in ("短说明 / Notes", "长"*40000):
            data = manifest_notes({"tag":"v1.1.0-release.30", "sha256":"a"*64}, notes, "v1.1.0-release.30")
            self.assertLessEqual(len(data), MAX_MANIFEST_BYTES)
            self.assertEqual("a"*64, json.loads(data)["sha256"])
            if len(notes)>6000:
                self.assertIn("/releases/tag/v1.1.0-release.30", json.loads(data)["notes"])


if __name__ == "__main__":
    unittest.main()
