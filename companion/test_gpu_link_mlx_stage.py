"""Local MLX deployment staging and LaunchAgent paths."""

import json
import os
import plistlib
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest.mock import patch

import gpu_link_login_agent as login
from gpu_link_mlx_stage import stage_mlx_runtime, staged_paths


class MlxStageTests(unittest.TestCase):
    def test_staged_runtime_and_login_agent_use_deployment_paths(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source_venv = root / "source-venv"
            python = source_venv / "bin" / "python"
            python.parent.mkdir(parents=True)
            python.write_text("#!/bin/sh\nexit 0\n")
            python.chmod(0o755)
            (source_venv / "pyvenv.cfg").write_text("home = /usr/bin\n")
            source_model = root / "Bolt-MLX"
            source_model.mkdir()
            (source_model / "config.json").write_text("{}\n")
            companion = root / "deployment" / "companion"
            companion.mkdir(parents=True)
            runtime_dir = companion / "runtime"
            staged_python, staged_model = stage_mlx_runtime(python, source_model, runtime_dir)
            self.assertEqual(staged_paths(runtime_dir), (staged_python, staged_model))
            self.assertEqual((staged_model / "config.json").read_text(), "{}\n")
            self.assertEqual(os.path.commonpath([staged_python, companion]), str(companion))
            output = StringIO()
            with patch.object(login, "HERE", companion), redirect_stdout(output):
                self.assertEqual(login.main(["print", "--backend", "mlx"]), 0)
            arguments = plistlib.loads(output.getvalue().encode())["ProgramArguments"]
            self.assertEqual(arguments[arguments.index("--mlx-python") + 1], str(staged_python))
            self.assertEqual(arguments[arguments.index("--mlx-model") + 1], str(staged_model))
            self.assertEqual(arguments[arguments.index("--backend") + 1], "mlx")
            with self.assertRaises(ValueError):
                stage_mlx_runtime(python, source_model, runtime_dir)
            (source_model / "config.json").write_text('{"updated": true}\n')
            stage_mlx_runtime(python, source_model, runtime_dir, replace=True)
            self.assertEqual((staged_model / "config.json").read_text(), '{"updated": true}\n')

    def test_snapshot_links_are_carried_as_model_files(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            venv = root / "venv"
            python = venv / "bin" / "python"
            python.parent.mkdir(parents=True)
            python.write_text("#!/bin/sh\nexit 0\n")
            python.chmod(0o755)
            (venv / "pyvenv.cfg").write_text("home = /usr/bin\n")
            cache = root / "cache"
            (cache / "blobs").mkdir(parents=True)
            (cache / "blobs" / "config.json").write_text("{}\n")
            model = cache / "snapshots" / "revision"
            model.mkdir(parents=True)
            (model / "config.json").symlink_to("../../blobs/config.json")
            _, copied = stage_mlx_runtime(python, model, root / "deployment" / "runtime")
            self.assertFalse((copied / "config.json").is_symlink())
            self.assertEqual((copied / "config.json").read_text(), "{}\n")

    def test_directory_symlink_cannot_hide_a_link_outside_the_cache(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            venv = root / "venv"
            python = venv / "bin" / "python"
            python.parent.mkdir(parents=True)
            python.write_text("#!/bin/sh\nexit 0\n")
            python.chmod(0o755)
            (venv / "pyvenv.cfg").write_text("home = /usr/bin\n")
            cache = root / "cache"
            blobs = cache / "blobs"
            blobs.mkdir(parents=True)
            outside = root / "secret.txt"
            outside.write_bytes(b"secret-bytes")
            (blobs / "evil").symlink_to(outside)
            model = cache / "snapshots" / "revision"
            model.mkdir(parents=True)
            (model / "extra").symlink_to(blobs)
            runtime = root / "deployment" / "runtime"
            with self.assertRaisesRegex(ValueError, "outside its model cache"):
                stage_mlx_runtime(python, model, runtime)
            if runtime.exists():
                leaked = [path for path in runtime.rglob("*") if path.is_file() and path.read_bytes() == b"secret-bytes"]
                self.assertEqual(leaked, [])

    def test_manifest_cannot_escape_runtime_tree(self):
        with tempfile.TemporaryDirectory() as temp:
            runtime = Path(temp)
            (runtime / "mlx-runtime.json").write_text(json.dumps({"python": "../../bin/python",
                                                                  "model": "mlx-models/model"}))
            self.assertIsNone(staged_paths(runtime))


if __name__ == "__main__":
    unittest.main()
