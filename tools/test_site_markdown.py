import tempfile
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from site_markdown import REPOSITORY_BLOB_PREFIX, repository_link_error


class RepositoryLinkTests(unittest.TestCase):
    def test_existing_markdown_file_requires_a_real_heading(self):
        with tempfile.TemporaryDirectory() as directory:
            repo = Path(directory)
            path = repo / "SETUP.md"
            path.write_text("# Setup\n\n## Unplugging and troubleshooting\n\n"
                            "```markdown\n## Fake heading\n```\n", encoding="utf-8")
            base = "https://github.com" + REPOSITORY_BLOB_PREFIX + "SETUP.md"
            self.assertIsNone(repository_link_error(repo, urlsplit(base + "#unplugging-and-troubleshooting")))
            self.assertEqual(repository_link_error(repo, urlsplit(base + "#fake-heading")),
                             "missing repository fragment")
