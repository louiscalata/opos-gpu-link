# SPDX-License-Identifier: Apache-2.0
"""Launcher binding and CLI help tests using fresh Python interpreters."""

import subprocess
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


class SetupEntrypointTests(unittest.TestCase):
    def run_python(self, source, *args):
        result = subprocess.run(
            [sys.executable, "-B", "-W", "error", "-c", source, *args],
            cwd=ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        return result.stdout

    def test_each_import_uses_its_own_launcher_patches(self):
        source = """
import importlib
import sys
from unittest.mock import patch

sys.path.insert(0, 'companion')
first, second = (importlib.import_module(name) for name in sys.argv[1:])
with patch.object(first, 'run', return_value=42), patch.object(second, 'run', return_value=37):
    assert first.main([]) == 42
    assert second.main([]) == 37
"""
        names = ("gpu_link_autosetup", "companion.gpu_link_autosetup")
        for order in (names, names[::-1]):
            with self.subTest(order=order):
                self.run_python(source, *order)

    def test_runpy_help_exits_successfully(self):
        output = self.run_python(
            """
import runpy
import sys

sys.path.insert(0, 'companion')
sys.argv = ['gpu_link_autosetup', '--help']
runpy.run_module('gpu_link_autosetup', run_name='__main__')
raise AssertionError('expected --help to exit')
"""
        )
        self.assertIn("usage:", output)
