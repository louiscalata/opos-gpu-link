# SPDX-License-Identifier: Apache-2.0
import contextlib
import io
import json
import os
import signal
import subprocess
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, call, patch

import gpu_link_crash_e2e as crash
import gpu_link_e2e as e2e
from gpu_link_backend import MLX


def server(exit_code, **fields):
    return SimpleNamespace(process=Mock(**{"poll.return_value": exit_code}), **fields)


def runtime(**fields):
    return Mock(spec_set=e2e.a.Runtime(), **fields)


RUNTIME_RECEIPT = {
    "started": "earlier run", "pass": False, "frozen": False, "phone": "NOT ATTACHED (headless fake-phone lanes)",
    "python": "3.12", "gpu_hidden_nvidia": False, "backend": "metal", "detect": {},
    "failed_at": "start_runtime", "error": "fixture",
}
CRASH_RECEIPT = {
    "started": "earlier run", "pass": True, "A": {"pass": True}, "B": {"pass": True},
    "listeners_before": [], "listeners_after": [], "listeners_unchanged": True,
}


def replace_receipt(path, swap):
    if swap == "directory":
        path.parent.rename(path.parent.with_name("moved"))
        path.parent.mkdir()
    else:
        path.unlink()
    path.write_text("replacement")


def fail_after_prefix(file, *, marker=None):
    failing = Mock(wraps=file)

    def write(data):
        if marker is not None and data != marker:
            return file.write(data)
        failing.write.side_effect = OSError(28, "No space left on device")
        return file.write(data[:5])

    failing.write.side_effect = write
    return failing


class RuntimeReceiptTests(unittest.TestCase):
    def test_mlx_security_checks_loopback_without_llama_key(self):
        rt = SimpleNamespace(model_backend=MLX, servers=[SimpleNamespace(port=38400)])
        with patch.object(e2e, "lan_ip", return_value="10.0.0.20"), \
             patch.object(e2e.socket, "create_connection", side_effect=OSError), \
             patch.object(MLX, "health", return_value=True):
            result = e2e.security_checks(rt)
        self.assertTrue(result["pass"])
        self.assertEqual(result["authentication"], "none (MLX loopback server)")
        self.assertFalse(result["reachable_on_lan_ip"])

    def test_planning_failure_marks_receipt_incomplete(self):
        for previous in (False, True):
            with self.subTest(previous=previous), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "receipt.json"
                if previous:
                    path.write_text(json.dumps(RUNTIME_RECEIPT))
                with patch.object(e2e.a, "plan", side_effect=RuntimeError("planning failed")):
                    with self.assertRaisesRegex(RuntimeError, "planning failed"):
                        e2e.run(SimpleNamespace(receipt=path))
                self.assertEqual(json.loads(path.read_text()), {"gpu_link_receipt": "incomplete"})

    def test_receipt_path_holding_another_file_is_kept(self):
        for content in (b"", b"GGUF\x03\x00", e2e.INCOMPLETE_RECEIPT + b"important log lines\n", b'{"pass": true}',
                        b'{"started": "earlier run", "pass": true}', b"[]"):
            with self.subTest(content=content), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "model.gguf"
                path.write_bytes(content)
                with patch.object(e2e.a, "plan") as plan:
                    with self.assertRaisesRegex(SystemExit, "not a GPU Link receipt"):
                        e2e.run(SimpleNamespace(receipt=path))
                plan.assert_not_called()
                self.assertEqual(path.read_bytes(), content)

    def test_path_replaced_after_receipt_check_is_kept(self):
        is_receipt = e2e.is_receipt
        for swap in ("file", "directory"):
            with self.subTest(swap=swap), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "run" / "receipt.json"
                path.parent.mkdir()
                path.write_text(json.dumps(RUNTIME_RECEIPT))
                with path.open("rb") as checked:
                    def replace_path(data, swap=swap, path=path):
                        replace_receipt(path, swap)
                        return is_receipt(data)

                    with patch.object(e2e, "is_receipt", side_effect=replace_path):
                        with e2e.clear_receipt(path):
                            pass
                    self.assertEqual(path.read_text(), "replacement")
                    checked.seek(0)
                    self.assertEqual(checked.read(), e2e.INCOMPLETE_RECEIPT)

    def test_path_replaced_after_publish_check_is_kept(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "run" / "receipt.json"
            path.parent.mkdir()
            path.write_text(json.dumps(RUNTIME_RECEIPT))
            with e2e.clear_receipt(path) as file:
                original_lstat = Path.lstat
                replaced = False

                def replace_after_stat(candidate, *args, **kwargs):
                    nonlocal replaced
                    result = original_lstat(candidate, *args, **kwargs)
                    if candidate == path and not replaced:
                        replaced = True
                        replace_receipt(path, "directory")
                    return result

                with patch.object(Path, "lstat", replace_after_stat):
                    with self.assertRaisesRegex(SystemExit, "receipt path changed"):
                        e2e.write_receipt(path, file, RUNTIME_RECEIPT)
            self.assertEqual(path.read_text(), "replacement")
            self.assertEqual(json.loads((Path(directory) / "moved" / "receipt.json").read_text()), RUNTIME_RECEIPT)

    def test_linked_receipt_is_refused_without_changing_target(self):
        for link in ("symlink", "hardlink"):
            with self.subTest(link=link), tempfile.TemporaryDirectory() as directory:
                target = Path(directory) / "receipt.json"
                content = json.dumps(RUNTIME_RECEIPT)
                target.write_text(content)
                path = Path(directory) / "link.json"
                if link == "symlink":
                    path.symlink_to(target)
                else:
                    os.link(target, path)
                with self.assertRaises(SystemExit):
                    e2e.clear_receipt(path)
                self.assertEqual(target.read_text(), content)
                self.assertEqual(path.read_text(), content)

    def test_link_to_another_file_is_kept(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "model.gguf"
            target.write_bytes(b"GGUF\x03\x00")
            path = Path(directory) / "link.json"
            path.symlink_to(target)
            with self.assertRaises(SystemExit):
                e2e.clear_receipt(path)
            self.assertEqual(target.read_bytes(), b"GGUF\x03\x00")

    def test_failed_prepare_does_not_truncate_existing_receipt(self):
        fdopen = os.fdopen

        def full_disk(*args, **kwargs):
            return Mock(wraps=fdopen(*args, **kwargs), **{"write.side_effect": OSError(28, "No space left on device")})

        for previous in (False, True):
            with self.subTest(previous=previous), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "receipt.json"
                if previous:
                    path.write_text(json.dumps(RUNTIME_RECEIPT))
                with patch.object(e2e.os, "fdopen", side_effect=full_disk):
                    with self.assertRaisesRegex(SystemExit, "No space left on device"):
                        e2e.clear_receipt(path)
                if previous:
                    self.assertEqual(json.loads(path.read_text()), RUNTIME_RECEIPT)
                    with e2e.clear_receipt(path):
                        pass
                    self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)
                else:
                    self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)
                    with e2e.clear_receipt(path):
                        pass
                    self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_first_marker_failure_does_not_create_receipt_path(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with patch.object(e2e, "write_all", side_effect=OSError("No space left on device")):
                with self.assertRaisesRegex(SystemExit, "No space left on device"):
                    e2e.clear_receipt(path)
            self.assertFalse(path.exists())
            self.assertEqual(list(path.parent.iterdir()), [])

    def test_partial_prepare_failure_can_reuse_existing_receipt(self):
        fdopen = os.fdopen

        def partial_write(*args, **kwargs):
            return fail_after_prefix(fdopen(*args, **kwargs))

        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            path.write_text(json.dumps(RUNTIME_RECEIPT))
            for _ in range(2):
                with patch.object(e2e.os, "fdopen", side_effect=partial_write):
                    with self.assertRaisesRegex(SystemExit, "No space left on device"):
                        e2e.clear_receipt(path)
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_final_write_error_is_reported_without_traceback(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with e2e.clear_receipt(path) as file:
                failing = Mock(wraps=file, **{"write.side_effect": OSError(28, "No space left on device")})
                with self.assertRaisesRegex(SystemExit, "Cannot write GPU Link receipt.*No space left on device"):
                    e2e.write_receipt(path, failing, RUNTIME_RECEIPT)
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_partial_marker_write_can_reuse_existing_receipt(self):
        fdopen = os.fdopen

        def fail_after_marker_prefix(*args, **kwargs):
            return fail_after_prefix(fdopen(*args, **kwargs), marker=e2e.INCOMPLETE_RECEIPT)

        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            path.write_text(json.dumps(RUNTIME_RECEIPT))
            with patch.object(e2e.os, "fdopen", side_effect=fail_after_marker_prefix):
                with self.assertRaisesRegex(SystemExit, "No space left on device"):
                    e2e.clear_receipt(path)
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_interrupted_final_write_can_be_reused(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with e2e.clear_receipt(path) as file:
                failing = Mock(wraps=file)
                def write_part_then_fail(data):
                    if data == e2e.INCOMPLETE_TRAILER:
                        return file.write(data)
                    file.write(data[:20])
                    file.flush()
                    raise OSError(28, "No space left on device")
                failing.write.side_effect = write_part_then_fail
                with self.assertRaisesRegex(SystemExit, "Cannot write GPU Link receipt"):
                    e2e.write_receipt(path, failing, RUNTIME_RECEIPT)
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_short_writes_still_publish_complete_receipt(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with e2e.clear_receipt(path) as file:
                short_writes = Mock(wraps=file)
                short_writes.write.side_effect = lambda data: file.write(data[:5])
                e2e.write_receipt(path, short_writes, RUNTIME_RECEIPT)
            self.assertEqual(json.loads(path.read_text()), RUNTIME_RECEIPT)

    def test_interrupted_larger_second_receipt_can_be_reused(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with e2e.clear_receipt(path) as file:
                e2e.write_receipt(path, file, RUNTIME_RECEIPT)
                failing = fail_after_prefix(file)
                with self.assertRaisesRegex(SystemExit, "No space left on device"):
                    e2e.write_receipt(path, failing, RUNTIME_RECEIPT | {"extra": "x" * 1000})
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_zero_length_write_is_reported(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with e2e.clear_receipt(path) as file:
                failing = Mock(wraps=file, **{"write.return_value": 0})
                with self.assertRaisesRegex(SystemExit, "Receipt write made no progress"):
                    e2e.write_receipt(path, failing, RUNTIME_RECEIPT)

    def test_incomplete_receipt_is_accepted_by_next_run(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            path.write_text(json.dumps(RUNTIME_RECEIPT))
            with e2e.clear_receipt(path):
                pass
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_oversized_receipt_prefix_is_kept(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "model.gguf"
            receipt = json.dumps(RUNTIME_RECEIPT).encode()
            content = receipt + b" " * ((1 << 20) - len(receipt)) + b"not json"
            path.write_bytes(content)
            with self.assertRaisesRegex(SystemExit, "not a GPU Link receipt"):
                e2e.clear_receipt(path)
            self.assertEqual(path.read_bytes(), content)

    def test_receipt_fields_require_writer_types(self):
        fields = ((RUNTIME_RECEIPT, ("frozen", "phone", "python", "gpu_hidden_nvidia", "backend", "detect")),
                  (CRASH_RECEIPT, ("A", "B", "listeners_before", "listeners_after", "listeners_unchanged")))
        for receipt, names in fields:
            for name in names:
                with self.subTest(name=name), tempfile.TemporaryDirectory() as directory:
                    path = Path(directory) / "receipt.json"
                    content = json.dumps(receipt | {name: None})
                    path.write_text(content)
                    with self.assertRaisesRegex(SystemExit, "not a GPU Link receipt"):
                        e2e.clear_receipt(path)
                    self.assertEqual(path.read_text(), content)
        for name in ("A", "B"):
            with self.subTest(name=f"{name}.pass"), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "receipt.json"
                content = json.dumps(CRASH_RECEIPT | {name: {"pass": None}})
                path.write_text(content)
                with self.assertRaisesRegex(SystemExit, "not a GPU Link receipt"):
                    e2e.clear_receipt(path)
                self.assertEqual(path.read_text(), content)

    def test_receipt_directory_exits_cleanly(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            with self.assertRaises(SystemExit) as caught:
                e2e.clear_receipt(path)
            self.assertIn(f"Cannot prepare GPU Link receipt at {path}:", str(caught.exception))
            self.assertIn("Choose another --receipt path", str(caught.exception))
            self.assertTrue(path.is_dir())

    def test_unreadable_receipt_exits_cleanly(self):
        with patch.object(e2e.os, "open", side_effect=PermissionError(13, "Permission denied")):
            with self.assertRaisesRegex(SystemExit, "Cannot prepare GPU Link receipt at .*: Permission denied"):
                e2e.clear_receipt(Path("receipt.json"))

    def test_path_errors_without_strerror_keep_the_reason(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            content = json.dumps(RUNTIME_RECEIPT)
            path.write_text(content)
            with patch.object(e2e.os, "open", side_effect=OSError("I/O failed")):
                with self.assertRaisesRegex(SystemExit, "Cannot prepare GPU Link receipt at .*: I/O failed"):
                    e2e.clear_receipt(path)
            self.assertEqual(path.read_text(), content)

    def test_truncate_failure_leaves_recoverable_marker(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            content = json.dumps(RUNTIME_RECEIPT)
            path.write_text(content)
            with patch.object(e2e.os, "ftruncate", side_effect=OSError("truncate failed")):
                with self.assertRaisesRegex(SystemExit, "Cannot prepare GPU Link receipt at .*: truncate failed"):
                    e2e.clear_receipt(path)
            self.assertTrue(path.read_bytes().startswith(e2e.INCOMPLETE_RECEIPT))
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_start_runtime_failure_receipt_is_accepted_by_next_run(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            info = {"gpu": {"backend": "vulkan"}, "model": {}, "extras": {}, "runtime": {}}
            with patch.multiple(e2e.a, plan=Mock(return_value=info), hide_nvidia=Mock(return_value=False),
                                start_runtime=Mock(side_effect=RuntimeError("start failed"))), \
                 patch.object(e2e, "gpu_used_mb", return_value=None), contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(e2e.run(SimpleNamespace(receipt=path)), 2)
            receipt = json.loads(path.read_text())
            self.assertEqual(receipt["failed_at"], "start_runtime")
            self.assertFalse(receipt["pass"])
            with e2e.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_runtime_failure_publish_keeps_replacement(self):
        info = {"gpu": {"backend": "cpu"}, "model": {}, "extras": {}, "runtime": {}}
        for swap in ("file", "directory"):
            for previous in (False, True):
                with self.subTest(swap=swap, previous=previous), tempfile.TemporaryDirectory() as directory:
                    path = Path(directory) / "run" / "receipt.json"
                    path.parent.mkdir()
                    if previous:
                        path.write_text(json.dumps(RUNTIME_RECEIPT))

                    def fail_start(*_, path=path, swap=swap):
                        replace_receipt(path, swap)
                        raise RuntimeError("start failed")

                    with patch.multiple(e2e.a, plan=Mock(return_value=info), hide_nvidia=Mock(return_value=False),
                                        start_runtime=Mock(side_effect=fail_start)), \
                         patch.object(e2e, "gpu_used_mb", return_value=None), \
                         contextlib.redirect_stdout(io.StringIO()) as stdout:
                        with self.assertRaisesRegex(SystemExit, "receipt path changed"):
                            e2e.run(SimpleNamespace(receipt=path))
                    self.assertEqual(json.loads(stdout.getvalue())["failed_at"], "start_runtime")
                    self.assertEqual(path.read_text(), "replacement")

    def test_runtime_final_publish_keeps_replacement(self):
        info = {"gpu": {"backend": "cpu"}, "model": {}, "extras": {}, "runtime": {}}
        rt = SimpleNamespace(servers=[], lanes=[], on_gpu=False, evidence=None, device=None)
        for swap in ("file", "directory"):
            with self.subTest(swap=swap), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "run" / "receipt.json"
                path.parent.mkdir()
                path.write_text(json.dumps(RUNTIME_RECEIPT))

                def stop(*_, path=path, swap=swap):
                    replace_receipt(path, swap)
                    return True

                with patch.multiple(e2e.a, plan=Mock(return_value=info), hide_nvidia=Mock(return_value=False),
                                    start_runtime=Mock(return_value=rt), companion_args=Mock(return_value=[])), \
                     patch("opos_gpu_link.arguments", return_value=SimpleNamespace(extra_models=[], model_servers={})), \
                     patch.object(e2e, "security_checks", return_value={"pass": True}), \
                     patch.object(e2e, "gpu_used_mb", return_value=None), \
                     patch.object(e2e, "stop_runtime", side_effect=stop), patch.object(e2e.time, "sleep"), \
                     contextlib.redirect_stdout(io.StringIO()) as stdout:
                    with self.assertRaisesRegex(SystemExit, "receipt path changed"):
                        e2e.run(SimpleNamespace(receipt=path))
                self.assertIn("pass", json.loads(stdout.getvalue()))
                self.assertEqual(path.read_text(), "replacement")

    def test_runtime_receipt_pass_requires_shutdown_and_vram_release_when_measurable(self):
        baseline = 100
        for backend, vendor, integrated, system, exit_code, stop_error, before, after_stop, released, expected in (
            ("cuda", "NVIDIA", False, "Linux", 0, None, baseline, baseline + 50, True, True),
            ("cuda", "NVIDIA", False, "Linux", None, None, baseline, 120, True, False),
            ("cuda", "NVIDIA", False, "Linux", 0, OSError("stop failed"), baseline, 120, True, False),
            ("cuda", "NVIDIA", False, "Linux", 0, None, baseline, None, None, False),
            ("vulkan", "AMD", False, "Linux", 0, None, None, 120, None, False),
            ("vulkan", "AMD", False, "Linux", 0, None, baseline, baseline + 51, False, False),
            ("vulkan", "AMD", True, "Linux", 0, None, baseline, baseline + 300, True, True),
            ("vulkan", "AMD", True, "Linux", 0, None, baseline, baseline + 301, False, False),
            ("vulkan", "Intel", True, "Linux", 0, None, None, None, None, True),
            ("vulkan", "intel corporation", True, "Linux", 0, None, None, None, None, True),
            ("vulkan", "Intelish", True, "Linux", 0, None, None, None, None, False),
            ("vulkan", "Intel", True, "Windows", 0, None, None, None, None, False),
            ("metal", "Apple", True, "Darwin", 0, None, None, None, None, True),
            ("metal", "Apple", True, "Darwin", None, None, None, None, None, False),
            ("cpu", None, False, "Linux", 0, None, None, None, None, True),
        ):
            with self.subTest(backend=backend, vendor=vendor, integrated=integrated, system=system, exit_code=exit_code,
                              stop_error=stop_error, before=before, after_stop=after_stop, released=released,
                              expected=expected), \
                 tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "receipt.json"
                path.write_text(json.dumps(RUNTIME_RECEIPT))
                log = path.with_suffix(".log")
                log.touch()
                rt = runtime(servers=[server(0, log_path=log, alias="fixture")],
                             failed_children=[(server(exit_code), {})],
                             lanes=[], on_gpu=backend != "cpu", evidence=None, device=None)

                def stop(rt=rt, stop_error=stop_error):
                    rt.servers.clear()
                    rt.failed_children.clear()
                    if stop_error:
                        raise stop_error

                rt.stop.side_effect = stop
                gpu = {"backend": backend, "vendor": vendor, "integrated": integrated}
                info = dict(gpu=gpu, model={}, extras={}, runtime={})
                with patch.multiple(e2e.a, plan=Mock(return_value=info), hide_nvidia=Mock(return_value=False),
                                    start_runtime=Mock(return_value=rt), companion_args=Mock(return_value=[])), \
                     patch("opos_gpu_link.arguments", return_value=SimpleNamespace(extra_models=[], model_servers={})), \
                     patch.object(e2e, "security_checks", return_value={"pass": True}), \
                     patch.object(e2e.platform, "system", return_value=system), \
                     patch.object(e2e, "gpu_used_mb", side_effect=[before, 500, after_stop]), \
                     patch.object(e2e.time, "sleep") as sleep, \
                     contextlib.redirect_stdout(io.StringIO()):
                    self.assertEqual(e2e.run(SimpleNamespace(receipt=path)), 0 if expected else 1)

                receipt = json.loads(path.read_text())
                self.assertEqual(receipt["pass"], expected)
                self.assertNotIn("exercise_error", receipt)
                self.assertEqual(receipt["vram_measured"], before is not None and after_stop is not None)
                self.assertEqual(receipt["vram_released"], released)
                self.assertEqual(sleep.call_args_list, [call(2)] if before is None else [call(2), call(3)])
                self.assertEqual(receipt["servers_exited"], exit_code is not None)
                self.assertEqual(receipt.get("teardown_error"), "OSError" if stop_error else None)
                self.assertEqual(rt.method_calls, [call.stop_supervision(), call.stop()])
                with e2e.clear_receipt(path):
                    pass
                self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_empty_snapshot_fails(self):
        rt = runtime(servers=[], failed_children=[])
        receipt = {}
        self.assertFalse(e2e.stop_runtime(rt, receipt))
        self.assertFalse(receipt["servers_exited"])

    def test_failed_snapshot_still_stops_runtime_and_clears_environment(self):
        rt = runtime(servers=[server(0)], failed_children=[])
        rt.stop_supervision.side_effect = RuntimeError
        receipt = {}
        with patch.object(e2e.os, "environ", {e2e.a.KEY_ENV: "fixture"}):
            self.assertFalse(e2e.stop_runtime(rt, receipt))
            self.assertNotIn(e2e.a.KEY_ENV, e2e.os.environ)
        rt.stop.assert_called_once_with()
        self.assertEqual(receipt["snapshot_error"], "RuntimeError")


class CrashReceiptTests(unittest.TestCase):
    def test_part_a_requires_shutdown_after_recovery(self):
        partial = b"one two three " * 25
        answer = partial + b"four five six"
        for exit_code in (0, None):
            with self.subTest(exit_code=exit_code):
                original = server(-signal.SIGKILL, port=38600)
                original.process.configure_mock(pid=100, args=["llama-server", "--port", "38600"])
                restarted = server(exit_code, port=38600)
                restarted.process.pid = 101
                rt = runtime(servers=[original], failed_children=[], watchdog=object(),
                             lanes=[{"url": "fixture", "id": "fixture"}])
                first = Mock()
                second = Mock(**{"snapshot.return_value": (answer, True, False)})

                def crash_child(pid, sig, rt=rt, restarted=restarted):
                    rt.servers[0] = restarted

                first.snapshot.side_effect = [(partial, False, False), (partial, False, True)]
                with patch.object(crash.a, "plan"), patch.object(crash.a, "start_runtime", return_value=rt), \
                     patch("opos_gpu_link.LazyServerSource", side_effect=[first, second]), \
                     patch.object(crash, "garble_reason", return_value=None), \
                     patch.object(crash.os, "kill", side_effect=crash_child) as kill, \
                     patch.object(crash, "health", return_value=True), patch.object(crash.time, "sleep"):
                    receipt = crash.part_a(SimpleNamespace())
                kill.assert_called_once_with(100, signal.SIGKILL)
                self.assertNotIn("exercise_error", receipt)
                self.assertTrue(receipt["resumed_starts_with_partial"])
                self.assertEqual(receipt["servers_exited"], exit_code is not None)
                self.assertEqual(receipt["pass"], exit_code is not None)
                rt.stop.assert_called_once_with()

    def test_part_a_does_not_pass_when_the_resume_fails_on_the_saved_partial(self):
        partial = b"one two three " * 25
        original = server(-signal.SIGKILL, port=38600)
        original.process.configure_mock(pid=100, args=["llama-server", "--port", "38600"])
        restarted = server(0, port=38600)
        restarted.process.pid = 101
        rt = runtime(servers=[original], failed_children=[], watchdog=object(),
                     lanes=[{"url": "fixture", "id": "fixture"}])
        first = Mock()
        second = Mock(**{"snapshot.return_value": (partial, True, True)})

        def crash_child(pid, sig, rt=rt, restarted=restarted):
            rt.servers[0] = restarted

        first.snapshot.side_effect = [(partial, False, False), (partial, False, True)]
        with patch.object(crash.a, "plan"), patch.object(crash.a, "start_runtime", return_value=rt), \
             patch("opos_gpu_link.LazyServerSource", side_effect=[first, second]), \
             patch.object(crash, "garble_reason", return_value=None), \
             patch.object(crash.os, "kill", side_effect=crash_child), \
             patch.object(crash, "health", return_value=True), patch.object(crash.time, "sleep"):
            receipt = crash.part_a(SimpleNamespace())
        self.assertNotIn("exercise_error", receipt)
        self.assertTrue(receipt["resumed_starts_with_partial"])
        self.assertIsNone(receipt["resumed_garble_reason"])
        self.assertFalse(receipt["resumed_finished"])
        self.assertFalse(receipt["pass"])

    def test_resume_continued_needs_growth_and_no_failure(self):
        saved = b"one two three " * 25
        extra = saved + b"four"
        self.assertTrue(crash.resume_continued(True, False, extra, saved))
        self.assertFalse(crash.resume_continued(True, True, extra, saved))
        self.assertFalse(crash.resume_continued(True, False, saved, saved))
        self.assertFalse(crash.resume_continued(False, False, extra, saved))

    def test_part_a_reports_exercise_error_and_stops_runtime(self):
        active = server(0, port=1234)
        rt = runtime(servers=[active], failed_children=[], watchdog=object())
        with patch.object(crash.a, "plan"), patch.object(crash.a, "start_runtime", return_value=rt), \
             contextlib.redirect_stderr(io.StringIO()):
            receipt = crash.part_a(SimpleNamespace())

        rt.stop.assert_called_once_with()
        self.assertTrue(receipt["servers_exited"])
        self.assertEqual(receipt["exercise_error"], "AssertionError")
        self.assertFalse(receipt["pass"])


class AnswerCheckTests(unittest.TestCase):
    def test_finished_answer_requires_text_and_a_clean_read(self):
        self.assertTrue(e2e.finished_answer_ok(True, b"hello", False))
        self.assertFalse(e2e.finished_answer_ok(True, b"hello", True))
        self.assertFalse(e2e.finished_answer_ok(True, b"", False))
        self.assertFalse(e2e.finished_answer_ok(False, b"hello", False))

    def test_failed_read_and_empty_cut_do_not_pass(self):
        failed = {"data": b"", "done": True, "failed": True, "first": None, "elapsed": 0.2}
        fresh = {"data": b"a fresh answer", "done": True, "failed": False, "first": 0.1, "elapsed": 0.4}
        self.assertFalse(e2e.answer_lane("lane", failed)["finished"])
        failed_text = dict(failed, data=b"partial answer", first=0.1)
        self.assertFalse(e2e.answer_lane("lane", failed_text)["finished"])
        replug = e2e.unplug_lane("lane", failed, fresh)
        self.assertFalse(replug["resume_finished"])
        self.assertFalse(replug["resume_starts_with_partial"])
        saved = {"data": b"hello ", "done": False, "failed": False}
        resumed = {"data": b"hello world", "done": True, "failed": False}
        good = e2e.unplug_lane("lane", saved, resumed)
        self.assertTrue(good["resume_finished"])
        self.assertTrue(good["resume_starts_with_partial"])
        clean = {"data": b"hello world", "done": True, "failed": False, "first": 0.1, "elapsed": 0.4}
        self.assertTrue(e2e.answer_lane("lane", clean)["finished"])

    def test_a_finished_answer_is_not_a_saved_partial(self):
        finished = {"data": b"0123456789abcdef", "done": True, "failed": False}
        longer = {"data": finished["data"] + b" and more", "done": True, "failed": False}
        row = e2e.unplug_lane("lane", finished, longer)
        self.assertEqual(len(finished["data"]), 16)
        self.assertFalse(row["resume_finished"])
        self.assertFalse(row["resume_starts_with_partial"])

    def test_resume_requires_bytes_beyond_the_saved_partial(self):
        partial = b"saved partial"
        self.assertTrue(e2e.resume_grew(True, False, partial + b" more", partial))
        self.assertFalse(e2e.resume_grew(True, True, partial + b" more", partial))
        self.assertFalse(e2e.resume_grew(True, False, partial, partial))
        self.assertFalse(e2e.resume_grew(False, False, partial + b" more", partial))

    def run_part_b(self, *, healthy=True, wait_result=0, child_exited=True, ready=True, ack=(102, 38620),
                   group_probe=None, kill_result=None, after_kill=(ProcessLookupError,), sleep=None):
        proc = Mock(pid=100, **{"poll.return_value": None})
        proc.wait.side_effect = [wait_result, -signal.SIGKILL]
        children = Mock(side_effect=[[101]] + [[102]] * 480) if healthy and ready else Mock(return_value=[101])
        if group_probe is None and child_exited:
            group_probe = ProcessLookupError()
        with tempfile.TemporaryDirectory() as directory:
            def acknowledge_restart(pid, sig):
                if ack is not None:
                    with (Path(directory) / "launcher.log").open("a") as log:
                        log.write(f"GPU Link: {crash.a.model_restart_line(*ack)}\n")

            kill = Mock(side_effect=acknowledge_restart)

            def launch(cmd, *, stdout, start_new_session, env, **kwargs):
                self.assertIn("--no-phone", cmd)
                self.assertTrue(start_new_session)
                self.assertEqual(crash.a.server_session_options(env), {})
                if ready:
                    stdout.write(f"GPU Link: {crash.a.NO_PHONE_READY}\n".encode())
                    stdout.flush()
                return proc

            with patch.object(crash.tempfile, "mkdtemp", return_value=directory), \
                 patch.object(crash.subprocess, "Popen", side_effect=launch), \
                 patch.object(crash, "children_of", children), \
                 patch.object(crash, "cmdline", return_value="llama-server --port 38620"), \
                 patch.object(crash, "health", return_value=healthy), patch.object(crash.time, "sleep", side_effect=sleep), \
                 patch.object(crash.os, "kill", kill), \
                 patch.object(crash.os, "killpg", side_effect=[group_probe, kill_result, *after_kill]) as killpg:
                receipt = crash.part_b(SimpleNamespace(port=38600, model_path="test.gguf", runtime_dir=None))
        proc.send_signal.assert_called_once_with(signal.SIGTERM)
        return receipt, kill, killpg

    def test_readiness_requires_healthy_child_and_launcher_message(self):
        for options in ({"healthy": False}, {"ready": False}):
            with self.subTest(**options):
                receipt, kill, killpg = self.run_part_b(**options)
                self.assertIsNone(receipt["server_pid_before"])
                self.assertFalse(receipt["pass"])
                kill.assert_not_called()
                killpg.assert_called_once_with(100, 0)

    def test_healthy_replacement_requires_matching_adoption(self):
        for ack in (None, (101, 38620), (102, 38621)):
            with self.subTest(ack=ack):
                receipt, kill, _ = self.run_part_b(ack=ack)
                kill.assert_called_once_with(101, signal.SIGKILL)
                self.assertTrue(receipt["launcher_stopped"])
                self.assertIsNone(receipt["restarted_server_exited"])
                self.assertFalse(receipt["restarted_same_port"])
                self.assertFalse(receipt["pass"])

    def test_first_teardown_error_survives_failed_cleanup(self):
        proc = Mock(pid=100)
        proc.wait.side_effect = [subprocess.TimeoutExpired("launcher", 20), OSError()]
        receipt = {}
        with patch.object(crash.os, "killpg"):
            crash.stop_launcher(proc, 102, receipt)
        self.assertEqual(receipt["teardown_error"], "TimeoutExpired")
        self.assertTrue(receipt["forced_cleanup"])

    def test_darwin_permission_error_checks_for_live_group_members(self):
        for state in ("Z", "S"):
            with self.subTest(state=state):
                proc = Mock(pid=100, **{"wait.return_value": 0})
                receipt = {}
                with patch.object(crash.sys, "platform", "darwin"), \
                     patch.object(crash.os, "killpg",
                                  side_effect=[PermissionError(), None, ProcessLookupError()]) as killpg, \
                     patch.object(crash.subprocess, "check_output", return_value=f"100 {state}\n101 S\n"):
                    crash.stop_launcher(proc, 102, receipt)
                expected_signals = [call(100, 0)]
                if state == "S":
                    expected_signals.extend([call(100, signal.SIGKILL), call(100, 0)])
                self.assertEqual(killpg.call_args_list, expected_signals)
                self.assertTrue(receipt["restarted_server_exited"])
                self.assertNotIn("teardown_error", receipt)
                self.assertEqual(receipt["forced_cleanup"], state == "S")

    def test_darwin_denied_kill_rechecks_group_after_wait(self):
        for final_row, exited in (("100 Z+", True), ("100 S", False), ("100 S extra", False), ("100", False)):
            with self.subTest(final_row=final_row):
                proc = Mock(pid=100, **{"wait.return_value": 0})
                receipt = {}
                with patch.object(crash.sys, "platform", "darwin"), \
                     patch.object(crash.os, "killpg", side_effect=PermissionError) as killpg, \
                     patch.object(crash.subprocess, "check_output", side_effect=["100 S", final_row]):
                    crash.stop_launcher(proc, 102, receipt)
                self.assertEqual(killpg.call_args_list, [call(100, 0), call(100, signal.SIGKILL), call(100, 0)])
                self.assertEqual(proc.wait.call_args_list, [call(20), call(5)])
                self.assertEqual(receipt["restarted_server_exited"], exited)
                self.assertFalse(receipt["forced_cleanup"])
                self.assertEqual(receipt.get("teardown_error"), None if exited else "PermissionError")

    def test_part_b_reports_exit_for_zombie_group_with_malformed_ps_rows(self):
        with patch.object(crash.sys, "platform", "darwin"), \
             patch.object(crash.subprocess, "check_output", return_value="\n101\n101 S extra\n100 Z+\n101 S\n"):
            receipt, _, killpg = self.run_part_b(group_probe=PermissionError())
        self.assertTrue(receipt["pass"])
        self.assertTrue(receipt["restarted_server_exited"])
        self.assertFalse(receipt["forced_cleanup"])
        killpg.assert_called_once_with(100, 0)

    def test_part_b_failure_marks_previous_crash_receipt_incomplete(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            path.write_text(json.dumps(CRASH_RECEIPT))
            with patch.object(crash.a, "arguments", return_value=SimpleNamespace(receipt=path)), \
                 patch.object(crash, "listeners", return_value=[]), \
                 patch.object(crash, "part_a", return_value={"pass": True}), \
                 patch.object(crash.time, "sleep"), \
                 patch.object(crash, "part_b", side_effect=OSError("launch failed")):
                with self.assertRaisesRegex(OSError, "launch failed"):
                    crash.main([])
            self.assertEqual(json.loads(path.read_text()), {"gpu_link_receipt": "incomplete"})

    def test_crash_receipt_is_accepted_by_next_run(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "receipt.json"
            with patch.object(crash.a, "arguments", return_value=SimpleNamespace(receipt=path)), \
                 patch.object(crash, "listeners", return_value=[]), \
                 patch.object(crash, "part_a", return_value={"pass": True}), \
                 patch.object(crash, "part_b", return_value={"pass": True}), \
                 patch.object(crash.time, "sleep"), contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(crash.main([]), 0)
            with crash.clear_receipt(path):
                pass
            self.assertEqual(path.read_bytes(), e2e.INCOMPLETE_RECEIPT)

    def test_crash_final_publish_keeps_replacement(self):
        for swap in ("file", "directory"):
            with self.subTest(swap=swap), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "run" / "receipt.json"
                path.parent.mkdir()
                path.write_text(json.dumps(CRASH_RECEIPT))

                def part_b(_, path=path, swap=swap):
                    replace_receipt(path, swap)
                    return {"pass": True}

                with patch.object(crash.a, "arguments", return_value=SimpleNamespace(receipt=path)), \
                     patch.object(crash, "listeners", return_value=[]), \
                     patch.object(crash, "part_a", return_value={"pass": True}), \
                     patch.object(crash, "part_b", side_effect=part_b), patch.object(crash.time, "sleep"), \
                     contextlib.redirect_stdout(io.StringIO()) as stdout:
                    with self.assertRaisesRegex(SystemExit, "receipt path changed"):
                        crash.main([])
                self.assertTrue(json.loads(stdout.getvalue())["pass"])
                self.assertEqual(path.read_text(), "replacement")

    def test_crash_receipt_path_holding_another_file_is_kept(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "model.gguf"
            path.write_bytes(b"GGUF\x03\x00")
            with patch.object(crash.a, "arguments", return_value=SimpleNamespace(receipt=path)), \
                 patch.object(crash, "part_a") as part_a:
                with self.assertRaisesRegex(SystemExit, "not a GPU Link receipt"):
                    crash.main([])
            part_a.assert_not_called()
            self.assertEqual(path.read_bytes(), b"GGUF\x03\x00")

    def test_restart_passes_only_after_clean_launcher_and_child_exit(self):
        for wait_result, child_exited, expected in (
            (0, True, True),
            (0, False, False),
            (2, True, False),
            (subprocess.TimeoutExpired("launcher", 20), False, False),
        ):
            with self.subTest(wait_result=wait_result, child_exited=child_exited):
                receipt, kill, killpg = self.run_part_b(wait_result=wait_result, child_exited=child_exited)
                self.assertEqual(receipt["pass"], expected)
                self.assertTrue(receipt["restarted_server_exited"])
                self.assertEqual(receipt["forced_cleanup"], not child_exited)
                kill.assert_called_once_with(101, signal.SIGKILL)
                expected_signals = [call(100, 0)]
                if not child_exited:
                    expected_signals.extend([call(100, signal.SIGKILL), call(100, 0)])
                self.assertEqual(killpg.call_args_list, expected_signals)

    def test_forced_cleanup_rechecks_group_and_fails_part_b(self):
        for after_kill, exited in (([None, ProcessLookupError()], True), ([None] * 10, False)):
            with self.subTest(exited=exited):
                sleep = Mock()
                receipt, _, killpg = self.run_part_b(child_exited=False, after_kill=after_kill, sleep=sleep)
                self.assertEqual(receipt["restarted_server_exited"], exited)
                self.assertTrue(receipt["forced_cleanup"])
                self.assertFalse(receipt["pass"])
                self.assertEqual(killpg.call_count, 2 + len(after_kill))
                self.assertEqual(sleep.call_count, 1 if exited else 9)

    def test_group_vanishing_at_sigkill_counts_as_clean_exit(self):
        receipt, _, killpg = self.run_part_b(child_exited=False, kill_result=ProcessLookupError())
        self.assertEqual(killpg.call_args_list, [call(100, 0), call(100, signal.SIGKILL)])
        self.assertTrue(receipt["launcher_stopped"])
        self.assertTrue(receipt["restarted_server_exited"])
        self.assertFalse(receipt["forced_cleanup"])
        self.assertNotIn("teardown_error", receipt)
        self.assertTrue(receipt["pass"])
