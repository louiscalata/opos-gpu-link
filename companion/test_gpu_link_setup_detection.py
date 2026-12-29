"""Choosing the runtime, the model server, adb and the GPU evidence."""
import plistlib
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import gpu_link_autosetup as a
import gpu_link_phone_setup as ps


class SetupDetection(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name).resolve()
        quiet = patch("builtins.print")
        quiet.start()
        self.addCleanup(quiet.stop)

    def test_adb_already_unpacked_in_a_custom_runtime_folder_is_used(self):
        runtime = self.folder / "runtime"
        adb = runtime / "platform-tools" / a._exe("adb")
        adb.parent.mkdir(parents=True)
        adb.write_bytes(b"#!/bin/sh\n")
        with patch.object(a, "adb_candidates", return_value=[self.folder / "missing" / "adb"]), \
                patch.object(a, "running_adb_server_executable", return_value=None):
            self.assertEqual(a.ensure_adb(runtime, allow_download=False), adb)

    def test_a_server_without_a_chat_model_is_passed_over(self):
        args = a.arguments(["--data-dir", str(self.folder)])
        gpu = {"vendor": "none", "name": "CPU", "total_mb": None, "free_mb": None,
               "driver": "", "backend": "cpu", "budget_mb": 2000}
        servers = [{"url": "http://127.0.0.1:8000", "kind": "OpenAI", "models": ["nomic-embed-text"]},
                   {"url": "http://127.0.0.1:8001", "kind": "OpenAI", "models": ["qwen2.5-3b-instruct"]}]
        with patch.object(a, "detect_gpu", return_value=gpu), \
                patch.object(a, "find_existing_servers", return_value=servers):
            info = a.plan(args)
        self.assertEqual(info["runtime"]["url"], "http://127.0.0.1:8001")
        self.assertEqual(info["model"]["id"], "qwen2.5-3b-instruct")

    def test_total_vram_rising_without_a_gpu_buffer_is_not_proof(self):
        log = self.folder / "server.log"
        log.write_text("CPU model buffer size = 1500.00 MiB\n")
        server = a.LaunchedServer(SimpleNamespace(pid=9999), 18090, log)
        gpu = {"vendor": "NVIDIA", "name": "RTX 4090", "backend": "cuda"}

        def nvidia_smi(command, **_kwargs):
            per_process = "--query-compute-apps" in command[1]
            return SimpleNamespace(returncode=0, stdout=b"" if per_process else b"2000\n")

        on_gpu, _ = a.verify_gpu(server, gpu, runner=nvidia_smi, used_before=1000)
        self.assertFalse(on_gpu)

    def test_a_lane_restarted_on_the_cpu_is_not_checked_as_a_gpu_lane(self):
        args = a.arguments(["--data-dir", str(self.folder), "--no-extras"])
        info = {"gpu": {"vendor": "NVIDIA", "name": "RTX 4090", "backend": "cuda", "budget_mb": 8000},
                "runtime": {"type": "llama-server"}, "extras": [],
                "model": {"choice": "local", "path": str(self.folder / "m.gguf"), "name": "m.gguf",
                          "label": "M", "size_mb": 1000}}
        (self.folder / "m.gguf").write_bytes(b"x")
        server = a.LaunchedServer(SimpleNamespace(pid=1, poll=lambda: 0), 18090, self.folder / "s.log")
        with patch.object(a, "ensure_llama_server", return_value=self.folder / "llama-server"), \
                patch.object(a, "probe_binary", return_value=(True, "ok")), \
                patch.object(a, "list_devices", return_value=["CUDA0: RTX 4090"]), \
                patch.object(a, "vram_used_mb", return_value=1000), \
                patch.object(a, "choose_port", return_value=18090), \
                patch.object(a.Runtime, "start_guards"), \
                patch.object(a, "launch_llama_server", return_value=server), \
                patch.object(a, "wait_healthy", side_effect=[False, True]), \
                patch.object(a, "verify_gpu", return_value=(True, [])) as verify, \
                patch.object(a, "check_lane_output", return_value=(True, "")), \
                patch.dict(a.os.environ):
            runtime = a.start_runtime(args, info)
        self.assertFalse(runtime.on_gpu)
        verify.assert_not_called()

    def test_the_bundled_runtime_comes_before_one_on_path(self):
        on_path = self.folder / "bin" / "llama-server"
        on_path.parent.mkdir()
        on_path.write_bytes(b"other build")
        bundled = self.folder / "rt" / "llama-b1-ubuntu-vulkan-x64" / "llama-server"
        with patch.object(a.shutil, "which", return_value=str(on_path)), \
                patch.object(a, "ensure_bundled_llama_archives", return_value=bundled):
            chosen = a.ensure_llama_server(self.folder / "rt", {"backend": "vulkan", "vendor": "AMD"},
                                           system="Linux", machine="x86_64", allow_download=False)
        self.assertEqual(chosen, bundled)

    def test_libraries_from_another_downloaded_runtime_are_left_out(self):
        vulkan = self.folder / "llama-b8500-win-vulkan-x64"
        cuda = self.folder / "llama-b8500-win-cuda-13.5-x64"
        for folder, library in ((vulkan, "ggml-vulkan.dll"), (cuda, "cudart64_13.dll")):
            folder.mkdir()
            (folder / library).write_bytes(b"")
        dirs = a.library_dirs(vulkan / "llama-server.exe")
        self.assertIn(vulkan, dirs)
        self.assertNotIn(cuda, dirs)

    def test_libraries_at_the_top_of_the_same_runtime_are_kept(self):
        runtime = self.folder / "llama-b8500-ubuntu-cuda-12.8-x64"
        inner = runtime / "llama-b8500"
        inner.mkdir(parents=True)
        (runtime / "libcudart.so.12").write_bytes(b"")
        (inner / "libllama.so").write_bytes(b"")
        dirs = a.library_dirs(inner / "llama-server")
        self.assertIn(inner, dirs)
        self.assertIn(runtime, dirs)

    def test_the_mac_agent_set_up_from_the_phone_keeps_model_servers_in_its_job(self):
        plist = plistlib.loads(ps.mac_plist(["python3", "gpu_link_autosetup.py"], self.folder))
        self.assertEqual(plist["EnvironmentVariables"]["OPOS_GPU_LINK_JOB_GROUP"], "1")
        self.assertEqual(plist["ExitTimeOut"], 30)


if __name__ == "__main__":
    unittest.main()
