"""Behavioral checks for the privacy page contact link."""

import importlib.util
import unittest
from pathlib import Path
from unittest.mock import patch

SITE = Path(__file__).resolve().parents[1] / "site"
spec = importlib.util.spec_from_file_location("site_checker_contact", SITE / "check.py")
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)


class ContactTests(unittest.TestCase):
    def setUp(self):
        checker.errors.clear()
        self.path = SITE / "privacy.html"
        self.content = self.path.read_bytes()

    def parse(self, content):
        original = Path.read_bytes

        def read_bytes(path):
            return content if path == self.path else original(path)

        with patch.object(Path, "read_bytes", read_bytes):
            checker.Page(self.path).parse()

    def test_contact_link_present(self):
        self.parse(self.content)
        self.assertEqual(checker.errors, [])

    def test_missing_contact_link_fails(self):
        self.parse(self.content.replace(b"mailto:josephlouiscalata@gmail.com", b"privacy.html"))
        self.assertTrue(any("missing developer email link" in error for error in checker.errors))

    def test_contact_link_outside_section_fails(self):
        link = b'<a href="mailto:josephlouiscalata@gmail.com">josephlouiscalata@gmail.com</a>'
        self.parse(self.content.replace(link, b"josephlouiscalata@gmail.com") + link)
        self.assertTrue(any("missing developer email link" in error for error in checker.errors))


if __name__ == "__main__":
    unittest.main()
