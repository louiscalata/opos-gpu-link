"""Launcher guard wiring with in-memory children and no sockets/model runtime."""
import hashlib
import http.client
import json
import queue
import signal
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

import gpu_link_autosetup as setup
import gpu_link_health as health
import gpu_link_worker as worker
import opos_gpu_link as link
from gpu_link_backend import MLX
from test_gpu_link_server_stall import Phone, Source, drive

POPEN = subprocess.Popen

def process(argv, pid=65001):
    child = Mock(spec=POPEN)
    child.pid, child.args, child._child_created = pid, list(argv), True
    child.poll.return_value = None
    def stopped(*_args, **_kwargs):
        child.poll.return_value = 0
        return 0
    child.terminate.side_effect = stopped
    child.send_signal.side_effect = stopped
    child.kill.side_effect = stopped
    child.wait.side_effect = stopped
    return child


def subprocess_with_spawn(**kwargs):
    return SimpleNamespace(**(vars(subprocess) | {"Popen": Mock(**kwargs)}))


class RuntimeFixture(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.old = self.root / "large.gguf"
        self.small = self.root / "small.gguf"
        self.old.write_bytes(b"original")
        self.small.write_bytes(b"tiny")
        self.key = "test-credential-value-with-no-production-access"
        self.alias = setup.ALIAS
        self.rt = setup.Runtime()
        self.rt.key = self.key
        self.rt.args = SimpleNamespace(no_download=True, models_dir=self.root)
        self.argv = setup.server_command("fake-llama", self.old, 18090, "/expired/k", self.alias, "cpu")
        self.child = process(self.argv)
        self.server = setup.LaunchedServer(self.child, 18090, self.root / "server.log", self.alias)
        self.server.launch = dict(argv=tuple(self.argv), env={"SLOT": "preserved"},
                                  options={"cwd": str(self.root)}, model_path=self.old, size=8,
                                  log_path=self.server.log_path, port=18090, alias=self.alias,
                                  process=self.child, pid=self.child.pid, backend="cpu", ctx=8192, profile=None, device=None)
        self.rt.servers = [self.server]
        self.rt.launches = {18090: self.server.launch}
        self.rt.lanes = [dict(id=self.alias, label="Original", maker="Local", url=self.server.base_url + "/v1/chat/completions")]
        self.original = health.Model("Original", 8, self.old, available=True)
        self.candidate = health.Model("Small", 4, self.small,
                                      sha256=hashlib.sha256(b"tiny").hexdigest(), available=True)
        self.rt.models = {self.alias: self.original}
        self.rt.catalog_entries = {"Small": dict(file="small.gguf", label="Small", size=4,
                                                 sha256=self.candidate.sha256)}
        self.rt.fallback_plan = health.FallbackPlan([self.candidate], offline=True)
        self.job = dict(lease="lease-one", question="Same question", partial="")

    def watch_original(self):
        record = self.server.launch
        self.rt.watchdog = health.Watchdog(
            self.rt, process_factory=self.rt._restart_owned, allowed_ports={self.server.port},
            spawn_options={self.server.port: dict(record["options"], env=record["env"])},
            notify=self.rt._watch_event, enabled=True, clock=lambda: 100, backoff=0, free=lambda _port: True,
        )
        return self.rt.watchdog.servers[0]

    def terminal(self, code="garbled"):
        return SimpleNamespace(snapshot=lambda: (b"safe prefix", True, "stop", None, True),
                               error_code=code, close=Mock())

    def test_duplicate_terminal_snapshots_and_transport_resume_count_once(self):
        first = link.RuntimeSource(lambda: self.terminal(), self.rt, self.alias, self.job)
        first.snapshot()
        first.snapshot()
        resumed = link.RuntimeSource(lambda: self.terminal(), self.rt, self.alias, dict(self.job))
        resumed.snapshot()
        self.assertEqual(self.rt.fallback_plan.failure_count(self.alias, self.job["question"]), 1)

    def test_completed_mlx_answer_stays_successful_if_server_exits_afterward(self):
        self.rt.model_backend = MLX
        self.child.poll.return_value = 1
        source = link.RuntimeSource(lambda: Source("Complete answer", error=False),
                                    self.rt, self.alias, self.job)
        self.assertFalse(source.snapshot()[-1])
        self.assertFalse(source.terminal_crash)

    def test_fallback_failure_during_garbled_drain_preserves_safe_prefix(self):
        self.rt.record_failure(self.alias, self.job, "garbled")
        job = dict(self.job, lease="lease-two")
        finished = threading.Event()
        original = self.rt.record_failure

        def fallback(lane, question, _candidate):
            with self.rt.state_lock:
                self.rt.fallback_plan.replacement_failed(lane, question, original_running=False)
                self.rt.pending.discard(lane)
            finished.set()

        def record_and_wait(*args):
            status = original(*args)
            self.assertEqual(status, "swapping")
            self.assertTrue(finished.wait(2))
            return status

        prefix = b"safe text " * 160
        stream = SimpleNamespace(snapshot=lambda: (prefix, True, "stop", None, True),
                                 error_code="garbled", close=Mock())
        phone = Phone()
        phone.state, phone.lease = "answering", job["lease"]
        source = link.RuntimeSource(lambda: stream, self.rt, self.alias, job)
        answer = worker.AnswerWorker(phone, lambda _job: source, emit=lambda _line: None)
        answer.job, answer.source = job, source
        with patch.object(self.rt, "_fallback", side_effect=fallback), \
                patch.object(self.rt, "record_failure", side_effect=record_and_wait):
            answer._post()
            answer._status()
            self.assertEqual(phone.state, "answering")
            while answer.offset < len(prefix):
                answer._post()
                answer._status()
        for thread in self.rt.fallback_threads:
            thread.join(2)
            self.assertFalse(thread.is_alive())
        self.assertEqual(phone.text.encode(), prefix)
        self.assertEqual(phone.state, "failed")
        self.assertEqual(phone.errors, ["fallback_failed"])

    def test_two_leases_same_question_offer_one_swap(self):
        with patch.object(self.rt, "_fallback") as fallback:
            self.rt.record_failure(self.alias, self.job, "garbled")
            self.rt.record_failure(self.alias, dict(self.job, lease="lease-two"), "stream_error")
            self.rt.fallback_threads[-1].join(1)
            fallback.assert_called_once_with(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.failure_count(self.alias, self.job["question"]), 2)

    def test_failure_to_start_fallback_thread_finishes_lane_and_shutdown(self):
        with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
            self.rt.record_failure(self.alias, self.job, "garbled")
            status = self.rt.record_failure(self.alias, dict(self.job, lease="second"), "garbled")
        self.assertEqual(status, "fallback_failed")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_threads, [])
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        build = Mock(return_value=self.terminal())
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        source.snapshot()
        build.assert_called_once()
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback_failed")
        self.assertEqual(link.runtime_event_line(self.rt.held_events[-1]),
                         "This answer stopped. Original model remains available.")
        self.rt.stop_supervision()

    def test_failure_to_start_fallback_thread_leaves_given_up_lane_terminal(self):
        watched = self.watch_original()
        watched.gave_up = True
        with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
            self.rt.record_failure(self.alias, self.job, "garbled")
            self.rt.record_failure(self.alias, dict(self.job, lease="second"), "garbled")
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertNotIn(self.alias, self.rt.pending)
        self.rt.stop_supervision()

    def test_thread_start_failure_does_not_wait_for_watchdog_lock(self):
        entered, release, expired = threading.Event(), threading.Event(), threading.Event()

        def hold_lock():
            with self.rt.lock:
                entered.set()
                if not release.wait(2):
                    expired.set()

        holder = threading.Thread(target=hold_lock)
        holder.start()
        self.assertTrue(entered.wait(2))
        try:
            with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
                self.rt.record_failure(self.alias, self.job, "garbled")
                status = self.rt.record_failure(self.alias, dict(self.job, lease="second"), "garbled")
            self.assertEqual(status, "start_deferred")
            self.assertIn(self.alias, self.rt.pending)
            self.assertFalse(expired.is_set())
        finally:
            release.set()
            holder.join(2)
        self.rt.resolve_start_failures()
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.start_failures, {})
        self.assertFalse(link._status_is_error(link.runtime_event_line(self.rt.held_events[-1])))
        build = Mock(return_value=self.terminal())
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        source.snapshot()
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        build.assert_called_once()

    def test_deferred_nonrecoverable_failure_waits_for_resolution(self):
        self.rt.record_failure(self.alias, self.job, "garbled")
        entered, release = threading.Event(), threading.Event()

        def hold_lock():
            with self.rt.lock:
                entered.set()
                release.wait(2)

        holder = threading.Thread(target=hold_lock)
        holder.start()
        self.assertTrue(entered.wait(2))
        source = link.RuntimeSource(lambda: self.terminal("garbled"), self.rt, self.alias,
                                    dict(self.job, lease="second"))
        try:
            with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
                self.assertFalse(source.snapshot()[-1])
                self.assertIn(self.alias, self.rt.pending)
        finally:
            release.set()
            holder.join(2)
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        self.assertFalse(link._status_is_error(link.runtime_event_line(self.rt.held_events[-1])))

    def test_stopping_discards_deferred_start_without_error_event(self):
        self.rt.start_failures[self.alias] = self.job["question"]
        self.rt.pending.add(self.alias)
        self.rt.stopping.set()
        self.rt.resolve_start_failures()
        self.assertEqual(self.rt.start_failures, {})
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.held_events, [])

    def test_shutdown_during_deferred_inspection_does_not_report_error(self):
        self.rt.start_failures[self.alias] = self.job["question"]
        self.rt.pending.add(self.alias)

        def stop_during_inspection(_server, _record):
            self.rt.stopping.set()
            return True

        with patch.object(self.rt, "_owns", side_effect=stop_during_inspection):
            self.rt.resolve_start_failure(self.alias)
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.start_failures, {})
        self.assertEqual(self.rt.held_events, [])

    def test_deferred_policy_error_does_not_leave_lane_pending(self):
        self.rt.start_failures[self.alias] = self.job["question"]
        self.rt.pending.add(self.alias)
        with patch.object(self.rt.fallback_plan, "replacement_failed", side_effect=TypeError("policy error")):
            self.rt.resolve_start_failure(self.alias)
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.start_failures, {})
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(self.rt.held_events[-1]["reason"], "quarantine")
        self.child.send_signal.assert_called_once()
        self.assertIsNotNone(self.child.poll())

    def test_deferred_policy_error_does_not_signal_unowned_process(self):
        self.rt.start_failures[self.alias] = self.job["question"]
        self.rt.pending.add(self.alias)
        self.child.pid = 41484
        with patch.object(self.rt.fallback_plan, "replacement_failed", side_effect=TypeError("policy error")):
            self.rt.resolve_start_failure(self.alias)
        self.child.send_signal.assert_not_called()
        self.child.terminate.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual([event["status"] for event in self.rt.held_events[-2:]],
                         ["ownership_refused", "supervisor_error"])

    def test_deferred_policy_error_releases_and_stops_watched_original(self):
        self.watch_original()
        self.rt.start_failures[self.alias] = self.job["question"]
        self.rt.pending.add(self.alias)
        with patch.object(self.rt.fallback_plan, "replacement_failed", side_effect=TypeError("policy error")):
            self.rt.resolve_start_failure(self.alias)
        self.assertEqual(self.rt.watchdog.servers, [])
        self.child.send_signal.assert_called_once()
        self.assertIsNotNone(self.child.poll())
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")

    def test_immediate_start_failure_waits_for_scheduled_restart(self):
        watched = self.watch_original()
        watched.next_restart = 100
        self.rt.record_failure(self.alias, self.job, "garbled")
        source = link.RuntimeSource(lambda: self.terminal("garbled"), self.rt, self.alias,
                                    dict(self.job, lease="second"))
        with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
            self.assertFalse(source.snapshot()[-1])
        self.assertIn(self.alias, self.rt.pending)
        self.rt._watch_event({"port": self.server.port, "status": "restarted"})
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")

    def test_failure_to_start_fallback_thread_waits_for_scheduled_restart(self):
        watched = self.watch_original()
        watched.next_restart = 100
        with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
            self.rt.record_failure(self.alias, self.job, "garbled")
            status = self.rt.record_failure(self.alias, dict(self.job, lease="second"), "garbled")
        self.assertEqual(status, "restarting")
        self.assertIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback_failed")
        self.rt._watch_event({"port": self.server.port, "status": "restarted"})
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")

    def test_failure_to_start_fallback_thread_waits_for_unnoticed_exit(self):
        watched = self.watch_original()
        self.assertIsNone(watched.next_restart)
        self.child.poll.return_value = 1
        with patch.object(threading.Thread, "start", side_effect=RuntimeError("thread unavailable")):
            self.rt.record_failure(self.alias, self.job, "garbled")
            status = self.rt.record_failure(self.alias, dict(self.job, lease="second"), "garbled")
        self.assertEqual(status, "restarting")
        self.assertIn(self.alias, self.rt.pending)
        with patch.object(self.rt.watchdog, "process_factory", return_value=process(self.argv, 65002)):
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restarted")
        self.assertNotIn(self.alias, self.rt.pending)

    def test_pending_replacement_keeps_lane_warming_without_counting(self):
        self.rt.pending.add(self.alias)
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, self.job)
        self.assertTrue(source.warming)
        self.assertFalse(source.snapshot()[-1])
        build.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.failure_count(self.alias, self.job["question"]), 0)

    def test_swap_state_does_not_build_source_before_pending_is_set(self):
        for _ in range(2):
            self.rt.fallback_plan.record_failure(self.alias, self.job["question"], self.original, "garbled")
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapping")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, self.job)
        self.assertFalse(source.snapshot()[-1])
        build.assert_not_called()

    def test_advertisement_acceptance_gates_new_extra_source(self):
        accepted = [False]
        build = Mock(return_value=self.terminal())
        source = link.RuntimeSource(build, self.rt, self.alias, self.job, lambda: accepted[0])
        source.snapshot()
        build.assert_not_called()
        accepted[0] = True
        source.snapshot()
        build.assert_called_once()

    def test_cancelled_source_does_not_count(self):
        source = link.RuntimeSource(lambda: self.terminal(), self.rt, self.alias, self.job)
        source.close()
        source.snapshot()
        self.assertEqual(self.rt.fallback_plan.failure_count(self.alias, self.job["question"]), 0)

    def test_stopping_preserves_existing_stream_bytes(self):
        stream = SimpleNamespace(snapshot=lambda: (b"already streamed", False, "stop", None, False),
                                 close=Mock())
        source = link.RuntimeSource(lambda: stream, self.rt, self.alias, self.job)
        self.assertEqual(source.snapshot()[0], b"already streamed")
        self.rt.stopping.set()
        self.assertEqual(source.snapshot(), (b"already streamed", False, "stop", None, False))

    def test_server_and_constructor_failures_have_policy_reasons(self):
        with patch.object(self.rt, "record_failure") as record:
            source = link.RuntimeSource(lambda: self.terminal("server"), self.rt, self.alias, self.job)
            source.snapshot()
            self.assertEqual(record.call_args.args[-1], "stream_error")
            build = Mock(side_effect=OSError("fake start failure"))
            link.RuntimeSource(build, self.rt, self.alias, self.job).snapshot()
            self.assertEqual(record.call_args.args[-1], "model_start")

    def test_crash_is_counted_once_for_active_attempt(self):
        streaming = SimpleNamespace(snapshot=lambda: (b"", False, "stop", None, False), close=Mock())
        source = link.RuntimeSource(lambda: streaming, self.rt, self.alias, self.job)
        source.snapshot()
        self.rt.crashes[self.alias] = 1
        with patch.object(self.rt, "record_failure") as record:
            self.assertTrue(source.snapshot()[-1])
            source.snapshot()
            record.assert_called_once_with(self.alias, self.job, "crash")

    def test_secure_restart_recreates_key_append_log_and_preserves_spawn(self):
        self.server.log_path.write_bytes(b"earlier\n")
        seen = {}
        def spawn(argv, **options):
            key_path = Path(argv[argv.index("--api-key-file") + 1])
            seen.update(key_path=key_path, mode=key_path.stat().st_mode & 0o777,
                        key=key_path.read_text(), options=options, argv=list(argv))
            options["stdout"].write(b"restart\n")
            return process(argv, 65002)
        with patch.object(setup.subprocess, "Popen", side_effect=spawn), patch.object(setup, "wait_healthy", return_value=True):
            result = self.rt._restart_owned(self.argv)
        self.assertEqual(seen["mode"], 0o600)
        self.assertEqual(seen["key"], self.key + "\n")
        self.assertNotIn(self.key, " ".join(seen["argv"]))
        self.assertEqual(seen["options"]["env"], {"SLOT": "preserved"})
        self.assertEqual(seen["options"]["cwd"], str(self.root))
        self.assertFalse(seen["key_path"].exists())
        self.assertEqual(self.server.log_path.read_bytes(), b"earlier\nrestart\n")
        self.assertIs(self.rt.launches[18090]["process"], result)
        self.assertEqual(result.args, self.argv)

    def test_failed_restart_cleans_new_child_and_key(self):
        child = process(self.argv, 65002)
        paths = []
        def spawn(argv, **_options):
            paths.append(Path(argv[argv.index("--api-key-file") + 1]))
            return child
        with patch.object(setup.subprocess, "Popen", side_effect=spawn), patch.object(setup, "wait_healthy", return_value=False):
            with self.assertRaises(OSError):
                self.rt._restart_owned(self.argv)
        child.send_signal.assert_called_once()
        self.assertFalse(paths[0].exists())

    def test_shutdown_cancels_and_joins_before_child_and_key_cleanup(self):
        order = []
        self.rt.supervisor = SimpleNamespace(join=lambda: order.append(("join", self.rt.stopping.is_set(), self.rt.key)))
        self.server.stop = lambda: order.append(("stop", self.rt.stopping.is_set(), self.rt.key))
        self.rt.stop()
        self.assertEqual([item[0] for item in order], ["join", "stop"])
        self.assertTrue(all(item[1] and item[2] == self.key for item in order))
        self.assertIsNone(self.rt.key)

    def test_shutdown_refuses_tampered_process(self):
        foreign = process(self.argv, 65003)
        self.server.process = foreign
        self.rt.stop()
        foreign.send_signal.assert_not_called()
        foreign.terminate.assert_not_called()

    def test_shutdown_refuses_tampered_pid(self):
        self.child.pid = 41484
        self.rt.stop()
        self.child.send_signal.assert_not_called()
        self.child.terminate.assert_not_called()

    def test_accepted_advertisement_captures_sent_revision_before_concurrent_swap(self):
        models = [dict(id=self.alias, label="Original", maker="Local", gpu=None)]
        sent = []
        def send(_method, _target, body):
            sent.append(json.loads(body))
            with self.rt.state_lock:
                self.rt.lanes[0]["label"] = "Small (fallback for Original)"
                self.rt.revision += 1
            return 200, {"accepted": 1}
        enabled, revision = link.advertise_runtime_models(SimpleNamespace(send=send), models, self.rt)
        self.assertTrue(enabled)
        self.assertEqual(revision, 0)
        self.assertEqual(self.rt.revision, 1)
        self.assertEqual(sent[0]["models"][0]["label"], "Original")

    def test_rejected_advertisement_is_not_accepted(self):
        pc = SimpleNamespace(send=lambda *_args: (500, {"error": "request"}))
        with self.assertRaises(link.ToolError):
            link.advertise_runtime_models(pc, [], self.rt)

    def test_smaller_fallback_updates_same_slot_after_ready(self):
        self.watch_original()
        child = process(self.argv, 65002)
        events = []
        self.rt.listen(events.append)
        with patch.object(setup, "subprocess", subprocess_with_spawn(return_value=child)), patch.object(setup, "wait_healthy", return_value=True), patch.object(health, "port_available", return_value=True):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.lane(self.alias)["label"], "Small (fallback for Original)")
        self.assertEqual(self.server.port, 18090)
        self.assertIs(self.server.process, child)
        self.assertEqual(self.rt.launches[18090]["model_path"], self.small)
        watched, = self.rt.watchdog.servers
        self.assertIs(watched.process, child)
        self.assertTrue(self.rt.watchdog.owns(watched))
        self.assertEqual(events[-1]["status"], "fallback")
        self.assertEqual(events[-1]["model"], "Original")  # names the replaced model, not "Small"
        self.assertNotIn(self.key, repr(events))

    def test_fallback_event_is_ordered_with_watchdog_events(self):
        self.rt.lock = threading.Lock()
        self.watch_original()
        replacement = process(self.argv, 65002)
        observed = []
        self.rt.listen(lambda event: observed.append((event["status"], self.rt.lock.locked())))
        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True)):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(observed[-1], ("fallback", True))

    def test_bookkeeping_error_after_adoption_keeps_owned_replacement_and_label(self):
        self.watch_original()
        replacement = process(self.argv, 65002)
        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True),
              patch.object(self.rt.fallback_plan, "adopted", side_effect=TypeError("bookkeeping failed"))):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIs(self.server.process, replacement)
        self.assertEqual(self.rt.watchdog.servers, [])
        self.assertEqual(self.rt.launches[self.server.port]["model_path"], self.small)
        self.assertEqual(self.rt.models[self.alias], self.original)
        self.assertEqual(self.rt.lane(self.alias)["label"], "Original")
        self.assertEqual(self.rt.revision, 0)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(self.rt.held_events[-1]["status"], "supervisor_error")
        self.assertNotIn(self.alias, self.rt.pending)
        replacement.send_signal.assert_called_once()
        self.assertIsNotNone(replacement.poll())
        self.rt._watch_event({"port": self.server.port, "status": "restarted"})
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(self.rt.held_events[-1]["status"], "supervisor_error")
        self.assertFalse(self.rt.lead_recovered())
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        build.assert_not_called()

    def test_transient_bookkeeping_error_finishes_adoption(self):
        self.watch_original()
        replacement = process(self.argv, 65002)
        adopted = self.rt.fallback_plan.adopted
        calls = []

        def fail_once(lane):
            calls.append(lane)
            if len(calls) == 1:
                raise TypeError("temporary bookkeeping failure")
            adopted(lane)

        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True),
              patch.object(self.rt.fallback_plan, "adopted", side_effect=fail_once)):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(calls, [self.alias, self.alias])
        self.assertIs(self.server.process, replacement)
        self.assertTrue(self.rt.watchdog.owns(self.rt.watchdog.servers[0]))
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapped")
        self.assertEqual(self.rt.lane(self.alias)["label"], "Small (fallback for Original)")
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback")
        self.assertEqual(self.rt.held_events[-1]["model"], "Original")
        self.assertEqual(self.rt.revision, 1)
        self.assertNotIn(self.alias, self.rt.pending)
        build = Mock(return_value=self.terminal())
        link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question")).snapshot()
        build.assert_called_once()

    def test_quarantine_does_not_stop_child_if_watchdog_refuses_release(self):
        self.watch_original()
        replacement = process(self.argv, 65002)
        release = self.rt.watchdog.release
        calls = []

        def refuse_replacement(server):
            calls.append(server.process)
            if server.process is replacement:
                raise ValueError("ownership changed")
            return release(server)

        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True),
              patch.object(self.rt.watchdog, "release", side_effect=refuse_replacement),
              patch.object(self.rt.fallback_plan, "adopted", side_effect=TypeError("bookkeeping failed"))):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(calls, [self.child, replacement])
        replacement.send_signal.assert_not_called()
        replacement.terminate.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual([event["status"] for event in self.rt.held_events[-2:]],
                         ["ownership_refused", "supervisor_error"])

    def test_partial_publication_failure_restores_advertised_metadata(self):
        self.watch_original()
        replacement = process(self.argv, 65002)
        candidate = self.candidate

        class FailingModels(dict):
            def __setitem__(self, key, value):
                super().__setitem__(key, value)
                if value == candidate:
                    raise TypeError("partial publication")

        self.rt.models = FailingModels(self.rt.models)
        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True)):
            self.rt._fallback(self.alias, self.job["question"], candidate)
        self.assertIs(self.server.process, replacement)
        self.assertEqual(self.rt.models[self.alias], self.original)
        self.assertEqual(self.rt.lane(self.alias)["label"], "Original")
        self.assertEqual(self.rt.revision, 0)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.rt._watch_event({"port": self.server.port, "status": "restarted"})
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(self.rt.held_events[-1]["status"], "supervisor_error")

    def test_fallback_keeps_suffix_for_normalized_model(self):
        candidate = health.Model("LFM2-2.6B", 4, self.small,
                                 sha256=self.candidate.sha256, available=True)
        child = process(self.argv, 65002)
        with (
            patch.object(setup, "subprocess", subprocess_with_spawn(return_value=child)),
            patch.object(setup, "wait_healthy", return_value=True),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], candidate)
        label = "LFM2 2.6B (baseline) (fallback for Original)"
        self.assertEqual(self.rt.lane(self.alias)["lead_label"], label)
        self.assertEqual(setup.served_model_label(label), label)

    def test_verified_local_fallback_needs_no_catalog_row(self):
        self.rt.catalog_entries.clear()
        replacement = process(self.argv, 65002)
        with (
            patch.object(setup.subprocess, "Popen", return_value=replacement),
            patch.object(setup, "ensure_model") as download,
            patch.object(setup, "wait_healthy", return_value=True),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        download.assert_not_called()
        self.assertIs(self.server.process, replacement)
        self.assertEqual(self.rt.lane(self.alias)["label"], "Small (fallback for Original)")

    def test_fallback_label_shortens_long_names(self):
        self.assertEqual(setup._fallback_label_part("Small model with a longer name"), "Small model with a...")
        self.assertEqual(setup._fallback_label_part("LongUnbrokenModelIdentifier"), "LongUnbrokenModelIde...")

    def test_offline_missing_candidate_never_downloads_or_launches(self):
        candidate = health.Model("Small", 4, sha256=self.candidate.sha256)
        for no_download, offline in ((True, False), (False, True)):
            with (
                self.subTest(no_download=no_download, offline=offline),
                patch.object(self.rt.args, "no_download", no_download),
                patch.object(setup, "is_offline", return_value=offline),
                patch.object(setup, "ensure_model", wraps=setup.ensure_model) as ensure,
                patch.object(setup, "download") as download,
                patch.object(setup.subprocess, "Popen") as spawn,
            ):
                self.rt._fallback(self.alias, self.job["question"], candidate)
                self.assertFalse(ensure.call_args.args[-1])
                download.assert_not_called()
                spawn.assert_not_called()
                self.assertEqual(link.runtime_event_line(self.rt.held_events[-1]),
                                 "Error: The replacement model is missing, and downloads are disabled.")

    def test_catalog_miss_and_download_failure_have_their_own_errors(self):
        candidate = health.Model("Small", 4, sha256=self.candidate.sha256)
        for entries, line, downloads in (
            ({}, "Error: The replacement model is not in the model catalog.", 0),
            (self.rt.catalog_entries, "Error: Could not download the replacement model.", 1),
        ):
            with (
                self.subTest(catalog_present=bool(entries)),
                patch.object(self.rt, "catalog_entries", entries),
                patch.object(self.rt.args, "no_download", False),
                patch.object(setup, "is_offline", return_value=False),
                patch.object(setup, "ensure_model", side_effect=OSError("download failed")) as ensure,
            ):
                self.rt._fallback(self.alias, self.job["question"], candidate)
                self.assertEqual(link.runtime_event_line(self.rt.held_events[-1]), line)
                self.assertEqual(ensure.call_count, downloads)
        self.child.send_signal.assert_not_called()

    def test_truncated_catalog_download_ends_swap_and_preserves_original(self):
        candidate = health.Model("Small", 4, sha256=self.candidate.sha256)
        self.rt.fallback_plan = health.FallbackPlan([], [candidate], offline=False)
        self.rt.args.no_download = False
        with (patch.object(setup, "is_offline", return_value=False),
              patch.object(setup, "ensure_model", side_effect=http.client.IncompleteRead(b"partial", 10)),
              patch.object(setup, "subprocess", subprocess_with_spawn()) as subprocess_mock):
            for lease in ("first", "second"):
                self.rt.record_failure(self.alias, dict(self.job, lease=lease), "garbled")
            self.rt.fallback_threads[-1].join(2)
            self.assertFalse(self.rt.fallback_threads[-1].is_alive())
            subprocess_mock.Popen.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        self.assertTrue(self.rt.fallback_plan.refuses(self.alias, self.job["question"]))
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.held_events[-1]["reason"], "download")
        self.assertIs(self.server.process, self.child)
        self.child.send_signal.assert_not_called()

    def test_unverified_fallback_leaves_original_under_watch(self):
        watched = self.watch_original()
        question = self.job["question"]
        for _ in range(2):
            self.rt.fallback_plan.record_failure(self.alias, question, self.original, "garbled")
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, question, self.candidate)
        self.assertTrue(self.rt.watchdog.owns(watched))
        self.child.send_signal.assert_not_called()
        event = self.rt.held_events[-1]
        self.assertEqual(event["status"], "fallback_failed")
        self.assertEqual(link.runtime_event_line(event),
                         "Error: The replacement model file is missing or could not be verified.")
        repeat = Mock()
        refused = link.RuntimeSource(repeat, self.rt, self.alias, self.job)
        self.assertTrue(refused.snapshot()[-1])
        self.assertEqual(refused.error_code, "fallback_failed")
        repeat.assert_not_called()
        fresh = Mock(return_value=self.terminal())
        link.RuntimeSource(fresh, self.rt, self.alias, dict(self.job, question="New question")).snapshot()
        fresh.assert_called_once()
        self.assertEqual(self.rt.fallback_threads, [])

    def test_verified_fallback_rechecks_shutdown(self):
        self.rt.watchdog = Mock()

        def verify(*_args):
            self.rt.stopping.set()
            return True

        with patch.object(setup, "verified_file", side_effect=verify):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.rt.watchdog.release.assert_not_called()
        self.child.send_signal.assert_not_called()
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback_failed")

    def test_verified_fallback_rechecks_ownership(self):
        self.rt.watchdog = Mock(servers=[])
        foreign = process(self.argv, 65002)

        def verify(*_args):
            self.server.process = foreign
            return True

        with patch.object(setup, "verified_file", side_effect=verify):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.rt.watchdog.release.assert_not_called()
        self.child.send_signal.assert_not_called()
        foreign.send_signal.assert_not_called()
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback_failed")

    def test_fallback_replaces_original_restarted_during_verification(self):
        self.watch_original()
        restarted = process(self.argv, 65002)
        replacement = process(self.argv, 65003)
        original_launch = self.server.launch
        verify_file = setup.verified_file
        fake_subprocess = subprocess_with_spawn(side_effect=[restarted, replacement])

        def verify(*args):
            self.child.poll.return_value = 1
            with self.rt.lock:
                events = self.rt.watchdog.tick()
            self.assertEqual([event["status"] for event in events], ["restart_pending", "restarted"])
            self.assertIs(self.server.process, restarted)
            self.assertIs(original_launch["process"], restarted)
            return verify_file(*args)

        with (
            patch.object(setup, "verified_file", side_effect=verify),
            patch.object(setup, "subprocess", fake_subprocess),
            patch.object(setup, "wait_healthy", return_value=True),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.child.send_signal.assert_not_called()
        restarted.send_signal.assert_called_once()
        self.assertIs(self.rt.launches[self.server.port]["process"], replacement)
        watched, = self.rt.watchdog.servers
        self.assertIs(watched.process, replacement)
        self.assertTrue(self.rt.watchdog.owns(watched))
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback")

    def test_failed_replacement_restores_given_up_original_and_stays_terminal(self):
        watched = self.watch_original()
        watched.attempts.extend([95, 96, 97])
        watched.gave_up = True
        self.rt.fallback_plan.record_failure(self.alias, "q", self.original, "garbled")
        self.rt.fallback_plan.record_failure(self.alias, "q", self.original, "garbled")
        replacement = process(self.argv, 65002)
        with (
            patch.object(setup, "wait_healthy", return_value=False),
            patch.object(setup.subprocess, "Popen", return_value=replacement) as spawn,
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, "q", self.candidate)
            self.assertIs(self.rt.watchdog.servers[0], watched)
            self.assertTrue(self.rt.watchdog.owns(watched))
            self.assertTrue(watched.gave_up)
            self.assertEqual(list(watched.attempts), [95, 96, 97])
            self.assertEqual(self.rt.watchdog.tick(), [])
            spawn.assert_called_once()
        replacement.send_signal.assert_called_once()
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, self.job)
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")
        build.assert_not_called()

    def test_stop_failure_restores_live_given_up_original_as_terminal(self):
        watched = self.watch_original()
        watched.gave_up = True
        with patch.object(self.server, "stop", side_effect=subprocess.TimeoutExpired("fake-llama", 3)):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIsNone(self.child.poll())
        self.assertTrue(self.rt.watchdog.owns(watched))
        self.assertTrue(watched.gave_up)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")
        build.assert_not_called()

    def test_rejected_replacement_keeps_original_launch_for_watchdog_restart(self):
        watched = self.watch_original()
        for _ in range(2):
            self.rt.fallback_plan.record_failure(self.alias, self.job["question"], self.original, "garbled")
        replacement = process(self.argv, 65002)
        restarted = process(self.argv, 65003)
        original_launch = self.server.launch
        lock = self.rt.lock
        watchdog = self.rt.watchdog

        def ready_during_restart(child, **_kwargs):
            if child.process is restarted:
                self.assertIn(self.alias, self.rt.pending)
                self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
                for question in (self.job["question"], "New question"):
                    build = Mock()
                    source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question=question))
                    self.assertEqual(source.snapshot(), (b"", False, "stop", None, False))
                    self.assertTrue(source.warming)
                    build.assert_not_called()
            return True

        class TickOnUnlock:
            def __enter__(self):
                lock.acquire()

            def __exit__(self, *_exc):
                lock.release()
                with lock:
                    if watchdog.owns(watched) and watched.process.poll() is not None:
                        watchdog.tick()

        with (
            patch.object(self.rt, "lock", TickOnUnlock()),
            patch.object(setup.subprocess, "Popen", side_effect=[replacement, restarted]),
            patch.object(setup, "wait_healthy", side_effect=ready_during_restart) as ready,
            patch.object(health, "port_available", return_value=True),
            patch.object(self.rt.watchdog, "adopt", side_effect=ValueError("replacement refused")),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
            self.assertIs(self.rt.launches[self.server.port], original_launch)
            self.assertEqual([event["status"] for event in self.rt.held_events],
                             ["fallback_failed", "restart_pending", "restarted"])
            self.assertIs(self.server.process, restarted)
            self.assertIs(ready.call_args.args[0].process, restarted)
        self.assertTrue(self.rt.watchdog.owns(watched))
        replacement.send_signal.assert_called_once()
        repeat = Mock()
        refused = link.RuntimeSource(repeat, self.rt, self.alias, dict(self.job, lease="lease-two"))
        self.assertTrue(refused.snapshot()[-1])
        self.assertEqual(refused.error_code, "fallback_failed")
        repeat.assert_not_called()
        fresh = Mock(return_value=self.terminal())
        second_job = dict(self.job, question="New question")
        second = link.RuntimeSource(fresh, self.rt, self.alias, second_job)
        self.assertTrue(second.snapshot()[-1])
        self.assertEqual(second.error_code, "fallback_failed")
        fresh.assert_called_once()
        repeat_new = Mock()
        self.assertTrue(link.RuntimeSource(repeat_new, self.rt, self.alias, second_job).snapshot()[-1])
        repeat_new.assert_not_called()
        third = Mock(return_value=self.terminal())
        link.RuntimeSource(third, self.rt, self.alias, dict(self.job, question="Third question")).snapshot()
        third.assert_called_once()
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        self.assertEqual(self.rt.fallback_threads, [])

    def test_busy_fallback_port_restores_original_watch(self):
        watched = self.watch_original()
        restarted = process(self.argv, 65002)
        with (
            patch.object(health, "port_available", return_value=False),
            patch.object(setup.subprocess, "Popen", return_value=restarted) as spawn,
            patch.object(setup, "wait_healthy", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
            spawn.assert_not_called()
            self.child.send_signal.assert_called_once()
            self.assertIs(self.server.process, self.child)
            self.assertTrue(self.rt.watchdog.owns(watched))
            self.assertEqual(self.rt.held_events[-1]["status"], "restart_pending")
            self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
            self.assertTrue(watched.deliberately_stopped)
            watched.attempts.extend([95, 96, 97])
            with self.rt.lock:
                self.rt.watchdog.tick()
        self.assertEqual(list(watched.attempts), [95, 96, 97])
        self.assertFalse(watched.deliberately_stopped)
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertIs(self.server.process, restarted)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["fallback_failed", "restart_pending", "restarted"])

    def test_failed_restart_keeps_lane_pending_until_watchdog_gives_up(self):
        watched = self.watch_original()
        watched.attempts.extend([95, 96, 97])
        replacement = process(self.argv, 65002)
        with (
            patch.object(setup.subprocess, "Popen", side_effect=[replacement, OSError("restart failed")]),
            patch.object(setup, "wait_healthy", return_value=False),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restart_failed")
            event = self.rt.held_events[-1]
            self.assertEqual(event["status"], "restart_failed")
            self.assertEqual(link.runtime_event_line(event),
                             "Model server restart attempt for Original failed.")
            self.assertIn(self.alias, self.rt.pending)
            self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "gave_up")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(list(watched.attempts), [95, 96, 97])

    def test_failed_restart_retries_while_lane_stays_warming(self):
        watched = self.watch_original()
        replacement = process(self.argv, 65002)
        restarted = process(self.argv, 65003)
        with (
            patch.object(setup.subprocess, "Popen", side_effect=[replacement, OSError("restart failed"), restarted]),
            patch.object(setup, "wait_healthy", side_effect=[False, True]),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restart_failed")
            self.assertIn(self.alias, self.rt.pending)
            self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
            for question in (self.job["question"], "New question"):
                build = Mock()
                source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question=question))
                self.assertEqual(source.snapshot(), (b"", False, "stop", None, False))
                self.assertTrue(source.warming)
                build.assert_not_called()
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restarted")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        self.assertEqual(list(watched.attempts), [100])
        build = Mock(return_value=self.terminal())
        link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question")).snapshot()
        build.assert_called_once()

    def test_already_dead_original_gets_one_restart_notice(self):
        watched = self.watch_original()
        self.child.poll.return_value = 1
        replacement = process(self.argv, 65002)
        restarted = process(self.argv, 65003)
        with (
            patch.object(setup.subprocess, "Popen", side_effect=[replacement, restarted]),
            patch.object(setup, "wait_healthy", side_effect=[False, True]),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
            self.assertEqual([event["status"] for event in self.rt.held_events],
                             ["fallback_failed", "restart_pending"])
            self.assertEqual(link.runtime_event_line(self.rt.held_events[0]),
                             "Error: The replacement for Original did not start. Check its log.")
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restarted")
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["fallback_failed", "restart_pending", "restarted"])
        self.assertEqual(list(watched.attempts), [100])

    def test_previous_restart_notice_is_not_repeated_after_failed_swap(self):
        watched = self.watch_original()
        self.child.poll.return_value = 1
        self.rt.watchdog.backoff = 10
        self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restart_pending")
        replacement = process(self.argv, 65002)
        with (
            patch.object(setup.subprocess, "Popen", return_value=replacement),
            patch.object(setup, "wait_healthy", return_value=False),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed"])
        self.assertIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
        self.assertIsNotNone(watched.next_restart)

    def test_failed_file_check_keeps_lane_warming_through_scheduled_restart(self):
        self.watch_original()
        self.child.poll.return_value = 1
        self.rt.watchdog.backoff = 10
        self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restart_pending")
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed"])
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertEqual(source.snapshot(), (b"", False, "stop", None, False))
        build.assert_not_called()
        restarted = process(self.argv, 65002)
        self.rt.watchdog.clock = lambda: 110
        with (
            patch.object(setup.subprocess, "Popen", return_value=restarted),
            patch.object(setup, "wait_healthy", return_value=True),
        ):
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restarted")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        build = Mock(return_value=self.terminal())
        link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question")).snapshot()
        build.assert_called_once()

    def test_failed_file_check_waits_for_restart_scheduled_on_live_original(self):
        watched = self.watch_original()
        watched.ready_after = 0
        self.rt.watchdog.backoff = 10
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            self.rt.watchdog.tick()
        self.assertEqual(watched.next_restart, 110)
        self.assertIsNone(self.child.poll())
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed"])
        self.assertIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
        restarted = process(self.argv, 65002)
        self.rt.watchdog.clock = lambda: 110
        with (
            patch.object(setup.subprocess, "Popen", return_value=restarted),
            patch.object(setup, "wait_healthy", return_value=True),
        ):
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restarted")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")

    def test_stop_timeout_waits_for_restart_scheduled_on_live_original(self):
        watched = self.watch_original()
        watched.ready_after = 0
        self.rt.watchdog.backoff = 10
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            self.rt.watchdog.tick()
        self.assertEqual(watched.next_restart, 110)
        stopped = self.child.wait.side_effect
        self.child.send_signal.side_effect = self.child.kill.side_effect = None
        self.child.wait.side_effect = subprocess.TimeoutExpired("fake-llama", 5)
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIsNone(self.child.poll())
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed"])
        self.assertIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertEqual(source.snapshot(), (b"", False, "stop", None, False))
        build.assert_not_called()
        self.child.wait.side_effect = stopped
        restarted = process(self.argv, 65002)
        self.rt.watchdog.clock = lambda: 110
        with (
            patch.object(setup.subprocess, "Popen", return_value=restarted),
            patch.object(setup, "wait_healthy", return_value=True),
        ):
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restarted")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")

    def test_persistent_stop_timeout_ends_warming_with_terminal_failure(self):
        watched = self.watch_original()
        watched.ready_after = 0
        self.rt.watchdog.backoff = 1
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            self.rt.watchdog.tick()
        self.assertEqual(watched.next_restart, 101)
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIn(self.alias, self.rt.pending)
        self.child.terminate.side_effect = self.child.kill.side_effect = None
        self.child.wait.side_effect = subprocess.TimeoutExpired("fake-llama", 3)
        for now, next_restart, attempts in ((101, 103, 1), (103, 107, 2), (107, 115, 3)):
            self.rt.watchdog.clock = lambda now=now: now
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restart_failed")
            self.assertEqual(len(watched.attempts), attempts)
            self.assertEqual(watched.next_restart, next_restart)
            self.assertIn(self.alias, self.rt.pending)
        self.rt.watchdog.clock = lambda: 115
        self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "gave_up")
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed", "gave_up"])
        self.assertTrue(link.runtime_event_line(self.rt.held_events[-1]).startswith("Error: Model server"))
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")
        build.assert_not_called()

    def test_fallback_failure_after_watchdog_gives_up_keeps_lane_terminal(self):
        watched = self.watch_original()
        watched.ready_after = 0
        self.rt.watchdog.backoff = 1
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            self.rt.watchdog.tick()
        self.child.terminate.side_effect = self.child.kill.side_effect = None
        self.child.wait.side_effect = subprocess.TimeoutExpired("fake-llama", 3)
        for now in (101, 103, 107, 115):
            self.rt.watchdog.clock = lambda now=now: now
            self.rt.watchdog.tick()
        self.assertTrue(watched.gave_up)
        self.assertIsNone(self.child.poll())
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")
        build.assert_not_called()

    def test_watchdog_gives_up_after_fallback_failure_keeps_lane_terminal(self):
        watched = self.watch_original()
        watched.ready_after = 0
        watched.attempts.extend([95, 96, 97])
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            events = self.rt.watchdog.tick()
        self.assertEqual(events[-1]["status"], "gave_up")
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        build.assert_not_called()

    def test_watchdog_gives_up_before_fallback_refuses_new_questions(self):
        watched = self.watch_original()
        watched.ready_after = 0
        watched.attempts.extend([95, 96, 97])
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            events = self.rt.watchdog.tick()
        self.assertEqual(events[-1]["status"], "gave_up")
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "down")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        build.assert_not_called()

    def test_inflight_failure_after_watchdog_gives_up_keeps_lane_terminal(self):
        watched = self.watch_original()
        watched.attempts.extend([95, 96, 97])
        stream = SimpleNamespace(snapshot=Mock(side_effect=[
            (b"", False, "stop", None, False),
            (b"", True, "stop", None, True),
        ]), error_code="server", close=Mock())
        source = link.RuntimeSource(lambda: stream, self.rt, self.alias, self.job)
        self.assertFalse(source.snapshot()[-1])
        self.child.poll.return_value = 1
        self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "gave_up")
        with patch.object(self.rt, "_fallback") as fallback:
            self.assertTrue(source.snapshot()[-1])
            self.assertEqual(source.error_code, "server")
            self.assertEqual(self.rt.fallback_plan.status(self.alias), "down")
            build = Mock()
            fresh = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
            self.assertTrue(fresh.snapshot()[-1])
            build.assert_not_called()
            fallback.assert_not_called()

    def test_inflight_swap_can_complete_after_watchdog_gives_up(self):
        watched = self.watch_original()
        watched.attempts.extend([95, 96, 97])
        stream = SimpleNamespace(snapshot=Mock(side_effect=[
            (b"", False, "stop", None, False),
            (b"", True, "stop", None, True),
        ]), error_code="server", close=Mock())
        source = link.RuntimeSource(lambda: stream, self.rt, self.alias,
                                    dict(self.job, question="Already streaming"))
        self.assertFalse(source.snapshot()[-1])
        entered, resume = threading.Event(), threading.Event()
        replacement = process(self.argv, 65002)

        def verify(*_args):
            entered.set()
            return resume.wait(2)

        with (patch.object(setup, "verified_file", side_effect=verify),
              patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True)):
            try:
                for lease in ("first", "second"):
                    self.rt.record_failure(self.alias, dict(self.job, lease=lease), "garbled")
                self.assertTrue(entered.wait(2))
                self.child.poll.return_value = 1
                self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "gave_up")
                self.assertTrue(source.snapshot()[-1])
                self.assertEqual(source.error_code, "server")
                self.assertIn(self.alias, self.rt.pending)
            finally:
                resume.set()
                self.rt.fallback_threads[-1].join(2)
            self.assertFalse(self.rt.fallback_threads[-1].is_alive())
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapped")
        self.assertIs(self.server.process, replacement)
        self.assertNotIn(self.alias, self.rt.pending)

    def test_port_becomes_busy_while_swap_is_verifying(self):
        self.watch_original()
        self.rt.watchdog.free = lambda _port: False
        stream = SimpleNamespace(snapshot=Mock(side_effect=[
            (b"", False, "stop", None, False), (b"", True, "stop", None, True),
        ]), error_code="server", close=Mock())
        source = link.RuntimeSource(lambda: stream, self.rt, self.alias,
                                    dict(self.job, question="Already streaming"))
        self.assertFalse(source.snapshot()[-1])
        entered, resume = threading.Event(), threading.Event()

        def verify(*_args):
            entered.set()
            return resume.wait(2)

        with (patch.object(setup, "verified_file", side_effect=verify),
              patch.object(setup, "subprocess", subprocess_with_spawn()) as subprocess_mock,
              patch.object(health, "port_available", return_value=False)):
            try:
                for lease in ("first", "second"):
                    self.rt.record_failure(self.alias, dict(self.job, lease=lease), "garbled")
                self.assertTrue(entered.wait(2))
                self.child.poll.return_value = 1
                self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "port_busy")
                self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapping")
                self.assertTrue(source.snapshot()[-1])
                self.assertEqual(source.error_code, "server")
            finally:
                resume.set()
                self.rt.fallback_threads[-1].join(2)
            self.assertFalse(self.rt.fallback_threads[-1].is_alive())
            subprocess_mock.Popen.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")

    def test_ownership_is_refused_while_swap_is_verifying(self):
        watched = self.watch_original()
        entered, resume = threading.Event(), threading.Event()

        def verify(*_args):
            entered.set()
            return resume.wait(2)

        with (patch.object(setup, "verified_file", side_effect=verify),
              patch.object(setup, "subprocess", subprocess_with_spawn()) as subprocess_mock):
            try:
                for lease in ("first", "second"):
                    self.rt.record_failure(self.alias, dict(self.job, lease=lease), "garbled")
                self.assertTrue(entered.wait(2))
                self.rt.watchdog._owned.pop(watched.pid)
                self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "ownership_refused")
                self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapping")
            finally:
                resume.set()
                self.rt.fallback_threads[-1].join(2)
            self.assertFalse(self.rt.fallback_threads[-1].is_alive())
            subprocess_mock.Popen.assert_not_called()
        self.child.send_signal.assert_not_called()
        self.child.terminate.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")

    def test_two_failed_leases_after_give_up_start_smaller_owned_model(self):
        watched = self.watch_original()
        watched.attempts.extend([95, 96, 97])
        self.child.poll.return_value = 1
        self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "gave_up")
        replacement = process(self.argv, 65002)
        first_factory = Mock()
        first = link.RuntimeSource(first_factory, self.rt, self.alias, dict(self.job, lease="first"))
        self.assertTrue(first.snapshot()[-1])
        self.assertEqual(first.error_code, "server")
        first_factory.assert_not_called()
        factory = Mock(return_value=self.terminal())
        second = link.RuntimeSource(factory, self.rt, self.alias, dict(self.job, lease="second"))
        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True)):
            self.assertFalse(second.snapshot()[-1])
            self.rt.fallback_threads[-1].join(2)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapped")
        self.assertIs(self.server.process, replacement)
        self.assertTrue(second.snapshot()[-1])
        factory.assert_called_once()

    def test_worker_reacquires_held_question_and_finishes_after_fallback(self):
        watched = self.watch_original()
        watched.attempts.extend([95, 96, 97])
        self.child.poll.return_value = 1
        self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "gave_up")
        phone, clock = Phone(), [0.0]
        builds = []

        def source(job):
            def build():
                builds.append(self.server.process)
                return Source(job["partial"] + "Recovered answer", error=False)
            return link.RuntimeSource(build, self.rt, self.alias, job)

        def ready():
            return link.runtime_server_ready(self.rt, self.alias, self.server.base_url)

        reactor = worker.AnswerWorker(phone, source, emit=lambda _line: None,
                                      clock=lambda: clock[0], server_ready=ready)
        replacement = process(self.argv, 65002)
        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=True),
              patch.object(health, "port_available", return_value=True),
              patch.object(link, "model_server_answers", return_value=True)):
            self.assertTrue(drive(reactor, clock, lambda: bool(self.rt.fallback_threads)))
            self.rt.fallback_threads[-1].join(2)
            self.assertFalse(self.rt.fallback_threads[-1].is_alive())
            self.assertTrue(drive(reactor, clock, lambda: phone.state == "done"))
        self.assertEqual(phone.leases, 2)
        self.assertEqual(phone.errors, [])
        self.assertEqual(phone.text, "Recovered answer")
        self.assertEqual(builds, [replacement])

    def test_readiness_checks_terminal_states_without_probing(self):
        with patch.object(link, "model_server_answers", return_value=True) as probe:
            self.rt._watch_event({"port": self.server.port, "status": "gave_up"})
            self.assertTrue(link.runtime_server_ready(self.rt, self.alias, self.server.base_url))
            probe.assert_not_called()
            self.rt.pending.add(self.alias)
            self.assertFalse(link.runtime_server_ready(self.rt, self.alias, self.server.base_url))
            probe.assert_not_called()
            self.rt.pending.clear()
            self.rt._watch_event({"port": self.server.port, "status": "port_busy"})
            self.assertTrue(link.runtime_server_ready(self.rt, self.alias, self.server.base_url))
            probe.assert_not_called()
            self.rt.fallback_plan.adopted(self.alias)
            self.assertTrue(link.runtime_server_ready(self.rt, self.alias, self.server.base_url))
            probe.assert_called_once_with(self.server.base_url)

    def test_down_lane_without_a_candidate_finishes_after_second_failure(self):
        self.rt.fallback_plan = health.FallbackPlan([self.original], [], offline=True)
        self.rt._watch_event({"port": self.server.port, "status": "gave_up"})
        build = Mock()
        first = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, lease="first"))
        self.assertTrue(first.snapshot()[-1])
        self.assertEqual(first.error_code, "server")
        second = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, lease="second"))
        self.assertTrue(second.snapshot()[-1])
        self.assertEqual(second.error_code, "fallback_failed")
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(self.rt.fallback_threads, [])
        build.assert_not_called()

    def test_unsafe_watchdog_terminal_events_never_start_fallback(self):
        for event in ("port_busy", "ownership_refused"):
            with self.subTest(event=event):
                self.rt.fallback_plan = health.FallbackPlan([self.candidate], offline=True)
                self.rt._watch_event({"port": self.server.port, "status": event})
                build = Mock()
                for lease in ("first", "second"):
                    source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, lease=lease))
                    self.assertTrue(source.snapshot()[-1])
                    self.assertEqual(source.error_code, "model_start")
                self.assertEqual(self.rt.fallback_threads, [])
                build.assert_not_called()

    def test_watchdog_terminal_event_after_retry_or_no_fallback_refuses_new_questions(self):
        for failures in (1, 2):
            with self.subTest(failures=failures):
                plan = health.FallbackPlan([self.original], [], offline=True)
                self.rt.fallback_plan = plan
                for _ in range(failures):
                    plan.record_failure(self.alias, self.job["question"], self.original, "garbled")
                self.assertEqual(plan.status(self.alias), "retry" if failures == 1 else "no_fallback")
                self.rt._watch_event({"port": self.server.port, "status": "gave_up"})
                self.assertEqual(plan.status(self.alias), "down" if failures == 1 else "fallback_failed")
                build = Mock()
                source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
                self.assertTrue(source.snapshot()[-1])
                build.assert_not_called()

    def test_original_restarted_during_failed_file_check_stays_ready(self):
        self.watch_original()
        restarted = process(self.argv, 65002)

        def restart_then_reject(*_args):
            self.child.poll.return_value = 1
            with self.rt.lock:
                self.rt.watchdog.tick()
            return False

        with (
            patch.object(setup, "verified_file", side_effect=restart_then_reject),
            patch.object(setup.subprocess, "Popen", return_value=restarted),
            patch.object(setup, "wait_healthy", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIs(self.server.process, restarted)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "restarted", "fallback_failed"])
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")

    def test_swapped_lane_that_stops_for_good_refuses_new_questions(self):
        for status in ("gave_up", "port_busy", "ownership_refused"):
            with self.subTest(status=status):
                self.rt.fallback_plan = health.FallbackPlan([self.candidate], offline=True)
                self.rt.fallback_plan.adopted(self.alias)
                self.rt._watch_event({"port": self.server.port, "status": "restarted", "restarts": 1})
                self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapped")
                self.rt._watch_event({"port": self.server.port, "status": status, "restarts": 3})
                build = Mock()
                source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
                self.assertTrue(source.snapshot()[-1])
                self.assertEqual(source.error_code, "fallback_failed")
                build.assert_not_called()

    def test_swapped_lane_stays_swapped_through_pending_restart(self):
        self.rt.fallback_plan.adopted(self.alias)
        for status in ("restart_pending", "restarted"):
            self.rt._watch_event({"port": self.server.port, "status": status, "restarts": 1})
            self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapped")
        answer = SimpleNamespace(snapshot=lambda: (b"answer", False, "stop", None, False))
        build = Mock(return_value=answer)
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertEqual(source.snapshot()[0], b"answer")
        build.assert_called_once()

    def test_label_error_rejects_replacement_before_adoption(self):
        watched = self.watch_original()
        original_launch = self.server.launch
        replacement = process(self.argv, 65002)
        fake_subprocess = subprocess_with_spawn(return_value=replacement)
        with (
            patch.object(health, "port_available", return_value=True),
            patch.object(setup, "subprocess", fake_subprocess),
            patch.object(setup, "wait_healthy", return_value=True),
            patch.object(setup, "display_model_label", side_effect=ValueError("invalid label")),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        replacement.send_signal.assert_called_once()
        self.assertIs(self.rt.launches[self.server.port], original_launch)
        self.assertIs(self.server.process, self.child)
        self.assertEqual(self.rt.watchdog.servers, [watched])
        self.assertIs(self.rt.models[self.alias], self.original)
        self.assertEqual(self.rt.lane(self.alias)["label"], "Original")
        self.assertEqual(self.rt.held_events[-1]["status"], "restart_pending")

    def test_restore_rejection_reports_supervisor_error_for_lane(self):
        self.watch_original()
        replacement = process(self.argv, 65002)
        events = []
        lines = []
        locks_held = []
        self.rt.lock = threading.Lock()

        def listen(event):
            events.append((event["lane"], event["status"]))
            lines.append(link.runtime_event_line(event))
            locks_held.append(self.rt.lock.locked())

        self.rt.listen(listen)
        with (
            patch.object(setup.subprocess, "Popen", return_value=replacement),
            patch.object(setup, "wait_healthy", return_value=False),
            patch.object(health, "port_available", return_value=True),
            patch.object(self.rt.watchdog, "restore", side_effect=ValueError("Process or port already tracked")),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(events, [(self.alias, "fallback_failed"), (self.alias, "supervisor_error")])
        self.assertEqual(lines[-1], "Error: The original model server could not be put back under supervision.")
        self.assertEqual(locks_held, [False, False])
        replacement.send_signal.assert_called_once()

    def test_restore_rejection_with_live_original_refuses_new_questions(self):
        self.watch_original()
        with (
            patch.object(self.server, "stop", side_effect=subprocess.TimeoutExpired("fake-llama", 3)),
            patch.object(self.rt.watchdog, "restore", side_effect=ValueError("refused")),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIsNone(self.child.poll())
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        build.assert_not_called()

    def test_unexpected_restore_error_refuses_new_questions(self):
        self.watch_original()
        with (patch.object(self.server, "stop", side_effect=subprocess.TimeoutExpired("fake-llama", 3)),
              patch.object(self.rt.watchdog, "restore", side_effect=TypeError("unexpected restore failure"))):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.held_events[-1]["status"], "supervisor_error")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        build.assert_not_called()

    def test_repeated_fallback_policy_error_quarantines_without_hanging(self):
        self.watch_original()
        for _ in range(2):
            self.rt.fallback_plan.record_failure(self.alias, self.job["question"], self.original, "garbled")
        self.rt.pending.add(self.alias)
        self.small.write_bytes(b"bad!")
        with patch.object(self.rt.fallback_plan, "replacement_failed", side_effect=TypeError("policy error")):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.held_events[-1]["reason"], "quarantine")
        self.assertEqual(self.rt.watchdog.servers, [])
        self.child.send_signal.assert_called_once()

    def test_error_after_restore_clears_pending_without_claiming_restore_failed(self):
        watched = self.watch_original()
        self.child.poll.return_value = 1
        with (patch.object(health, "port_available", return_value=False),
              patch.object(self.rt.watchdog, "clock", side_effect=RuntimeError("clock failed"))):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertTrue(self.rt.watchdog.owns(watched))
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.held_events[-1]["status"], "supervisor_error")
        self.assertNotIn("reason", self.rt.held_events[-1])

    def test_unexpected_child_cleanup_error_retains_child_for_shutdown(self):
        replacement = process(self.argv, 65002)
        replacement.send_signal.side_effect = TypeError("unexpected cleanup failure")
        with (patch.object(setup, "subprocess", subprocess_with_spawn(return_value=replacement)),
              patch.object(setup, "wait_healthy", return_value=False),
              patch.object(health, "port_available", return_value=True)):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        self.assertEqual(len(self.rt.failed_children), 1)
        self.assertIs(self.rt.failed_children[0][0].process, replacement)
        self.assertTrue(any(event["status"] == "cleanup_failed" for event in self.rt.held_events))
        replacement.send_signal.side_effect = None
        self.rt.stop()
        self.assertEqual(self.rt.failed_children, [])

    def test_shutdown_before_replacement_commit_skips_watchdog_restore(self):
        self.watch_original()
        replacement = process(self.argv, 65002)
        original_launch = self.server.launch

        def stop_during_readiness(*_args, **_kwargs):
            self.rt.stopping.set()
            return True

        with (
            patch.object(setup.subprocess, "Popen", return_value=replacement),
            patch.object(setup, "wait_healthy", side_effect=stop_during_readiness),
            patch.object(health, "port_available", return_value=True),
        ):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.watchdog.servers, [])
        self.assertIs(self.rt.launches[self.server.port], original_launch)
        replacement.send_signal.assert_called_once()
        self.assertEqual(self.rt.held_events[-1]["status"], "fallback_failed")

    def test_catalog_snapshot_only_marks_pinned_verified_local_files(self):
        row = dict(self.rt.catalog_entries["Small"], name="small.gguf")
        args = SimpleNamespace(models_dir=self.root, data_dir=self.root, no_download=True)
        with patch.object(setup, "profile_catalog", return_value=[row]), patch.object(setup, "scan_local_ggufs", return_value=[]), patch.object(setup, "model_dirs", return_value=[]), patch.object(setup, "watchdog_enabled", return_value=False):
            self.rt.start_guards(args, {})
        self.assertTrue(self.rt.fallback_plan.models[0].available)
        self.assertTrue(self.rt.fallback_plan.offline)

    def test_standard_catalog_path_handles_no_profile(self):
        args = SimpleNamespace(models_dir=self.root, data_dir=self.root, no_download=True)
        with patch.object(setup, "scan_local_ggufs", return_value=[]), patch.object(setup, "model_dirs", return_value=[]), patch.object(setup, "watchdog_enabled", return_value=False):
            self.rt.start_guards(args, {})
        self.assertGreater(len(self.rt.fallback_plan.catalog), 0)
        self.assertIsNone(self.rt.watchdog)

    def test_owned_child_exit_during_signal_is_clean(self):
        self.child.send_signal.side_effect = ProcessLookupError("already exited")
        with patch.object(setup.os, "name", "posix"):
            self.server.stop(quiet=True)
        self.child.send_signal.assert_called_once_with(signal.SIGTERM)
        self.child.wait.assert_not_called()
        self.child.kill.assert_not_called()

    def test_shutdown_attempts_remaining_children_and_drops_key_after_error(self):
        failed = Mock(port=18091)
        failed.stop.side_effect = OSError("fake cleanup failure")
        self.rt.servers.append(failed)
        with self.assertRaises(OSError):
            self.rt.stop()
        self.child.send_signal.assert_called_once()
        self.assertIsNone(self.rt.key)


    def start_companion_worker(self, pc):
        app = link.Companion.__new__(link.Companion)
        app.running, app.events = True, queue.SimpleQueue()
        app.args = SimpleNamespace(model=self.alias, runtime=self.rt, extra_models=[])
        with patch.object(link, "AnswerWorker"):
            app._start_worker(pc)
            app.worker.join(2)
        self.assertFalse(app.worker.is_alive())

    def test_worker_recovery_message_reaches_companion(self):
        app = link.Companion.__new__(link.Companion)
        app.running, app.events = True, queue.SimpleQueue()
        app.args = SimpleNamespace(model=self.alias, runtime=self.rt, extra_models=[])
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")

        pc.send = Mock(return_value=(200, {"accepted": 0}))

        def make_worker(_pc, _source, **kwargs):
            reactor = worker.AnswerWorker(_pc, _source, emit=kwargs["emit"],
                                          clock=lambda: 10, server_ready=lambda: True)
            reactor.holding_since = 0
            return SimpleNamespace(run=lambda _stop: reactor._recovered())

        with patch.object(link, "AnswerWorker", side_effect=make_worker):
            app._start_worker(pc)
            app.worker.join(2)
        messages = []
        while not app.events.empty():
            messages.append(app.events.get())
        self.assertIn((app.generation, "Checking whether the answer can resume."), messages)

    def test_startup_lane_label_is_published_before_fallback(self):
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
        self.start_companion_worker(pc)
        self.assertNotIn("lead_label", self.rt.lanes[0])
        self.assertEqual(pc.lead_label_source(), "Original")
        self.rt.lanes[0]["lead_label"] = "Served model"
        self.assertEqual(pc.lead_label_source(), "Served model")
        self.rt.lanes[0]["lead_label"] = None
        self.assertEqual(pc.lead_label_source(), "Original")

    def test_failed_fallback_keeps_the_served_startup_label(self):
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
        self.start_companion_worker(pc)
        replacement = process(self.argv, 65002)
        def not_ready(*_args, **_kwargs):
            self.assertEqual(pc.lead_label_source(), "Original")
            return False
        with patch.object(setup.subprocess, "Popen", return_value=replacement), \
                patch.object(setup, "wait_healthy", side_effect=not_ready), \
                patch.object(health, "port_available", return_value=True):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(pc.lead_label_source(), "Original")

    def test_lead_label_is_absent_without_runtime_or_matching_lane(self):
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
        app = link.Companion.__new__(link.Companion)
        app.running, app.events = True, queue.SimpleQueue()
        app.args = SimpleNamespace(model=self.alias, runtime=None, extra_models=[])
        with patch.object(link, "AnswerWorker"):
            app._start_worker(pc)
            app.worker.join(2)
        self.assertIsNone(pc.lead_label_source())
        app.args = SimpleNamespace(model="missing-lane", runtime=self.rt, extra_models=[])
        with patch.object(link, "AnswerWorker"):
            app._start_worker(pc)
            app.worker.join(2)
        self.assertIsNone(pc.lead_label_source())

    def test_successful_fallback_replaces_the_startup_label_and_survives_reconnect(self):
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
        self.start_companion_worker(pc)
        self.assertEqual(pc.lead_label_source(), "Original")
        replacement = process(self.argv, 65002)
        with patch.object(setup.subprocess, "Popen", return_value=replacement), \
                patch.object(setup, "wait_healthy", return_value=True), \
                patch.object(health, "port_available", return_value=True):
            for lease in ("first", "second"):
                self.rt.record_failure(self.alias, dict(self.job, lease=lease), "garbled")
            self.rt.fallback_threads[-1].join(2)
        self.assertEqual(pc.lead_label_source(), "Small (fallback for Original)")
        self.start_companion_worker(pc)
        self.assertEqual(pc.lead_label_source(), "Small (fallback for Original)")

    def test_invalid_lane_label_is_not_published(self):
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
        self.rt.lanes[0]["label"] = "bad\nlabel"
        self.rt.lanes[0]["lead_label"] = None
        self.start_companion_worker(pc)
        # Newlines are replaced, so a usable ASCII label can still be published.
        self.assertEqual(pc.lead_label_source(), "bad label")
        self.rt.lanes[0]["label"] = "\n\t"
        self.rt.lanes[0]["lead_label"] = None
        self.assertIsNone(pc.lead_label_source())


    def test_existing_server_never_adopts_or_scans(self):
        self.rt.existing = True
        with patch.object(setup, "Watchdog") as watchdog, patch.object(setup, "scan_local_ggufs") as scan:
            self.rt.start_guards(None, {})
        watchdog.assert_not_called()
        scan.assert_not_called()

    def test_protected_ports_never_launch(self):
        with patch.object(setup.subprocess, "Popen") as spawn:
            for port in health.PROTECTED_PORTS:
                with self.subTest(port=port), self.assertRaises(ValueError):
                    setup.launch_llama_server("fake", self.old, port, {}, self.root, "cpu", "/unused/k")
        spawn.assert_not_called()


if __name__ == "__main__":
    unittest.main()
