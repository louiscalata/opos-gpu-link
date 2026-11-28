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
        source = """
import runpy
import sys

sys.path.insert(0, 'companion')
name = sys.argv[1]
sys.argv = ['gpu_link_autosetup', '--help']
for _ in range(2):
    try:
        runpy.run_module(name, run_name='__main__')
    except SystemExit as error:
        assert error.code == 0, error.code
    else:
        raise AssertionError('expected --help to exit')
"""
        for name in ("gpu_link_autosetup", "companion.gpu_link_autosetup"):
            with self.subTest(name=name):
                self.assertEqual(self.run_python(source, name).count("usage:"), 2)

    def test_exec_help_without_spec_exits_successfully(self):
        output = self.run_python(
            """
import sys
from pathlib import Path

path = Path('companion/gpu_link_autosetup.py').resolve()
sys.argv = [str(path), '--help']
exec(compile(path.read_bytes(), str(path), 'exec'), {
    '__name__': '__main__',
    '__file__': str(path),
})
raise AssertionError('expected --help to exit')
"""
        )
        self.assertIn("usage:", output)

    def test_file_loaded_launcher_uses_its_own_patches(self):
        self.run_python(
            """
import importlib.util
import sys
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, 'companion')
import gpu_link_autosetup as canonical

spec = importlib.util.spec_from_file_location(
    'setup_fixture', 'companion/gpu_link_autosetup.py'
)
fixture = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fixture)
with (
    patch.object(canonical, 'run', return_value=37),
    patch.object(fixture, 'run', return_value=42) as run,
    patch.object(fixture, 'data_dir', return_value=Path('fixture-data')),
):
    assert fixture.main([]) == 42
    run.assert_called_once()
    assert run.call_args.args[0].data_dir == Path('fixture-data')
    assert canonical.main([]) == 37
"""
        )
