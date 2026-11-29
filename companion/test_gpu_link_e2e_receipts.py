# SPDX-License-Identifier: Apache-2.0
import contextlib
import io
import json
import signal
import subprocess
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, call, patch

import gpu_link_crash_e2e as crash
import gpu_link_e2e as e2e


def server(exit_code):
    return SimpleNamespace(process=Mock(**{"poll.return_value": exit_code}))


class RuntimeReceiptTests(unittest.TestCase):
    def test_shutdown_failure_overwrites_passing_receipt(self):
        for exit_code, stop_error in ((None, None), (None, OSError("stop failed")), (0, OSError("stop failed"))):
            with self.subTest(exit_code=exit_code, stop_error=stop_error), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "receipt.json"
                path.write_text('{"pass": true}')
                rt = Mock(servers=[server(0)], failed_children=[(server(exit_code), {})],
                          lanes=[], on_gpu=False, evidence=None, device=None)

                def stop(rt=rt, stop_error=stop_error):
                    rt.servers.clear()
                    rt.failed_children.clear()
                    if stop_error:
                        raise stop_error

                rt.stop.side_effect = stop
                info = dict(gpu={"backend": "cpu"}, model={}, extras={}, runtime={})
                with patch.multiple(e2e.a, plan=Mock(return_value=info), hide_nvidia=Mock(return_value=False),
                                    start_runtime=Mock(return_value=rt), companion_args=Mock(return_value=[])), \
                     patch("opos_gpu_link.arguments", return_value=SimpleNamespace(extra_models=[], model_servers={})), \
                     patch.object(e2e, "security_checks", return_value={"pass": True}), \
                     patch.object(e2e, "gpu_used_mb", return_value=None), patch.object(e2e.time, "sleep"), \
                     contextlib.redirect_stdout(io.StringIO()):
                    self.assertEqual(e2e.run(SimpleNamespace(receipt=path)), 1)

                receipt = json.loads(path.read_text())
                self.assertFalse(receipt["pass"])
                self.assertEqual(receipt["servers_exited"], exit_code is not None)
                self.assertEqual(receipt.get("teardown_error"), "OSError" if stop_error else None)
                self.assertEqual(rt.method_calls, [call.stop_supervision(), call.stop()])

    def test_empty_snapshot_fails(self):
        rt = Mock(servers=[], failed_children=[])
        receipt = {}
        self.assertFalse(e2e.stop_runtime(rt, receipt))
        self.assertFalse(receipt["servers_exited"])

    def test_failed_snapshot_still_stops_runtime_and_clears_environment(self):
        rt = Mock(servers=[server(0)], failed_children=[])
        rt.stop_supervision.side_effect = RuntimeError
        receipt = {}
        with patch.object(e2e.os, "environ", {e2e.a.KEY_ENV: "fixture"}):
            self.assertFalse(e2e.stop_runtime(rt, receipt))
            self.assertNotIn(e2e.a.KEY_ENV, e2e.os.environ)
        rt.stop.assert_called_once_with()
        self.assertEqual(receipt["snapshot_error"], "RuntimeError")


class CrashReceiptTests(unittest.TestCase):
    def run_part_b(self, *, healthy=True, wait_result=0, child_exited=True, ready=True):
        proc = Mock(pid=100, **{"poll.return_value": None})
        proc.wait.side_effect = [wait_result, -signal.SIGKILL]
        children = Mock(side_effect=[[101], [102]]) if healthy and ready else Mock(return_value=[101])
        kill = Mock(side_effect=[None, ProcessLookupError() if child_exited else None])
        with tempfile.TemporaryDirectory() as directory:
            def launch(*args, stdout, **kwargs):
                if ready:
                    stdout.write(crash.a.NO_PHONE_READY.encode())
                    stdout.flush()
                return proc

            with patch.object(crash.tempfile, "mkdtemp", return_value=directory), \
                 patch.object(crash.subprocess, "Popen", side_effect=launch), \
                 patch.object(crash, "children_of", children), \
                 patch.object(crash, "cmdline", return_value="llama-server --port 38620"), \
                 patch.object(crash, "health", return_value=healthy), patch.object(crash.time, "sleep"), \
                 patch.object(crash.os, "kill", kill), patch.object(crash.os, "killpg") as killpg:
                receipt = crash.part_b(SimpleNamespace(port=38600, model_path="test.gguf", runtime_dir=None))
        return receipt, kill, killpg

    def test_readiness_requires_healthy_child_and_launcher_message(self):
        for options in ({"healthy": False}, {"ready": False}):
            with self.subTest(**options):
                receipt, kill, killpg = self.run_part_b(**options)
                self.assertIsNone(receipt["server_pid_before"])
                self.assertFalse(receipt["pass"])
                kill.assert_not_called()
                killpg.assert_called_once_with(100, signal.SIGTERM)

    def test_restart_passes_only_after_clean_launcher_and_child_exit(self):
        for wait_result, child_exited, expected in (
            (0, True, True),
            (0, False, False),
            (2, True, False),
            (subprocess.TimeoutExpired("launcher", 20), True, False),
        ):
            with self.subTest(wait_result=wait_result, child_exited=child_exited):
                receipt, kill, killpg = self.run_part_b(wait_result=wait_result, child_exited=child_exited)
                self.assertEqual(receipt["pass"], expected)
                self.assertEqual(receipt["restarted_server_exited"], child_exited)
                self.assertEqual(kill.call_args_list, [call(101, signal.SIGKILL), call(102, 0)])
                if isinstance(wait_result, subprocess.TimeoutExpired):
                    self.assertEqual(killpg.call_args_list, [call(100, signal.SIGTERM), call(100, signal.SIGKILL)])
