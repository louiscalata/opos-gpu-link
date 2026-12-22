import tempfile
import unittest
from pathlib import Path

from sync_facts import FORBIDDEN, STUDIO, check, check_forbidden, check_visuals, render


class SyncFactsTests(unittest.TestCase):
    def test_visuals_report_fixed_colors_and_accept_theme_tokens(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            diagram = root / "docs/diagrams/example.svg"
            page = root / "site/index.html"
            css = root / "site/assets/site.css"
            diagram.parent.mkdir(parents=True)
            css.parent.mkdir(parents=True)
            diagram.write_text('<svg fill="#fff"/>', encoding="utf-8")
            page.write_text('<svg><path stroke="red"/></svg>', encoding="utf-8")
            css.write_text(".diagram { fill: #fff; }", encoding="utf-8")
            self.assertEqual(len(list(check_visuals(root))), 3)

            diagram.write_text(
                "<svg><style>@media (prefers-color-scheme: dark) {}</style></svg>",
                encoding="utf-8",
            )
            page.write_text('<svg><path stroke="currentColor"/></svg>', encoding="utf-8")
            css.write_text(":root { --ink: #16150F; } .diagram { fill: var(--ink); }", encoding="utf-8")
            self.assertEqual(list(check_visuals(root)), [])

    def test_render_uses_fact_values(self):
        self.assertEqual(render("{model}: {hash}", {"model": "Model", "hash": "abc"}),
                         "Model: abc")

    def test_check_reports_drift_and_missing_surfaces(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            studio = root / STUDIO
            studio.parent.mkdir(parents=True)
            studio.write_text("Model v1X2", encoding="utf-8")
            release = root / "release.md"
            release.write_text("Model v1.2", encoding="utf-8")
            facts = {
                "model": {
                    "value": "Model v1.2",
                    "source": "example.md:1",
                    "checks": {
                        STUDIO.as_posix(): "{value}",
                        "FINALPASS-release-body.md": "{value}",
                        "*.html": "{value}",
                    },
                },
            }
            errors, _ = check(root, facts, release, "Model v1.2")
            self.assertEqual(len(errors), 3)
            self.assertTrue(any("expected 'Model v1.2'" in error for error in errors))
            self.assertTrue(any("missing surface" in error for error in errors))
            self.assertTrue(any("render-studio" in error for error in errors))

            studio.write_text("Model v1.2", encoding="utf-8")
            (root / "index.html").write_text("<p>Model v1.2</p>", encoding="utf-8")
            self.assertEqual(check(root, facts, release, "Model v1.2"), ([], 3))

    def test_check_allows_keep_together_wrappers_without_hiding_drift(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            studio = root / STUDIO
            studio.parent.mkdir(parents=True)
            studio.write_text("Model v1.2", encoding="utf-8")
            surface = root / "index.html"
            release = root / "release.md"
            facts = {
                "model": {
                    "value": "Model v1.2",
                    "source": "example.md:1",
                    "checks": {STUDIO.as_posix(): "{value}", "index.html": "{value}"},
                },
            }
            surface.write_text('<p>Model <span class="keep-together">v1.2</span></p>',
                               encoding="utf-8")
            self.assertEqual(check(root, facts, release, "Model v1.2"), ([], 2))

            surface.write_text('<p>Model <span class="keep-together">v1.3</span></p>',
                               encoding="utf-8")
            errors, _ = check(root, facts, release, "Model v1.2")
            self.assertEqual(len(errors), 1)
            self.assertIn("index.html: model expected 'Model v1.2'", errors[0])

    def test_check_keeps_fact_matching_strict_and_allows_unrelated_examples(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            studio = root / STUDIO
            studio.parent.mkdir(parents=True)
            studio.write_text("Model v1.2", encoding="utf-8")
            for target, body, drift in (
                ("README.md", 'Model <span class="keep-together">v1.2</span>', True),
                ("index.html", 'Model <span class="keep-together"></span>v1.2', True),
                ("example.md", 'Model v1.2\n\n```html\n<span class="keep-together">example</span>\n```', False),
            ):
                with self.subTest(target=target):
                    (root / target).write_text(body, encoding="utf-8")
                    facts = {"model": {
                        "value": "Model v1.2",
                        "source": "example.md:1",
                        "checks": {STUDIO.as_posix(): "{value}", target: "{value}"},
                    }}
                    errors, _ = check(root, facts, root / "release.md", "Model v1.2")
                    expected = [f"{target}: model expected 'Model v1.2' (example.md:1)"] if drift else []
                    self.assertEqual(errors, expected)

    def test_forbidden_copy_rejects_a_conflicting_cover_result(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            studio = root / STUDIO
            studio.parent.mkdir(parents=True)
            copy = "The cover was checked by hand only."
            studio.write_text(copy, encoding="utf-8")
            site = root / "site"
            site.mkdir()
            page = site / "compatibility.html"
            facts = {"cover": {"value": copy, "source": "test",
                               "checks": {STUDIO.as_posix(): "{value}", "site/compatibility.html": "{value}"}}}
            page.write_text(copy, encoding="utf-8")
            self.assertEqual(check(root, facts, root / "release.md", copy)[0], [])
            page.write_text("The cover passed all 10 scripted steps. " + copy, encoding="utf-8")
            self.assertTrue(any("forbidden copy" in error
                                for error in check(root, facts, root / "release.md", copy)[0]))

    def test_current_bolt_lane_and_historical_gemma_only_run_are_allowed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            readme = root / "README.md"
            release = root / "release.md"
            readme.write_text(
                "Bolt is the second computer lane. Build d2efd27 used Gemma alone.",
                encoding="utf-8",
            )
            self.assertEqual(list(check_forbidden(root, release, FORBIDDEN)), [])
            readme.write_text(
                "The second computer lane was off. Bolt is primary.",
                encoding="utf-8",
            )
            self.assertEqual(len(list(check_forbidden(root, release, FORBIDDEN))), 2)

    def test_studio_handoff_checks_replacements_without_flagging_old_copy(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            studio = root / STUDIO
            studio.parent.mkdir(parents=True)
            studio.write_text("New copy\n---\n| Unplug | Same word | Retains text |\n", encoding="utf-8")
            rules = {STUDIO.as_posix(): [r"same word"]}
            self.assertEqual(list(check_forbidden(root, root / "release.md", rules)), [])
            studio.write_text("New copy\n---\n| Unplug | Old text | Same word |\n", encoding="utf-8")
            self.assertEqual(len(list(check_forbidden(root, root / "release.md", rules))), 1)

    def test_inline_labels_must_match_standalone_diagram(self):
        from sync_facts import check_diagram_labels

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            standalone = root / "docs/diagrams/system.svg"
            standalone.parent.mkdir(parents=True)
            page = root / "site/how-it-works.html"
            page.parent.mkdir()
            svg = '<svg xmlns="http://www.w3.org/2000/svg"><text>Phone</text><text>Computer</text></svg>'
            standalone.write_text(svg, encoding="utf-8")
            for name in ("pairing", "question", "privacy"):
                standalone.with_name(f"{name}.svg").write_text(svg, encoding="utf-8")
            caption = "<figcaption>Phone and computer</figcaption>"
            page.write_text(svg * 4 + caption, encoding="utf-8")
            self.assertEqual(list(check_diagram_labels(root)), [])
            page.write_text(svg.replace(">Phone<", ">Other<") + svg * 3 + caption, encoding="utf-8")
            self.assertIn("SVG text labels differ", next(check_diagram_labels(root)))

    def test_issue_contact_link_follows_security_status(self):
        from sync_facts import ADVISORY_FORM, ISSUE_CONTACT, PUBLIC_ISSUE, SECURITY_COPY, check_security

        policy = "[security policy](SECURITY.md) for vulnerability reporting.\n"

        def populate(root, state, url, about):
            copy = SECURITY_COPY[state]
            if state == "enabled":
                prose = ("Report vulnerabilities privately through "
                         f"[GitHub security advisories]({ADVISORY_FORM}).\n")
                html = ("<p>Report vulnerabilities privately through "
                        f'<a href="{ADVISORY_FORM}">GitHub security advisories</a>.</p>\n')
            else:
                prose = copy + "\n"
                html = f"<p>{copy}</p>\n"
            (root / "SECURITY.md").write_text(prose, encoding="utf-8")
            (root / "site").mkdir(exist_ok=True)
            (root / "site/security.html").write_text(html, encoding="utf-8")
            studio = root / "docs/studio"
            studio.mkdir(parents=True, exist_ok=True)
            (studio / "gpu-link-page-draft.md").write_text(copy + "\n", encoding="utf-8")
            (root / "README.md").write_text(policy, encoding="utf-8")
            (root / "CONTRIBUTING.md").write_text(policy, encoding="utf-8")
            path = root / ISSUE_CONTACT
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(
                "blank_issues_enabled: true\n"
                "contact_links:\n"
                "  - name: Security report\n"
                f"    url: {url}\n"
                f"    about: {about}\n",
                encoding="utf-8",
            )

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cases = (
                ("disabled", PUBLIC_ISSUE, SECURITY_COPY["disabled"], True),
                ("disabled", ADVISORY_FORM, SECURITY_COPY["enabled"], False),
                ("enabled", ADVISORY_FORM, SECURITY_COPY["enabled"], True),
                ("enabled", PUBLIC_ISSUE, SECURITY_COPY["disabled"], False),
            )
            for state, url, about, accepted in cases:
                with self.subTest(state=state, accepted=accepted):
                    populate(root, state, url, about)
                    errors = list(check_security(root, state))
                    if accepted:
                        self.assertEqual(errors, [])
                    else:
                        self.assertEqual(errors, [
                            f"{ISSUE_CONTACT}: reporting instructions must match security_status={state}",
                            f"{ISSUE_CONTACT}: contact link must match security_status={state}",
                        ])
