"""Check the managed companion entry points with macOS system Python."""

import subprocess
import unittest
from pathlib import Path

COMPANION = Path(__file__).resolve().parent
SYSTEM_PYTHON = Path("/usr/bin/python3")
MODULES = (
    "gpu_link_login_agent",
    "gpu_link_autosetup",
    "build_bundle",
    "gpu_link_mlx_stage",
    "gpu_link_backend",
    "gpu_link_paths",
    "gpu_link_pins",
    "gpu_link_discover",
    "gpu_link_network_discovery",
    "gpu_link_health",
    "gpu_link_guard",
    "gpu_link_e2e",
    "gpu_link_salad",
    "opos_gpu_link",
    "gpu_link_worker",
    "gpu_link_gen",
    "gpu_link_validate",
    "opos.gpu_link_proto",
)


class SystemPythonImports(unittest.TestCase):
    def test_companion_entry_points_and_imports(self):
        if not SYSTEM_PYTHON.is_file():
            self.skipTest("/usr/bin/python3 is unavailable")
        script = "import importlib\nfor name in " + repr(MODULES) + ":\n    importlib.import_module(name)\n"
        result = subprocess.run(
            [str(SYSTEM_PYTHON), "-B", "-c", script],
            cwd=COMPANION, capture_output=True, text=True, timeout=15,
        )
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
