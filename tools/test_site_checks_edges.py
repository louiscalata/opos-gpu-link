import tempfile
import unittest
from pathlib import Path

import sync_facts
from site_markdown import markdown_anchors


class MarkdownAnchors(unittest.TestCase):
    def test_an_inline_triple_backtick_span_does_not_open_a_code_block(self):
        self.assertIn("next-section", markdown_anchors("```code``` is an inline span.\n\n## Next Section\n"))

    def test_anchors_match_github_for_comments_setext_and_inline_markup(self):
        source = ("<!--\n# Intro\n-->\n- item\n---\n\n# Use <code>init</code>\n\n"
                  "# _Hello_ world\n\n# snake_case_name\n\n# Hello\tTab\n\n"
                  "> quoted\n---\n\nReal setext\n---\n")
        self.assertEqual(markdown_anchors(source), {
            "use-init", "hello-world", "snake_case_name", "hellotab", "real-setext",
        })

    def test_code_fences_and_spans_keep_comment_markers_literal(self):
        source = ("```html\n<!--\n```\n\n# The `<br>` tag\n\n# The `_init_` method\n\n"
                  "# _Use `[a](b)`_\n\n`<!--` is an inline span.\n\n# Next Section\n")
        self.assertEqual(markdown_anchors(source), {"the-br-tag", "the-_init_-method", "use-ab", "next-section"})

    def test_an_indented_comment_marker_does_not_open_an_html_block(self):
        self.assertEqual(markdown_anchors("    <!--\n\n# Next Section\n"), {"next-section"})

    def test_a_comment_block_skips_the_whole_closing_line(self):
        for source in ("<!-- hidden --># Intro\n", "<!-- hidden\n--># Intro\n"):
            with self.subTest(source=source):
                self.assertEqual(markdown_anchors(source), set())

    def test_an_escaped_opening_angle_bracket_keeps_the_tag_text(self):
        self.assertEqual(markdown_anchors(r"# Use \<br> here"), {"use-br-here"})

    def test_nested_underscore_emphasis_keeps_only_the_text(self):
        self.assertEqual(markdown_anchors("# _foo __bar__ baz_"), {"foo-bar-baz"})

    def test_backslash_escaped_underscores_stay_literal(self):
        self.assertEqual(markdown_anchors(r"# \_init\_"), {"_init_"})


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

    def test_forbidden_replacement_copy_is_found_with_trailing_whitespace(self):
        (self.root / sync_facts.STUDIO).write_text("Draft body\n---\n| old | same word | \n", encoding="utf-8")
        self.assertEqual(list(sync_facts.check_forbidden(self.root, self.root / sync_facts.RELEASE,
                                                       sync_facts.FORBIDDEN)),
                         [rf"{sync_facts.STUDIO}: forbidden copy (\bsame word\b)"])


class VisualColors(unittest.TestCase):
    def test_a_custom_property_ending_in_a_theme_token_is_reported(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            path = root / "site/assets/site.css"
            path.parent.mkdir(parents=True)
            path.write_text(":root { --custom--bg: #fff; }", encoding="utf-8")
            self.assertEqual(list(sync_facts.check_visuals(root)),
                             ["site/assets/site.css: use theme tokens for visual colors"])

    def test_css_ignores_comments_and_short_theme_tokens_but_flags_raw_declarations(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            path = root / "site/assets/site.css"
            path.parent.mkdir(parents=True)
            css = "/*\n color: #abcdef;\n*/\n:root { --bg: #fff; }\np { color: var(--bg); }\n"
            path.write_text(css, encoding="utf-8")
            self.assertEqual(list(sync_facts.check_visuals(root)), [])

            path.write_text(css + 'a { content: "/*"; color: #abc; } b { content: "*/"; }\n', encoding="utf-8")
            self.assertEqual(list(sync_facts.check_visuals(root)),
                             ["site/assets/site.css: use theme tokens for visual colors"])


if __name__ == "__main__":
    unittest.main()
