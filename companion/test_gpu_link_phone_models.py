import hashlib
import json
import os
import shlex
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import gpu_link_autosetup as a
import gpu_link_phone_models as pm

MB = 1048576
NV = "nemotron-nano-9b.gguf"
NV_BIG = "NVIDIA-Nemotron-70b.gguf"
OTHER = "qwen3-4b.gguf"


def done(out="", code=0):
    return subprocess.CompletedProcess([], code, stdout=out, stderr="")


def fake(termux="", sdcard="", code_termux=0, hashes=None, pulled=None, calls=None):
    """Runner that answers listing, hashing and copy commands."""
    def run(cmd, **kw):
        if calls is not None:
            calls.append(cmd)
        text = " ".join(cmd)
        if "sha256sum" in text:
            return done((hashes or "0" * 64) + "  file\n")
        if "pull" in cmd:
            Path(cmd[-1]).write_bytes(pulled)
            return done()
        if "exec-out" in cmd:
            kw["stdout"].write(pulled)
            return done()
        if "run-as" in cmd:
            return done(termux, code_termux)
        return done(sdcard)
    return run


class ListTests(unittest.TestCase):
    def test_parse_both_sources_and_ignore_junk(self):
        runner = fake(f"100 {NV}\nrun-as: error\n5 notes.txt\n", f"200 /sdcard/OPOS-GPU-Link/models/{OTHER.upper().replace('GGUF', 'GGUF')}\n")
        got = pm.list_phone_models("adb", "S", runner, nvidia_only=False)
        self.assertEqual({(m.name, m.source) for m in got}, {(NV, "termux"), (OTHER.upper(), "sdcard")})
        termux = next(m for m in got if m.source == "termux")
        self.assertEqual(termux.phone_path, f"files/home/models/{NV}")
        self.assertEqual(termux.maker, "NVIDIA")

    def test_run_as_failure_means_no_files(self):
        runner = fake("run-as: package not debuggable", "", code_termux=1)
        self.assertEqual(pm.list_phone_models("adb", "S", runner, nvidia_only=False), [])

    def test_nvidia_filter_and_sort(self):
        runner = fake(f"10 {NV}\n900 {OTHER}\n", f"50 /sdcard/OPOS-GPU-Link/models/{NV_BIG}\n")
        self.assertEqual([m.name for m in pm.list_phone_models("adb", "S", runner)], [NV_BIG, NV])
        names = [m.name for m in pm.list_phone_models("adb", "S", runner, nvidia_only=False)]
        self.assertEqual(names, [NV_BIG, NV, OTHER])

    def test_listing_script_matches_any_case_and_guards_dash_names(self):
        calls = []
        pm.list_phone_models("adb", "S", fake(calls=calls))
        scripts = [shlex.split(c[-1])[0] for c in calls]
        self.assertEqual(len(scripts), 2)
        for script in scripts:
            self.assertIn("*.[gG][gG][uU][fF]", script)
            self.assertIn("stat -L -c '%s %n' --", script)
            self.assertTrue(script.endswith("true"))

    @unittest.skipIf(os.name == "nt", "needs a POSIX shell and symlinks")
    def test_listing_script_reports_symlink_target_size(self):
        stub = ("#!/bin/sh\nfor f; do :; done\n"
                'if [ "$1" = "-L" ] || [ ! -L "$f" ]; then size=$(wc -c < "$f" | tr -d " ")\n'
                'else size=$(readlink "$f" | wc -c | tr -d " "); fi\necho "$size $f"\n')
        with tempfile.TemporaryDirectory() as tmp:
            bin_dir, models = Path(tmp, "bin"), Path(tmp, "models")
            bin_dir.mkdir()
            models.mkdir()
            (bin_dir / "stat").write_text(stub)
            (bin_dir / "stat").chmod(0o755)
            (models / "real.gguf").write_bytes(b"x" * 1234)
            (models / "link.GGUF").symlink_to(models / "real.gguf")
            ran = subprocess.run(["sh", "-c", pm._stat_script(str(models))], capture_output=True, text=True,
                                 env={"PATH": f"{bin_dir}:/usr/bin:/bin"})
        sizes = {line.split()[1]: line.split()[0] for line in ran.stdout.splitlines()}
        self.assertEqual(sizes, {"real.gguf": "1234", "link.GGUF": "1234"})

    def test_dedup_keeps_sdcard(self):
        runner = fake(f"10 {NV}\n", f"10 /sdcard/OPOS-GPU-Link/models/{NV}\n")
        got = pm.list_phone_models("adb", "S", runner)
        self.assertEqual([(m.name, m.source) for m in got], [(NV, "sdcard")])


class FitTests(unittest.TestCase):
    def model(self, mb):
        return pm.PhoneModel(NV, mb * MB, "sdcard", "/x", "NVIDIA")

    def test_cached_model_needs_no_free_disk(self):
        gpu = {"backend": "cuda", "budget_mb": 99999}
        self.assertEqual(pm.check_fit(self.model(100), gpu, 0, cached=True), (True, ""))
        self.assertFalse(pm.check_fit(self.model(100), gpu, 0)[0])

    def test_disk(self):
        ok, note = pm.check_fit(self.model(100), {"backend": "cuda", "budget_mb": 99999}, 100 * MB)
        self.assertFalse(ok)
        self.assertIn("not enough disk space", note)

    def test_gpu_too_small_falls_back_to_cpu(self):
        ok, note = pm.check_fit(self.model(4000), {"backend": "cuda", "budget_mb": 1000}, 10**12)
        self.assertTrue(ok)
        self.assertIn("CPU", note)

    def test_gpu_fits(self):
        self.assertEqual(pm.check_fit(self.model(1000), {"backend": "metal", "budget_mb": 99999}, 10**12), (True, ""))

    def test_cpu_ram(self):
        cpu = {"backend": "cpu", "budget_mb": 0}
        self.assertFalse(pm.check_fit(self.model(4000), cpu, 10**12, total_ram_mb=8000)[0])
        self.assertTrue(pm.check_fit(self.model(4000), cpu, 10**12, total_ram_mb=64000)[0])
        self.assertTrue(pm.check_fit(self.model(4000), cpu, 10**12)[0])

    def test_gpu_too_small_and_cpu_fallback_exceeds_ram_is_refused(self):
        gpu = {"backend": "cuda", "budget_mb": 1000}
        ok, note = pm.check_fit(self.model(4000), gpu, 10**12, total_ram_mb=8000)
        self.assertFalse(ok)
        self.assertIn("memory", note)
        self.assertTrue(pm.check_fit(self.model(4000), gpu, 10**12, total_ram_mb=8000, force=True)[0])

    def test_gpu_too_small_but_ram_ok_runs_on_cpu(self):
        gpu = {"backend": "cuda", "budget_mb": 1000}
        ok, note = pm.check_fit(self.model(4000), gpu, 10**12, total_ram_mb=64000)
        self.assertTrue(ok)
        self.assertIn("CPU", note)


class HostTests(unittest.TestCase):
    def test_free_disk_uses_nearest_existing_parent(self):
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pm.shutil, "disk_usage", return_value=mock.Mock(free=7)) as usage:
                self.assertEqual(pm._free_disk(Path(tmp) / "a" / "b"), 7)
            usage.assert_called_once_with(Path(tmp))

    def test_total_ram_mb(self):
        # Windows reads physical memory and does not use sysconf.
        values = {"SC_PAGE_SIZE": 4096, "SC_PHYS_PAGES": 262144}
        with mock.patch.object(pm.sys, "platform", "linux"), \
                mock.patch.object(pm.os, "sysconf", side_effect=values.__getitem__, create=True):
            self.assertEqual(pm._total_ram_mb(), 1024)

    def test_total_ram_mb_unknown_is_none(self):
        # Windows reads physical memory and does not use sysconf.
        for effect in (AttributeError, ValueError, OSError):
            with mock.patch.object(pm.sys, "platform", "linux"), \
                    mock.patch.object(pm.os, "sysconf", side_effect=effect, create=True):
                self.assertIsNone(pm._total_ram_mb())
        with mock.patch.object(pm.sys, "platform", "linux"), \
                mock.patch.object(pm.os, "sysconf", return_value=-1, create=True):
            self.assertIsNone(pm._total_ram_mb())

    def test_windows_physical_memory_reaches_the_half_ram_check(self):
        def fill(ref):
            ref._obj.ullTotalPhys = 8000 * 1048576
            return 1

        windll = mock.Mock()
        windll.kernel32.GlobalMemoryStatusEx.side_effect = fill
        with mock.patch.object(pm.sys, "platform", "win32"), \
                mock.patch.object(pm.os, "sysconf", side_effect=AttributeError, create=True), \
                mock.patch.object(pm.ctypes, "windll", windll, create=True):
            ram = pm._total_ram_mb()
        self.assertEqual(ram, 8000)
        cpu = {"backend": "cpu", "budget_mb": 0}
        model = pm.PhoneModel(NV, 4000 * MB, "sdcard", "/x", "NVIDIA")
        self.assertFalse(pm.check_fit(model, cpu, 10**12, ram)[0])

    def test_launch_waits_on_windows(self):
        with mock.patch.object(pm.os, "name", "nt"), \
                mock.patch.object(pm.subprocess, "call", return_value=3) as call, \
                mock.patch.object(pm.os, "execv") as execv:
            self.assertEqual(pm._launch(["py", "x"]), 3)
        call.assert_called_once_with(["py", "x"])
        execv.assert_not_called()

    def test_launch_replaces_the_process_on_posix(self):
        with mock.patch.object(pm.os, "name", "posix"), mock.patch.object(pm.os, "execv") as execv:
            pm._launch(["py", "x"])
        execv.assert_called_once_with("py", ["py", "x"])


class PullTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dest = Path(tmp.name)
        patch = mock.patch.object(a, "data_dir", return_value=self.dest)
        patch.start()
        self.addCleanup(patch.stop)
        self.data = b"gguf-bytes"
        self.sha = hashlib.sha256(self.data).hexdigest()

    def model(self, source):
        path = "/sdcard/OPOS-GPU-Link/models/m.gguf" if source == "sdcard" else "files/home/models/m.gguf"
        return pm.PhoneModel("m.gguf", len(self.data), source, path, "NVIDIA")

    def test_cache_dir(self):
        self.assertEqual(pm.cache_dir(), self.dest / "phone-models")

    def test_cache_hit_does_not_transfer(self):
        (self.dest / f"{self.sha}.gguf").write_bytes(self.data)
        calls = []
        path = pm.pull_model("adb", "S", self.model("sdcard"), fake(hashes=self.sha, calls=calls), self.dest)
        self.assertEqual(path, self.dest / f"{self.sha}.gguf")
        self.assertFalse(any("pull" in c or "exec-out" in c for c in calls))

    def test_known_sha_skips_phone_hashing(self):
        calls = []
        path = pm.pull_model("adb", "S", self.model("sdcard"), fake(pulled=self.data, calls=calls), self.dest,
                             sha=self.sha)
        self.assertEqual(path.read_bytes(), self.data)
        self.assertFalse(any("sha256sum" in " ".join(c) for c in calls))

    def test_cached_copy_rejects_a_corrupt_file(self):
        (self.dest / f"{self.sha}.gguf").write_bytes(b"corrupt")
        self.assertIsNone(pm.cached_copy(self.sha, self.dest))
        (self.dest / f"{self.sha}.gguf").write_bytes(self.data)
        self.assertEqual(pm.cached_copy(self.sha, self.dest), self.dest / f"{self.sha}.gguf")

    def test_pull_sdcard_writes_index(self):
        runner = fake(hashes=self.sha, pulled=self.data)
        path = pm.pull_model("adb", "S", self.model("sdcard"), runner, self.dest)
        self.assertEqual(path.read_bytes(), self.data)
        index = json.loads((self.dest / "index.json").read_text())
        self.assertEqual(index[self.sha], {"name": "m.gguf", "size": len(self.data), "source": "sdcard"})
        self.assertEqual([p.name for p in self.dest.iterdir() if p.suffix == ".part"], [])

    def test_pull_termux_streams_to_file(self):
        runner = fake(hashes=self.sha, pulled=self.data)
        path = pm.pull_model("adb", "S", self.model("termux"), runner, self.dest)
        self.assertEqual(path.name, f"{self.sha}.gguf")

    def test_sha_mismatch_removes_tmp(self):
        runner = fake(hashes="f" * 64, pulled=self.data)
        with self.assertRaises(RuntimeError):
            pm.pull_model("adb", "S", self.model("sdcard"), runner, self.dest)
        self.assertEqual(list(self.dest.iterdir()), [])

    def test_concurrent_pulls_use_separate_temp_files(self):
        seen = []

        def runner(cmd, **kw):
            if "pull" in cmd:
                seen.append(cmd[-1])
            return fake(hashes=self.sha, pulled=self.data)(cmd, **kw)
        pm.pull_model("adb", "S", self.model("sdcard"), runner, self.dest)
        (self.dest / f"{self.sha}.gguf").unlink()
        pm.pull_model("adb", "S", self.model("sdcard"), runner, self.dest)
        self.assertEqual(len(set(seen)), 2)
        self.assertTrue(all(Path(p).parent == self.dest for p in seen))

    def test_transfer_failure_removes_tmp(self):
        def runner(cmd, **kw):
            if "sha256sum" in " ".join(cmd):
                return done(self.sha + "  f\n")
            return done("", 1)
        with self.assertRaisesRegex(RuntimeError, "failed"):
            pm.pull_model("adb", "S", self.model("sdcard"), runner, self.dest)
        self.assertEqual(list(self.dest.iterdir()), [])

    def test_wrong_size_removes_tmp(self):
        runner = fake(hashes=self.sha, pulled=self.data + b"x")
        with self.assertRaisesRegex(RuntimeError, "wrong size"):
            pm.pull_model("adb", "S", self.model("sdcard"), runner, self.dest)
        self.assertEqual(list(self.dest.iterdir()), [])

    def test_index_survives_non_object_json_and_adds_entries(self):
        (self.dest / "index.json").write_text("[]")
        pm._update_index(self.dest, "a" * 64, self.model("sdcard"))
        pm._update_index(self.dest, "b" * 64, self.model("sdcard"))
        self.assertEqual(set(json.loads((self.dest / "index.json").read_text())), {"a" * 64, "b" * 64})
        self.assertEqual([p.name for p in self.dest.iterdir()], ["index.json"])

    def test_index_failed_write_keeps_old_file(self):
        (self.dest / "index.json").write_text('{"keep": 1}')
        with mock.patch.object(pm.json, "dump", side_effect=OSError("disk full")):
            with self.assertRaises(OSError):
                pm._update_index(self.dest, "a" * 64, self.model("sdcard"))
        self.assertEqual(json.loads((self.dest / "index.json").read_text()), {"keep": 1})
        self.assertEqual([p.name for p in self.dest.iterdir()], ["index.json"])

    def test_hash_failure_raises(self):
        runner = fake(hashes="not-a-digest")
        with self.assertRaises(RuntimeError):
            pm.phone_sha256("adb", "S", self.model("termux"), runner)


class InstallRootTests(unittest.TestCase):
    def test_install_root_is_the_phone_setup_install_dir(self):
        with mock.patch.object(pm.platform, "system", return_value="Linux"), \
                mock.patch.object(pm.Path, "home", return_value=Path("/h")), \
                mock.patch.dict(pm.os.environ, {"XDG_DATA_HOME": "/xdg"}):
            self.assertEqual(pm._install_root(), Path("/xdg/opos-gpu-link"))
        with mock.patch.object(pm.platform, "system", return_value="Darwin"), \
                mock.patch.object(pm.Path, "home", return_value=Path("/h")):
            self.assertEqual(pm._install_root(), Path("/h/Library/Application Support/OPOS GPU Link"))


class RuntimeArgsTests(unittest.TestCase):
    def runtime(self, home_has_runtime, install_has_runtime, home_set=True):
        with tempfile.TemporaryDirectory() as tmp:
            home, install = Path(tmp) / "home", Path(tmp) / "install"
            home.mkdir()
            install.mkdir()
            if home_has_runtime:
                (home / "runtime").mkdir()
            if install_has_runtime:
                (install / "runtime").mkdir()
            env = {"OPOS_GPU_LINK_HOME": str(home)} if home_set else {}
            with mock.patch.object(pm, "_install_root", return_value=install), \
                    mock.patch.dict(pm.os.environ, env):
                if not home_set:
                    pm.os.environ.pop("OPOS_GPU_LINK_HOME", None)
                return pm.runtime_args([]), home, install

    def test_home_runtime_preferred_when_it_exists(self):
        args, home, _ = self.runtime(True, True)
        self.assertEqual(args, ["--runtime-dir", str(home / "runtime")])

    def test_falls_back_to_install_runtime(self):
        args, _, install = self.runtime(False, True)
        self.assertEqual(args, ["--runtime-dir", str(install / "runtime")])
        args, _, install = self.runtime(True, True, home_set=False)
        self.assertEqual(args, ["--runtime-dir", str(install / "runtime")])

    def test_none_when_no_runtime_exists(self):
        self.assertEqual(self.runtime(False, False)[0], [])


class MainFitTests(unittest.TestCase):
    CUDA = {"backend": "cuda", "budget_mb": 99999}

    def setUp(self):
        patch = mock.patch.object(pm, "_install_root", return_value=Path("/nonexistent/install"))
        patch.start()
        self.addCleanup(patch.stop)
        env = mock.patch.dict(pm.os.environ)
        env.start()
        self.addCleanup(env.stop)
        pm.os.environ.pop("OPOS_GPU_LINK_HOME", None)

    def run_main(self, argv, gpu, free, size=1000 * MB, ram=None, cached=False, launch_error=None):
        model = pm.PhoneModel(NV, size, "sdcard", "/x", "NVIDIA")
        said = []
        patches = [
            mock.patch.object(pm, "pick_serial", return_value="S"),
            mock.patch.object(pm, "list_phone_models", return_value=[model]),
            mock.patch.object(pm, "cache_dir", return_value=Path("/nonexistent/cache")),
            mock.patch.object(pm, "_total_ram_mb", return_value=ram),
            mock.patch.object(pm, "phone_sha256", return_value="a" * 64),
            mock.patch.object(pm, "cached_copy", return_value=Path("/c/x.gguf") if cached else None),
            mock.patch.object(pm.shutil, "disk_usage", return_value=mock.Mock(free=free)),
            mock.patch.object(a, "detect_gpu", return_value=gpu),
            mock.patch.object(a, "say", side_effect=said.append),
            mock.patch.object(pm, "_launch", return_value=0, side_effect=launch_error),
        ]
        for p in patches:
            p.start()
            self.addCleanup(p.stop)
        pulled = mock.patch.object(pm, "pull_model", return_value=Path("/c/x.gguf"))
        self.pull = pulled.start()
        self.addCleanup(pulled.stop)
        return pm.main(argv), said

    def test_disk_refusal_pulls_nothing(self):
        code, said = self.run_main(["pull", NV], self.CUDA, 10 * MB)
        self.assertEqual(code, 2)
        self.assertEqual(said, ["not enough disk space"])
        self.pull.assert_not_called()

    def test_force_fit_never_skips_disk(self):
        code, _ = self.run_main(["serve", NV, "--force-fit"], self.CUDA, 10 * MB)
        self.assertEqual(code, 2)
        self.pull.assert_not_called()
        pm._launch.assert_not_called()

    def test_cached_model_is_served_when_disk_is_low(self):
        code, said = self.run_main(["serve", NV], self.CUDA, 10 * MB, cached=True)
        self.assertEqual((code, said), (0, []))
        pm._launch.assert_called_once()
        cmd = pm._launch.call_args.args[0]
        self.assertEqual(cmd[cmd.index("--model-path") + 1], str(Path("/c/x.gguf")))
        self.pull.assert_not_called()
        pm.cached_copy.assert_called_once()

    def test_cached_model_still_gets_the_memory_check(self):
        cpu = {"backend": "cpu", "budget_mb": 0}
        code, said = self.run_main(["pull", NV], cpu, 10 * MB, ram=1000, cached=True)
        self.assertEqual(code, 2)
        self.assertIn("memory", said[0])
        self.pull.assert_not_called()

    def test_memory_refusal_does_not_hash_on_the_phone(self):
        cpu = {"backend": "cpu", "budget_mb": 0}
        code, _ = self.run_main(["pull", NV], cpu, 10**12, ram=1000)
        self.assertEqual(code, 2)
        pm.phone_sha256.assert_not_called()

    def test_enough_disk_leaves_hashing_to_pull_model(self):
        code, _ = self.run_main(["pull", NV], self.CUDA, 10**12)
        self.assertEqual(code, 0)
        pm.phone_sha256.assert_not_called()
        pm.cached_copy.assert_not_called()
        self.assertIsNone(self.pull.call_args.kwargs.get("sha"))

    def test_disk_check_uses_cache_dir(self):
        with mock.patch.object(pm, "_free_disk", return_value=10**12) as free:
            self.run_main(["pull", NV], self.CUDA, 0)
        free.assert_called_once_with(Path("/nonexistent/cache"))

    def test_list_filters_to_nvidia_unless_all(self):
        for argv, nvidia_only in ((["list"], True), (["list", "--all"], False)):
            code, _ = self.run_main(argv, self.CUDA, 10**12)
            self.assertEqual(code, 0)
            self.assertEqual(pm.list_phone_models.call_args.kwargs["nvidia_only"], nvidia_only)
        self.pull.assert_not_called()

    def test_gpu_fallback_over_ram_is_refused_in_main(self):
        gpu = {"backend": "cuda", "budget_mb": 100}
        code, said = self.run_main(["pull", NV], gpu, 10**12, size=4000 * MB, ram=1000)
        self.assertEqual(code, 2)
        self.assertIn("memory", said[0])
        self.pull.assert_not_called()

    def test_cpu_ram_refusal_and_force_fit(self):
        cpu = {"backend": "cpu", "budget_mb": 0}
        code, said = self.run_main(["pull", NV], cpu, 10**12, ram=1000)
        self.assertEqual(code, 2)
        self.assertIn("memory", said[0])
        self.pull.assert_not_called()
        code, said = self.run_main(["pull", NV, "--force-fit"], cpu, 10**12, ram=1000)
        self.assertEqual(code, 0)
        self.assertEqual(said, [])
        self.pull.assert_called_once()

    def test_small_gpu_says_note_and_still_pulls(self):
        gpu = {"backend": "cuda", "budget_mb": 100}
        code, said = self.run_main(["pull", NV], gpu, 10**12)
        self.assertEqual(code, 0)
        self.assertEqual(len(said), 1)
        self.assertIn("CPU", said[0])
        self.pull.assert_called_once()

    def test_small_gpu_low_disk_uncached_refuses_without_cpu_note(self):
        gpu = {"backend": "cuda", "budget_mb": 100}
        code, said = self.run_main(["pull", NV], gpu, 10 * MB)
        self.assertEqual((code, said), (2, ["not enough disk space"]))
        self.pull.assert_not_called()

    def test_small_gpu_low_disk_cached_says_cpu_note_and_serves(self):
        gpu = {"backend": "cuda", "budget_mb": 100}
        code, said = self.run_main(["serve", NV], gpu, 10 * MB, cached=True)
        self.assertEqual(code, 0)
        self.assertEqual(len(said), 1)
        self.assertIn("CPU", said[0])
        pm._launch.assert_called_once()

    def test_serve_says_note_then_execs(self):
        gpu = {"backend": "cuda", "budget_mb": 100}
        code, said = self.run_main(["--adb", "myadb", "serve", NV, "--", "--port", "9"], gpu, 10**12)
        self.assertIn("CPU", said[0])
        self.pull.assert_called_once()
        pm._launch.assert_called_once()
        cmd = pm._launch.call_args.args[0]
        for flag, value in (("--model-path", str(Path("/c/x.gguf"))), ("--models-dir", str(Path("/nonexistent/cache"))),
                            ("--serial", "S"), ("--adb", "myadb")):
            self.assertEqual(cmd[cmd.index(flag) + 1], value)
        self.assertIn("--own-server", cmd)
        self.assertEqual(cmd[-2:], ["--port", "9"])

    def serve_cmd(self, extra, runtime_exists=True):
        gpu = {"backend": "cuda", "budget_mb": 99999}
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "install"
            if runtime_exists:
                (root / "runtime").mkdir(parents=True)
            with mock.patch.object(pm, "_install_root", return_value=root):
                self.run_main(["serve", NV, *extra], gpu, 10**12)
        return pm._launch.call_args.args[0], root

    def test_serve_defaults_to_the_installed_runtime(self):
        cmd, root = self.serve_cmd([])
        self.assertEqual(cmd[cmd.index("--runtime-dir") + 1], str(root / "runtime"))

    def test_serve_user_runtime_dir_wins(self):
        cmd, _ = self.serve_cmd(["--", "--runtime-dir", "/mine"])
        self.assertEqual(cmd.count("--runtime-dir"), 1)
        self.assertEqual(cmd[cmd.index("--runtime-dir") + 1], "/mine")
        cmd, _ = self.serve_cmd(["--", "--runtime-dir=/mine"])
        self.assertEqual([c for c in cmd if c.startswith("--runtime-dir")], ["--runtime-dir=/mine"])

    def test_serve_without_installed_runtime_adds_none(self):
        cmd, _ = self.serve_cmd([], runtime_exists=False)
        self.assertNotIn("--runtime-dir", cmd)

    def test_serve_exec_failure_is_reported(self):
        gpu = {"backend": "cuda", "budget_mb": 99999}
        code, said = self.run_main(["serve", NV], gpu, 10**12, launch_error=OSError("no exec"))
        self.assertEqual(code, 1)
        self.assertIn("no exec", said)


class SerialTests(unittest.TestCase):
    def pick(self, out):
        return pm.pick_serial("adb", lambda *_a, **_k: done(out))

    def test_single_device(self):
        self.assertEqual(self.pick("List of devices attached\nABC\tdevice\nXYZ\tunauthorized\n\n"), "ABC")

    def test_none_or_many(self):
        with self.assertRaises(RuntimeError):
            self.pick("List of devices attached\n\n")
        with self.assertRaises(RuntimeError):
            self.pick("List of devices attached\nA\tdevice\nB\tdevice\n")


if __name__ == "__main__":
    unittest.main()
