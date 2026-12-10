# SPDX-License-Identifier: Apache-2.0
import hashlib
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import gpu_link_autosetup as a
import gpu_link_phone_setup as s
from gpu_link_backend import LlamaCppBackend

NAMES = [
    "cudart-llama-b12682-bin-ubuntu-cuda-12.8-x64.tar.gz", "llama-b12682-bin-ubuntu-cuda-12.8-x64.tar.gz",
    "llama-b12682-bin-ubuntu-x64.tar.gz", "llama-b12682-bin-ubuntu-vulkan-x64.tar.gz",
    "llama-b12682-bin-macos-arm64.tar.gz", "llama-b12682-bin-macos-x64.tar.gz",
    "llama-b12682-bin-win-cuda-13.5-x64.zip", "cudart-llama-bin-win-cuda-13.5-x64.zip",
    "llama-b12682-bin-win-vulkan-x64.zip", "llama-b12682-bin-win-cpu-x64.zip",
    "platform-tools-linux.zip", "platform-tools-darwin.zip", "platform-tools-windows.zip",
]


class RuntimeArchives(unittest.TestCase):
    def test_linux_nvidia_gets_cuda_vulkan_cpu(self):
        got = s.runtime_archives(NAMES, "Linux", "x86_64", True)
        self.assertEqual(len(got), 4)
        self.assertTrue(all("ubuntu" in n for n in got))

    def test_linux_without_nvidia_skips_cuda(self):
        got = s.runtime_archives(NAMES, "Linux", "x86_64", False)
        self.assertEqual(got, ["llama-b12682-bin-ubuntu-vulkan-x64.tar.gz", "llama-b12682-bin-ubuntu-x64.tar.gz"])

    def test_mac_arm_gets_only_arm(self):
        self.assertEqual(s.runtime_archives(NAMES, "Darwin", "arm64", False), ["llama-b12682-bin-macos-arm64.tar.gz"])

    def test_windows_nvidia_gets_cudart(self):
        got = s.runtime_archives(NAMES, "Windows", "AMD64", True)
        self.assertIn("cudart-llama-bin-win-cuda-13.5-x64.zip", got)
        self.assertNotIn("platform-tools-windows.zip", got)


class Models(unittest.TestCase):
    def test_nvidia_model_preferred_over_bigger_other(self):
        with tempfile.TemporaryDirectory() as d:
            big = Path(d, "gemma-3-12b.gguf")
            big.write_bytes(b"x" * 300)
            nv = Path(d, "nvidia_Llama-3.1-Nemotron-Nano-4B-v1.1-Q4_0.gguf")
            nv.write_bytes(b"x" * 100)
            self.assertEqual(s.pick_model([big, nv]), nv)
        self.assertIsNone(s.pick_model([]))


class Autostart(unittest.TestCase):
    def test_unit_restarts_and_runs_offline(self):
        cmd = s.companion_command("/usr/bin/python3", Path("/home/u/.local/share/opos-gpu-link"), "Linux", None)
        unit = s.systemd_unit(cmd)
        self.assertIn("Restart=always", unit)
        self.assertIn("--offline", unit)
        self.assertIn("WantedBy=default.target", unit)

    def test_install_dirs(self):
        home = Path("/h")
        self.assertEqual(s.install_dir("Linux", home, {}), Path("/h/.local/share/opos-gpu-link"))
        self.assertEqual(s.install_dir("Darwin", home, {}).name, "OPOS GPU Link")
        self.assertEqual(s.install_dir("Windows", home, {"LOCALAPPDATA": "C:/L"}), Path("C:/L/OPOS GPU Link"))


class OfflineStaged(unittest.TestCase):
    def test_download_uses_staged_file_offline(self):
        with tempfile.TemporaryDirectory() as d:
            f = Path(d, "x.zip")
            f.write_bytes(b"phone")
            sha = hashlib.sha256(b"phone").hexdigest()
            with mock.patch.dict(os.environ, {a.OFFLINE_ENV: "1"}):
                self.assertEqual(a.download("https://example.invalid/x.zip", f, "x", sha), f)
                with self.assertRaises(RuntimeError):
                    a.download("https://example.invalid/y.zip", Path(d, "y.zip"), "y", sha)


class NemotronTemplate(unittest.TestCase):
    def test_llama31_nemotron_uses_builtin_template(self):
        cmd = LlamaCppBackend.command("llama-server", "/m/nvidia_Llama-3.1-Nemotron-Nano-4B-v1.1-Q4_0.gguf", 1,
                                      "/k", "a", "cuda")
        self.assertIn("llama3", cmd)
        self.assertNotIn("--jinja", cmd)
        other = LlamaCppBackend.command("llama-server", "/m/Nemotron-3.5-Bolt-E4B-Q4_K_M.gguf", 1, "/k", "a", "cuda")
        self.assertIn("--jinja", other)


if __name__ == "__main__":
    unittest.main()
