# SPDX-License-Identifier: Apache-2.0
import hashlib
import io
import os
import shutil
import subprocess
import tempfile
import unittest
import zipfile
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


class SetupSelection(unittest.TestCase):
    def test_windows_system32_nvidia_smi_keeps_cuda_archives(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            src = phone_folder(root, "Windows")
            for name in (
                "llama-b12682-bin-win-cuda-13.5-x64.zip",
                "cudart-llama-bin-win-cuda-13.5-x64.zip",
                "llama-b12682-bin-win-vulkan-x64.zip",
            ):
                (src / "runtime" / name).write_bytes(b"x")
            system_root = root / "Windows"
            (system_root / "System32").mkdir(parents=True)
            (system_root / "System32" / "nvidia-smi.exe").write_bytes(b"smi")
            real_which = shutil.which

            def which(name, *args, **kwargs):
                if name == "nvidia-smi":
                    return None
                return real_which(name, *args, **kwargs)

            with mock.patch("platform.system", return_value="Windows"), \
                    mock.patch("platform.machine", return_value="AMD64"), \
                    mock.patch.object(s.Path, "home", return_value=root / "home"), \
                    mock.patch.dict(os.environ, {"APPDATA": str(root / "appdata"), "SystemRoot": str(system_root)}), \
                    mock.patch.object(s.shutil, "which", side_effect=which), \
                    mock.patch("builtins.print") as shown:
                code = s.main(["--dry-run", "--source", str(src), "--dest", str(root / "dest")])
            output = " ".join(str(call.args[0]) for call in shown.call_args_list)
        self.assertEqual(code, 0)
        self.assertIn("NVIDIA driver found", output)
        self.assertIn("cudart-llama-bin-win-cuda-13.5-x64.zip", output)
        self.assertIn("llama-b12682-bin-win-cuda-13.5-x64.zip", output)

    def test_missing_runtime_directory_uses_the_tools_message(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            src = root / "phone"
            (src / "models").mkdir(parents=True)
            (src / "companion").mkdir()
            with mock.patch("platform.system", return_value="Linux"), \
                    mock.patch("platform.machine", return_value="x86_64"), \
                    mock.patch.object(s.Path, "home", return_value=root / "home"), \
                    mock.patch("builtins.print") as shown:
                code = s.main(["--source", str(src), "--dest", str(root / "dest")])
            output = " ".join(str(call.args[0]) for call in shown.call_args_list)
            self.assertEqual(code, 2)
            self.assertIn("platform-tools-linux.zip is missing", output)
            self.assertFalse((root / "dest").exists())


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


def phone_folder(root: Path, system: str) -> Path:
    src = root / "OPOS-GPU-Link"
    (src / "runtime").mkdir(parents=True)
    (src / "models").mkdir()
    (src / "companion").mkdir()
    adb = "adb.exe" if system == "Windows" else "adb"
    with zipfile.ZipFile(src / "runtime" / f"platform-tools-{s.OS_TAG[system]}.zip", "w") as z:
        z.writestr(f"platform-tools/{adb}", b"adb")
    return src


def pinned_to(src: Path, system: str):
    """Pin the fixture's platform-tools zip, as the released one is pinned."""
    archive = src / "runtime" / f"platform-tools-{s.OS_TAG[system]}.zip"
    pin = {"sha256": hashlib.sha256(archive.read_bytes()).hexdigest()}
    return mock.patch.dict(s.pins.PLATFORM_TOOLS, {s.OS_TAG[system]: pin})


class PlatformToolsPin(unittest.TestCase):
    def test_a_zip_that_does_not_match_the_pin_is_not_unpacked(self):
        with tempfile.TemporaryDirectory() as d:
            src = phone_folder(Path(d), "Linux")
            target = Path(d) / "unpacked"
            with self.assertRaises(RuntimeError):
                s.extract_platform_tools(src / "runtime" / "platform-tools-linux.zip", target, "Linux")
            self.assertFalse(target.exists())

    def test_a_pinned_zip_is_unpacked(self):
        with tempfile.TemporaryDirectory() as d:
            src = phone_folder(Path(d), "Linux")
            target = Path(d) / "unpacked"
            with pinned_to(src, "Linux"):
                s.extract_platform_tools(src / "runtime" / "platform-tools-linux.zip", target, "Linux")
            self.assertEqual((target / "platform-tools" / "adb").read_bytes(), b"adb")


class WindowsStartupEntry(unittest.TestCase):
    def test_empty_appdata_falls_back_to_the_home_folder(self):
        home = Path("/h")
        self.assertEqual(s.startup_entry(home, {"APPDATA": ""}), s.startup_entry(home, {}))
        self.assertEqual(s.startup_entry(home, {"APPDATA": "C:/R"}).parents[5], Path("C:/R"))
        self.assertEqual(s.startup_entry(home, {}).parents[5], home / "AppData" / "Roaming")

    def test_startup_file_has_only_crlf_line_endings(self):
        def windows_open(path, mode="r", *args, newline=None, **kwargs):  # default newline handling on Windows turns each \n into \r\n
            return io.TextIOWrapper(io.FileIO(path, "w"), encoding="ascii",
                                    newline="\r\n" if newline is None else newline, write_through=True)

        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            with mock.patch.dict(os.environ, {"APPDATA": str(root / "appdata")}), \
                    mock.patch.object(s.subprocess, "Popen"), \
                    mock.patch.object(s.Path, "open", windows_open):
                s.install_autostart("Windows", root / "home", root / "dest", ["py", "run.py"], False)
            data = next((root / "appdata").rglob("OPOS GPU Link.cmd")).read_bytes()
        self.assertNotIn(b"\r\r", data)
        self.assertEqual(data, b'@echo off\r\nstart "OPOS GPU Link" /min py run.py\r\n')


class AutostartFailure(unittest.TestCase):
    @staticmethod
    def completed(code, err=""):
        return subprocess.CompletedProcess([], code, "", err)

    def test_linux_reports_a_failed_systemctl_start(self):
        with tempfile.TemporaryDirectory() as d, \
                mock.patch.object(s.shutil, "which", return_value="/usr/bin/systemctl"), \
                mock.patch.object(s, "run", side_effect=lambda cmd, **kw: self.completed(
                    1 if cmd[2] == "restart" else 0, "no bus")):
            ok, message = s.install_autostart("Linux", Path(d), Path(d, "dest"), ["py"], False)
        self.assertFalse(ok)
        self.assertIn("failed: no bus", message)

    def test_linux_reports_a_failed_systemctl_enable(self):
        with tempfile.TemporaryDirectory() as d, \
                mock.patch.object(s.shutil, "which", return_value="/usr/bin/systemctl"), \
                mock.patch.object(s, "run", side_effect=lambda cmd, **kw: self.completed(
                    1 if cmd[2] == "enable" else 0, "no unit")):
            ok, message = s.install_autostart("Linux", Path(d), Path(d, "dest"), ["py"], False)
        self.assertFalse(ok)
        self.assertIn("failed: no unit", message)

    def test_linux_reports_success(self):
        with tempfile.TemporaryDirectory() as d, \
                mock.patch.object(s.shutil, "which", return_value="/usr/bin/systemctl"), \
                mock.patch.object(s, "run", return_value=self.completed(0)):
            ok, message = s.install_autostart("Linux", Path(d), Path(d, "dest"), ["py"], False)
        self.assertTrue(ok)
        self.assertIn("started", message)

    def test_mac_reports_a_failed_launchctl_bootstrap(self):
        with tempfile.TemporaryDirectory() as d, \
                mock.patch.object(s.os, "getuid", create=True, return_value=501), \
                mock.patch.object(s, "run", side_effect=lambda cmd, **kw: self.completed(
                    1 if cmd[1] in ("list", "bootstrap") else 0, "denied")):
            ok, message = s.install_autostart("Darwin", Path(d), Path(d, "dest"), ["py"], False)
        self.assertFalse(ok)
        self.assertIn("failed: denied", message)

    def run_main(self, autostart):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            src = phone_folder(root, "Linux")
            with pinned_to(src, "Linux"), mock.patch("platform.system", return_value="Linux"), \
                    mock.patch.object(s.Path, "home", return_value=root / "home"), \
                    mock.patch.object(s, "install_autostart", return_value=autostart), \
                    mock.patch("builtins.print") as shown:
                code = s.main(["--source", str(src), "--dest", str(root / "dest")])
        return code, " ".join(str(call.args[0]) for call in shown.call_args_list)

    def test_main_fails_and_does_not_say_done_when_autostart_fails(self):
        code, output = self.run_main((False, "systemd user unit x failed: no bus"))
        self.assertEqual(code, 1)
        self.assertIn("failed: no bus", output)
        self.assertNotIn("done", output)

    def test_main_says_done_when_autostart_works(self):
        code, output = self.run_main((True, "systemd user unit x started"))
        self.assertEqual(code, 0)
        self.assertIn("done", output)


class Foreground(unittest.TestCase):
    def run_main(self, system: str, call_code: int = 0):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            src = phone_folder(root, system)
            with pinned_to(src, system), mock.patch("platform.system", return_value=system), \
                    mock.patch.object(s.Path, "home", return_value=root / "home"), \
                    mock.patch.dict(os.environ, {"APPDATA": str(root / "appdata")}), \
                    mock.patch.object(s.subprocess, "Popen"), \
                    mock.patch.object(s.subprocess, "call", return_value=call_code) as call, \
                    mock.patch.object(s.os, "execv") as execv, \
                    mock.patch("builtins.print"):
                code = s.main(["--foreground", "--source", str(src), "--dest", str(root / "dest")])
        return code, call, execv

    def test_windows_runs_the_companion_as_a_child_and_returns_its_exit_code(self):
        code, call, execv = self.run_main("Windows", 3)
        self.assertEqual(code, 3)
        call.assert_called_once()
        self.assertIn("gpu_link_autosetup.py", " ".join(call.call_args.args[0]))
        execv.assert_not_called()

    def test_linux_replaces_this_process(self):
        _, call, execv = self.run_main("Linux")
        execv.assert_called_once()
        call.assert_not_called()


@unittest.skipIf(os.name == "nt", "the shell launcher runs on Linux")
class LinuxLauncher(unittest.TestCase):
    SCRIPT = Path(__file__).resolve().parent.parent / "phone-folder" / "start-linux.sh"

    @staticmethod
    def shim(path: Path, version_ok: bool):
        path.write_text("#!/bin/sh\n"
                        f'if [ "$1" = "-c" ]; then exit {0 if version_ok else 1}; fi\n'
                        f'echo "ran {path.name} $*"\n')
        path.chmod(0o755)

    def launch(self, **pythons):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "bin").mkdir()
            (root / "phone").mkdir()
            script = root / "phone" / "start-linux.sh"
            script.write_text(self.SCRIPT.read_text())
            (root / "bin" / "dirname").symlink_to(shutil.which("dirname"))
            for name, version_ok in pythons.items():
                self.shim(root / "bin" / name, version_ok)
            return subprocess.run(["/bin/sh", str(script), "--dry-run"], capture_output=True, text=True,
                                  env={"PATH": str(root / "bin")})

    def test_skips_an_interpreter_older_than_3_10(self):
        done = self.launch(python3=False, **{"python3.12": True})
        self.assertEqual(done.returncode, 0)
        self.assertIn("ran python3.12 -B companion/gpu_link_phone_setup.py --dry-run", done.stdout)
        self.assertNotIn("ran python3 ", done.stdout)

    def test_reports_when_only_old_interpreters_exist(self):
        done = self.launch(python3=False)
        self.assertEqual(done.returncode, 1)
        self.assertIn("Python 3.10 or newer", done.stdout)
        self.assertNotIn("ran", done.stdout)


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
