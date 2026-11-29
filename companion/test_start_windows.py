import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

LAUNCHER = Path(__file__).with_name("start-windows.ps1")
POWERSHELL = shutil.which("pwsh") or shutil.which("powershell")


class WindowsPythonSelection(unittest.TestCase):
    def test_version_probe(self):
        probe = re.search(r'-c "(import sys; [^"]+)"', LAUNCHER.read_text()).group(1)
        for version, expected in [((3, 9), 1), ((3, 10), 0), ((3, 12), 0)]:
            with self.subTest(version=version):
                result = subprocess.run([sys.executable, "-c", f"import sys; sys.version_info = {version}; {probe}"])
                self.assertEqual(result.returncode, expected)

    @unittest.skipUnless(POWERSHELL, "PowerShell is unavailable")
    def test_failed_candidates_fall_through_or_show_install_message(self):
        for python_status in (0, 1):
            with self.subTest(python_status=python_status), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                launcher = root / LAUNCHER.name
                shutil.copyfile(LAUNCHER, launcher)
                for name, status in (("py", 1), ("python", python_status)):
                    if os.name == "nt":
                        stub = root / (name + ".cmd")
                        stub.write_text(f"@echo off\nif %1==-B echo selected\n"
                                        f"if %1==-c if {status}==1 echo probe failed 1>&2\nexit /b {status}\n")
                    else:
                        stub = root / name
                        stub.write_text(f'#!/bin/sh\n[ "$1" = -B ] && echo selected\n'
                                        f'[ {status} = 1 ] && echo probe failed >&2\nexit {status}\n')
                        stub.chmod(0o755)
                env = dict(os.environ, PATH=os.pathsep.join((directory, os.defpath)))
                env.pop("OPOS_GPU_LINK_PYTHON", None)
                result = subprocess.run(
                    [POWERSHELL, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(launcher)],
                    env=env, capture_output=True, text=True, timeout=15,
                )
                self.assertEqual(result.returncode, python_status, result.stdout + result.stderr)
                self.assertNotIn("probe failed", result.stdout + result.stderr)
                self.assertIn("selected" if python_status == 0 else "GPU Link needs Python 3.10", result.stdout)
