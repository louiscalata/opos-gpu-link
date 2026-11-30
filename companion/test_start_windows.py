# SPDX-License-Identifier: Apache-2.0
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from itertools import product
from pathlib import Path

LAUNCHER = Path(__file__).with_name("start-windows.ps1")
POWERSHELLS = [path for path in map(shutil.which, ("powershell", "pwsh")) if path]


class WindowsPythonSelection(unittest.TestCase):
    @unittest.skipUnless(POWERSHELLS, "PowerShell is unavailable")
    def test_version_probe(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            launcher = root / LAUNCHER.name
            shutil.copyfile(LAUNCHER, launcher)
            wrapper = root / "python.ps1"
            wrapper.write_text(
                'if ($args[0] -eq "-B") { Write-Output "selected override"; exit 0 }\n'
                '& $env:TEST_PYTHON -c "import sys; sys.version_info = $env:TEST_VERSION; $($args[1])"\n'
                'exit $LASTEXITCODE\n'
            )
            for shell, (version, expected) in product(POWERSHELLS, [((3, 9), 1), ((3, 10), 0), ((3, 12), 0)]):
                with self.subTest(shell=shell, version=version):
                    env = dict(os.environ, OPOS_GPU_LINK_PYTHON=str(wrapper),
                               TEST_PYTHON=sys.executable, TEST_VERSION=str(version))
                    result = subprocess.run(
                        [shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(launcher)],
                        env=env, capture_output=True, text=True, timeout=60,
                    )
                    self.assertEqual(result.returncode, expected, result.stdout + result.stderr)
                    self.assertIn("OPOS_GPU_LINK_PYTHON" if expected else "selected override", result.stdout)

    @unittest.skipUnless(POWERSHELLS, "PowerShell is unavailable")
    def test_launcher_selects_python(self):
        cases = (
            (0, 0, "", 0, "selected py"),
            (1, 0, "", 0, "selected python"),
            (1, 1, "", 1, "GPU Link needs Python 3.10"),
            (0, 0, "override.ps1", 0, "selected override"),
            (0, 0, "python [local].ps1", 0, "selected override"),
            (0, 0, "missing.ps1", 1, "missing.ps1"),
            (0, 0, "unsupported.ps1", 1, "unsupported.ps1"),
        )
        for shell, (py_status, python_status, override, exit_code, message) in product(POWERSHELLS, cases):
            with self.subTest(shell=shell, message=message), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                launcher = root / LAUNCHER.name
                shutil.copyfile(LAUNCHER, launcher)
                for name, status in (("py", py_status), ("python", python_status)):
                    expected = "-3 -B" if name == "py" else "-B"
                    if os.name == "nt":
                        (root / (name + ".cmd")).write_text(
                            '@echo off\n'
                            'if "%1"=="-c" goto probe\n'
                            'if "%2"=="-c" goto probe\n'
                            f'if "%*"=="{expected} gpu_link_autosetup.py --offline" echo selected {name}\n'
                            f'exit /b {status}\n:probe\n'
                            f'if {status}==1 echo probe failed 1>&2\nexit /b {status}\n'
                        )
                    else:
                        stub = root / name
                        stub.write_text(
                            f'#!/bin/sh\ncase "$*" in "{expected} gpu_link_autosetup.py --offline") '
                            f'echo selected {name};; esac\n'
                            f'[ {status} = 1 ] && echo probe failed >&2\nexit {status}\n'
                        )
                        stub.chmod(0o755)
                (root / "override.ps1").write_text(
                    'if ($args[0] -eq "-B") { Write-Output "selected override" }\nexit 0\n'
                )
                (root / "python [local].ps1").write_text(
                    'if ($args[0] -eq "-B") { Write-Output "selected override" }\n'
                    'else { & $env:TEST_PYTHON @args }\n'
                )
                (root / "unsupported.ps1").write_text('Write-Error "override probe failed"\nexit 1\n')
                env = dict(os.environ, PATH=directory, TEST_PYTHON=sys.executable,
                           OPOS_GPU_LINK_PYTHON=str(root / override) if override else "")
                result = subprocess.run(
                    [shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(launcher)],
                    env=env, capture_output=True, text=True, timeout=60,
                )
                self.assertEqual(result.returncode, exit_code, result.stdout + result.stderr)
                if override == "unsupported.ps1":
                    self.assertIn("override probe failed", result.stdout)
                else:
                    self.assertNotIn("probe failed", result.stdout + result.stderr)
                self.assertIn(message, result.stdout)
                if override and exit_code:
                    self.assertIn("OPOS_GPU_LINK_PYTHON", result.stdout)
