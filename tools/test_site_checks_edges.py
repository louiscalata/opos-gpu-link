import tempfile
import unittest
from pathlib import Path

import sync_facts
from site_markdown import markdown_anchors


class MarkdownAnchors(unittest.TestCase):
    def test_an_inline_triple_backtick_span_does_not_open_a_code_block(self):
        self.assertIn("next-section", markdown_anchors("```code``` is an inline span.\n\n## Next Section\n"))


class SecurityNotices(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.notice = sync_facts.SECURITY_COPY["disabled"]
        policy = "See [SECURITY.md](SECURITY.md) for vulnerability reporting."
        self.write("SECURITY.md", self.notice)
        self.write("site/security.html", f"<p>{self.notice}</p>")
        self.write(sync_facts.STUDIO, self.notice)
        self.write("README.md", policy)
        self.write("CONTRIBUTING.md", policy)
        self.write(sync_facts.ISSUE_CONTACT, f"{self.notice}\n{sync_facts.PUBLIC_ISSUE}")

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def problems(self):
        return list(sync_facts.check_security(self.root, "disabled"))

    def test_line_wrapped_notices_are_accepted(self):
        for name in ("SECURITY.md", sync_facts.STUDIO):
            self.write(name, self.notice.replace(" ", "\n"))
        self.assertEqual(self.problems(), [])

    def test_stale_wording_split_over_lines_is_still_found(self):
        self.write("README.md", "See [SECURITY.md](SECURITY.md) for vulnerability reporting.\n"
                                "Report vulnerabilities\nprivately.")
        self.assertEqual(self.problems(), ["README.md: private reporting is disabled"])

    def test_the_studio_handoff_table_is_not_read_as_copy(self):
        stale = sync_facts.SECURITY_COPY["enabled"]
        self.write(sync_facts.STUDIO, f"{self.notice}\n---\n| {stale} |\n")
        self.assertEqual(self.problems(), [])


class StudioDraft(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.draft = "Draft body\n---\n| old | v1 |\n"
        (self.root / "README.md").write_text("v1", encoding="utf-8")
        path = self.root / sync_facts.STUDIO
        path.parent.mkdir(parents=True)
        path.write_text(self.draft, encoding="utf-8")

    def errors(self, target):
        facts = {"version": {"value": "v1", "source": "test", "checks": {target: "{value}"}}}
        errors, _ = sync_facts.check(self.root, facts, self.root / sync_facts.RELEASE, self.draft, forbidden={})
        return errors

    def test_an_up_to_date_draft_that_no_fact_targets_is_not_reported(self):
        self.assertEqual([e for e in self.errors("README.md") if "differs" in e], [])

    def test_a_glob_match_does_not_read_the_handoff_table(self):
        self.assertTrue(any("gpu-link-page-draft.md" in error for error in self.errors("docs/**/*.md")))


if __name__ == "__main__":
    unittest.main()
