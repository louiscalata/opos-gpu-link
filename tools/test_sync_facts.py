import tempfile
import unittest
from pathlib import Path

from sync_facts import STUDIO, check, check_visuals, render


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
