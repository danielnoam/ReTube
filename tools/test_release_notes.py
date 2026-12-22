import pathlib
import tempfile
import unittest

import fork_update_manifest as fm
import release_notes as rn

LOG = "# Changelog\n\nIntro.\n\n## 1.20.0 — 2026-12-22\n\nNew since dn-1.19.0-1.\n\n### New\n\n- **Old one**\n  wrapped.\n\n## 1.19.0 — 2026-12-20\n\n### Fixed\n\n- Older.\n"


class ReleaseNotesTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.tmp.name)
        (self.root / "changes").mkdir()
        (self.root / "CHANGELOG.md").write_text(LOG, encoding="utf-8")
        self.note("README", "# How\n")
        self.note("a", "### Fixed\n\n- A fix.\n\n### New\n\n- **From a**, which\n  wraps.\n")
        self.note("b", "### New\n\n- From b.\n")

    def tearDown(self):
        self.tmp.cleanup()

    def note(self, name, text):
        (self.root / "changes" / f"{name}.md").write_text(text, encoding="utf-8")

    def log(self):
        return (self.root / "CHANGELOG.md").read_text(encoding="utf-8")

    def test_new_version_goes_on_top_and_the_notes_go(self):
        self.assertEqual(2, rn.release("1.21.0", self.root, "2027-01-01"))
        entry = ("## 1.21.0 — 2027-01-01\n\n### New\n\n- **From a**, which\n  wraps.\n- From b.\n\n"
                 "### Fixed\n\n- A fix.\n\n")
        self.assertEqual(LOG.replace("## 1.20.0", entry + "## 1.20.0"), self.log())
        self.assertEqual(["README.md"], [p.name for p in (self.root / "changes").iterdir()])

    def test_same_version_again_joins_its_lists(self):
        rn.release("1.20.0", self.root)
        self.assertIn("New since dn-1.19.0-1.\n\n### New\n\n- **Old one**\n  wrapped.\n- **From a**, which\n  wraps.\n"
                      "- From b.\n\n### Fixed\n\n- A fix.\n\n## 1.19.0", self.log())
        self.assertEqual(1, self.log().count("## 1.20.0"))

    def test_nothing_changes_when_a_note_is_malformed(self):
        self.note("c", "Just a sentence.\n")
        with self.assertRaisesRegex(ValueError, "c.md"):
            rn.release("1.21.0", self.root)
        self.assertEqual(LOG, self.log())

    def test_no_notes_is_an_error(self):
        rn.release("1.21.0", self.root)
        with self.assertRaises(ValueError):
            rn.release("1.22.0", self.root)


class UpdateManifestTest(unittest.TestCase):
    ENGLISH = {"1.20.0": ["a"] * 10, "1.19.0": ["b"], "1.18.0": ["c"], "1.17.1": ["NewTube's"]}

    def test_versions_codes_and_languages(self):
        got = fm.entries("1.20.0", "1.20.0-2", 1200002, self.ENGLISH, {"1.19.0": ["be"]})
        self.assertEqual(["1.20.0-2", "1.19.0", "1.18.0"], list(got))
        self.assertEqual([1200002, 1190001, 1180001], [e["versionCode"] for e in got.values()])
        self.assertEqual(8, len(got["1.20.0-2"]["changelog"]))
        self.assertEqual(["be"], got["1.19.0"]["changelog_es"])

    def test_a_changelog_without_this_version_stops_the_release(self):
        with self.assertRaises(SystemExit):
            fm.entries("1.21.0", "1.21.0-1", 1210001, self.ENGLISH, {})

    def test_release_page_gets_the_lists_only(self):
        self.assertEqual("### New\n\n- **Old one**\n  wrapped.", fm.full_entry("1.20.0", LOG))


if __name__ == "__main__":
    unittest.main()
