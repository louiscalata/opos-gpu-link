import tempfile
import unittest
from pathlib import Path

from sync_facts import STUDIO, check, render


class SyncFactsTests(unittest.TestCase):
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
