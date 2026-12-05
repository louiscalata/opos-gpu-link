"""Behavioral mutations for the static site's palette checker."""
import importlib.util
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

SITE = Path(__file__).resolve().parents[1] / "site"
spec = importlib.util.spec_from_file_location("site_checker", SITE / "check.py")
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)


class PaletteTests(unittest.TestCase):
    def setUp(self):
        checker.errors.clear()
        self.css = (SITE / "assets/tokens.css").read_text()

    def test_current_palettes(self):
        self.assertEqual(set(checker.check_contrast(self.css)), {"light", "dark", "system light", "print"})
        self.assertEqual(checker.errors, [])

    def test_duplicate_colors_in_print(self):
        for color in ("#f2f1ec", "#ffffff"):
            with self.subTest(color=color):
                checker.errors.clear()
                checker.check_contrast(self.css + f"\n@media print {{ .masthead {{ color: {color}; }} }}")
                self.assertIn(f"tokens.css: duplicate source color {color.upper()}", checker.errors)

    def test_missing_selectors(self):
        for selector in ('.palette-light, ', '.palette-dark, ', ':root, ',
                         ', :root[data-theme="light"]', ', :root[data-theme="dark"]'):
            with self.subTest(selector=selector):
                checker.errors.clear()
                checker.check_contrast(self.css.replace(selector, '', 1))
                self.assertTrue(checker.errors)

    def test_media_context(self):
        for media in ('@media (prefers-color-scheme: light)', '@media print'):
            for replacement in ('@media screen', ''):
                with self.subTest(media=media, replacement=replacement):
                    checker.errors.clear()
                    start = self.css.index(media)
                    opening = self.css.index('{', start)
                    end, depth = opening + 1, 1
                    while depth:
                        depth += (self.css[end] == '{') - (self.css[end] == '}')
                        end += 1
                    body = self.css[opening + 1:end - 1]
                    mutated = (self.css[:start] + (replacement + '{' + body + '}' if replacement else body)
                               + self.css[end:])
                    checker.check_contrast(mutated)
                    self.assertTrue(checker.errors)

    def test_svg_allowlist_is_limited_to_logo_paths(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(checker, 'ROOT', Path(directory).resolve()):
            root = checker.ROOT
            (root / 'assets').mkdir()
            for name in ('favicon.svg', 'wordmark.svg'):
                (root / 'assets' / name).write_text('<svg fill="#123456"/>')
            checker.check_palette_mirrors({}, {})
            self.assertEqual(checker.errors, [])
            (root / 'assets/other.svg').write_text('<svg fill="#123456"/>')
            checker.check_palette_mirrors({}, {})
            self.assertTrue(any('other.svg' in error for error in checker.errors))

    def test_main_checks_both_stylesheets(self):
        original = Path.read_text
        for filename in ('site.css', 'tokens.css'):
            with self.subTest(filename=filename):
                checker.errors.clear()

                def mutated_read(path, *args, filename=filename, **kwargs):
                    content = original(path, *args, **kwargs)
                    if path == SITE / 'assets' / filename:
                        content += '\nx { background: url("missing-palette-resource.bin"); }'
                    return content

                with patch.object(Path, 'read_text', mutated_read), patch('builtins.print'):
                    self.assertEqual(checker.main(), 1)
                self.assertTrue(any(filename + ": missing target" in error for error in checker.errors))

    def test_resources_in_each_stylesheet_resolve_from_its_directory(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(checker, 'ROOT', Path(directory).resolve()):
            root = checker.ROOT
            for relative in ('assets/site.css', 'assets/tokens.css', 'nested/theme/tokens.css'):
                with self.subTest(path=relative):
                    checker.errors.clear()
                    path = root / relative
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text('x { background: url("resource.bin"); }')
                    asset = path.parent / 'resource.bin'
                    asset.write_bytes(b'asset')
                    self.assertEqual(checker.check_css_resources(path, {}), 5)
                    self.assertEqual(checker.errors, [])
                    asset.unlink()
                    checker.check_css_resources(path, {})
                    self.assertTrue(any('missing target' in error for error in checker.errors))
