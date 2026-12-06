import os
import plistlib
import tempfile
import unittest
from types import SimpleNamespace
from pathlib import Path
from unittest.mock import patch

import gpu_link_login_agent as agent


class LoginAgentTest(unittest.TestCase):
    def test_args_are_offline_strict_own_server(self):
        args = agent.companion_args("/usr/bin/python3", Path("/c"), serial="S1", adb="/a/adb",
                                    model_path="/m.gguf", log_dir="/logs")
        self.assertEqual(args[:4], ["/usr/bin/python3", "-u", "-B", "/c/gpu_link_autosetup.py"])
        for flag in ("--offline", "--strict-ports", "--own-server", "--no-pause"):
            self.assertIn(flag, args)
        self.assertEqual(args[args.index("--port") + 1], "38400")
        self.assertEqual(args[args.index("--serial") + 1], "S1")
        self.assertEqual(args[args.index("--model-path") + 1], "/m.gguf")
        self.assertNotIn("--api-key", args)

    def test_pinned_models_are_exact_and_cannot_be_replaced_by_single_model(self):
        import gpu_link_autosetup as autosetup

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            lead, extra = root / "lead.gguf", root / "bolt.gguf"
            lead.touch()
            extra.touch()
            args = agent.companion_args("py", root, model_path=str(lead),
                                        extra_model_path=str(extra), serial=["S1", "S2"])
            with patch.dict("os.environ"):
                parsed = autosetup.arguments(args[4:])
            primary, extras = autosetup.choose_models(parsed, {"backend": "cpu"}, None)
            self.assertEqual(primary["path"], str(lead.resolve()))
            self.assertEqual([lane["path"] for lane in extras], [str(extra.resolve())])
            extra.unlink()
            with self.assertRaisesRegex(ValueError, "Pinned GGUF not found"):
                autosetup.choose_models(parsed, {"backend": "cpu"}, None)
            plist = root / "agent.plist"
            plist.write_bytes(plistlib.dumps({"ProgramArguments": args}))
            with self.assertRaisesRegex(SystemExit, "extra models"):
                agent.preserve_existing_topology(plist, ["py", "--serial", "S1"])
            with self.assertRaisesRegex(SystemExit, "multiple phones"):
                agent.preserve_existing_topology(plist, agent.companion_args(
                    "py", root, extra_model_path=str(extra), serial=["S1"]))
            agent.preserve_existing_topology(plist, args)

    def test_pinned_runtime_keeps_the_owned_restart_without_catalog_substitution(self):
        import gpu_link_autosetup as autosetup

        runtime = autosetup.Runtime()
        runtime.servers = [SimpleNamespace(port=38400, launch={"size": 20, "model_path": Path("first.gguf")})]
        runtime.lanes = [{"id": "first", "label": "First"}]
        args = SimpleNamespace(extra_model_path="second.gguf", no_download=True)
        with patch.object(autosetup, "watchdog_enabled", return_value=False), \
                patch.object(autosetup, "scan_local_ggufs") as scan:
            runtime.start_guards(args, {"backend": "cpu"})
        scan.assert_not_called()
        self.assertEqual(set(runtime.launches), {38400})
        self.assertEqual(set(runtime.models), {"first"})

    def test_optional_flags_are_left_out(self):
        args = agent.companion_args("py", Path("/c"))
        for flag in ("--serial", "--adb", "--model-path", "--log-dir"):
            self.assertNotIn(flag, args)

    def test_plist_starts_at_login_and_restarts_after_crash(self):
        plist = agent.build_plist(["py"], Path("/c"), Path("/logs"))
        self.assertEqual(plist["Label"], "os.opos.gpulink.companion")
        self.assertTrue(plist["RunAtLoad"])
        self.assertEqual(plist["KeepAlive"], {"SuccessfulExit": False})
        self.assertEqual(plist["WorkingDirectory"], "/c")
        self.assertIn("/opt/homebrew/bin", plist["EnvironmentVariables"]["PATH"])
        plistlib.loads(plistlib.dumps(plist))  # valid plist

    def test_plist_gives_time_for_a_clean_stop(self):
        plist = agent.build_plist(["py"], Path("/c"), Path("/logs"))
        self.assertGreaterEqual(plist["ExitTimeOut"], 20)

    def test_log_rotation_keeps_two_backups_and_renames_oversized_current(self):
        import tempfile
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            current = root / "companion.out.log"
            current.write_bytes(b"12345")
            (root / "companion.out.log.1").write_bytes(b"old1")
            (root / "companion.out.log.2").write_bytes(b"old2")
            agent.rotate_logs(root, max_bytes=4, backups=2)
            self.assertEqual((root / "companion.out.log.1").read_bytes(), b"12345")
            self.assertEqual((root / "companion.out.log.2").read_bytes(), b"old1")
            self.assertFalse((root / "companion.out.log.3").exists())

    def test_log_rotation_leaves_small_logs_in_place(self):
        import tempfile
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            current = root / "companion.err.log"
            current.write_bytes(b"small")
            agent.rotate_logs(root, max_bytes=10)
            self.assertEqual(current.read_bytes(), b"small")

    @unittest.skipIf(os.name == "nt", "Windows SIGTERM terminates the test runner instead of unwinding")
    def test_sigterm_unwinds_so_owned_servers_stop(self):
        import signal
        import gpu_link_autosetup as autosetup
        previous = signal.getsignal(signal.SIGTERM)
        try:
            self.assertTrue(autosetup.install_term_handler())
            stopped = []
            with self.assertRaises(autosetup.Terminated):
                try:
                    os.kill(os.getpid(), signal.SIGTERM)
                finally:
                    stopped.append(True)  # stands in for rt.stop() in run()'s finally
            self.assertEqual(stopped, [True])
        finally:
            signal.signal(signal.SIGTERM, previous)

    def test_servers_stay_in_the_launchd_job_group(self):
        import gpu_link_autosetup as autosetup
        plist = agent.build_plist(["py"], Path("/c"), Path("/logs"))
        self.assertEqual(plist["EnvironmentVariables"][autosetup.JOB_GROUP_ENV], "1")
        self.assertEqual(autosetup.server_session_options({autosetup.JOB_GROUP_ENV: "1"}), {})
        self.assertEqual(autosetup.server_session_options({}), {"start_new_session": True})

    def test_paths_are_absolute_for_launchd(self):
        import os
        self.assertEqual(agent.absolute("~/m.gguf"), os.path.expanduser("~/m.gguf"))
        self.assertTrue(os.path.isabs(agent.absolute("rel/m.gguf")))
        self.assertIsNone(agent.absolute(None))

    def test_bare_program_names_are_looked_up(self):
        self.assertEqual(agent.executable("adb", lambda n: "/opt/sdk/adb"), "/opt/sdk/adb")
        import os
        self.assertTrue(os.path.isabs(agent.executable("python3", lambda n: "bin/python3")))
        with self.assertRaises(SystemExit):
            agent.executable("nope", lambda n: None)
        self.assertEqual(agent.executable("/usr/bin/python3"), "/usr/bin/python3")
        self.assertIsNone(agent.executable(None))

    def test_uninstall_does_not_resolve_install_only_arguments(self):
        with self.assertRaises(SystemExit):
            agent.main(["uninstall", "--adb", "missing-adb"])

    def test_waits_for_the_old_job_to_unload(self):
        states = iter([True, True, False])
        sleeps = []
        self.assertTrue(agent.wait_unloaded(lambda: next(states), sleeps.append))
        self.assertEqual(len(sleeps), 2)
        self.assertFalse(agent.wait_unloaded(lambda: True, lambda _s: None, timeout_s=1))

    def test_agent_lives_in_the_user_library(self):
        self.assertEqual(agent.agent_path(Path("/Users/me")),
                         Path("/Users/me/Library/LaunchAgents/os.opos.gpulink.companion.plist"))


if __name__ == "__main__":
    unittest.main()
