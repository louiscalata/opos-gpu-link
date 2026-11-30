"""Launcher guard wiring with in-memory children and no sockets/model runtime."""
import hashlib
import queue
import json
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

    def test_two_leases_same_question_offer_one_swap(self):
        with patch.object(self.rt, "_fallback") as fallback:
            self.rt.record_failure(self.alias, self.job, "garbled")
            self.rt.record_failure(self.alias, dict(self.job, lease="lease-two"), "stream_error")
            self.rt.fallback_threads[-1].join(1)
            fallback.assert_called_once_with(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.failure_count(self.alias, self.job["question"]), 2)

    def test_pending_replacement_keeps_lane_warming_without_counting(self):
        self.rt.pending.add(self.alias)
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, self.job)
        self.assertTrue(source.warming)
        self.assertFalse(source.snapshot()[-1])
        build.assert_not_called()
        self.assertEqual(self.rt.fallback_plan.failure_count(self.alias, self.job["question"]), 0)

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
        with patch.object(setup, "ensure_model", wraps=setup.ensure_model) as ensure, patch.object(setup.subprocess, "Popen") as spawn:
            self.rt._fallback(self.alias, self.job["question"], candidate)
        self.assertFalse(ensure.call_args.args[-1])
        spawn.assert_not_called()

    def test_catalog_and_download_failures_name_the_catalog(self):
        candidate = health.Model("Small", 4, sha256=self.candidate.sha256)
        for entries in ({}, self.rt.catalog_entries):
            with (
                self.subTest(catalog_present=bool(entries)),
                patch.object(self.rt, "catalog_entries", entries),
                patch.object(setup, "ensure_model", side_effect=OSError("download failed")),
            ):
                self.rt._fallback(self.alias, self.job["question"], candidate)
                self.assertEqual(link.runtime_event_line(self.rt.held_events[-1]),
                                 "Error: Could not get the replacement model from the catalog.")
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

    def schedule_restart_on_live_original(self, backoff=10):
        watched = self.watch_original()
        watched.ready_after = 0
        self.rt.watchdog.backoff = backoff
        self.rt.watchdog.health = lambda _port: False
        for _ in range(3):
            self.rt.watchdog.tick()
        self.assertEqual(watched.next_restart, 100 + backoff)
        self.assertIsNone(self.child.poll())
        return watched

    def test_failed_file_check_waits_for_restart_scheduled_on_live_original(self):
        self.schedule_restart_on_live_original()
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed"])
        self.assertIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "restarting")
        self.rt.watchdog.health = Mock(return_value=True)
        self.rt.watchdog.clock = lambda: 105
        self.assertEqual(self.rt.watchdog.tick(), [])
        self.assertIn(self.alias, self.rt.pending)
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
        self.schedule_restart_on_live_original()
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

    def exhaust_stop_retries(self, watched, *, pending):
        self.child.terminate.side_effect = self.child.kill.side_effect = None
        self.child.wait.side_effect = subprocess.TimeoutExpired("fake-llama", 3)
        for now, next_restart, attempts in ((101, 103, 1), (103, 107, 2), (107, 115, 3)):
            self.rt.watchdog.clock = lambda now=now: now
            self.assertEqual(self.rt.watchdog.tick()[-1]["status"], "restart_failed")
            self.assertEqual(len(watched.attempts), attempts)
            self.assertEqual(watched.next_restart, next_restart)
            self.assertEqual(self.alias in self.rt.pending, pending)
        self.rt.watchdog.clock = lambda: 115
        give_up, = self.rt.watchdog.tick()
        self.assertEqual(give_up["status"], "gave_up")
        self.assertIsNone(self.child.poll())

    def assert_replacement_failed_for_new_question(self):
        self.assertNotIn(self.alias, self.rt.pending)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "fallback_failed")
        build = Mock()
        source = link.RuntimeSource(build, self.rt, self.alias, dict(self.job, question="New question"))
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "fallback_failed")
        build.assert_not_called()

    def test_persistent_stop_timeout_ends_warming_with_terminal_failure(self):
        watched = self.schedule_restart_on_live_original(backoff=1)
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertIn(self.alias, self.rt.pending)
        self.exhaust_stop_retries(watched, pending=True)
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "fallback_failed", "gave_up"])
        self.assertEqual(link.runtime_event_line(self.rt.held_events[-1]),
                         "Error: Model server for Original could not be restarted. Check its log, then retry.")
        self.assert_replacement_failed_for_new_question()

    def test_failed_file_check_after_watchdog_gives_up_does_not_reopen_lane(self):
        watched = self.schedule_restart_on_live_original(backoff=1)

        def give_up_then_reject(*_args):
            with self.rt.lock:
                self.exhaust_stop_retries(watched, pending=False)
            return False

        with patch.object(setup, "verified_file", side_effect=give_up_then_reject):
            self.rt._fallback(self.alias, self.job["question"], self.candidate)

        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "gave_up", "fallback_failed"])
        self.assert_replacement_failed_for_new_question()

    def test_original_kept_after_fallback_failure_refuses_questions_after_give_up(self):
        self.small.write_bytes(b"bad!")
        self.rt._fallback(self.alias, self.job["question"], self.candidate)
        self.assertEqual(self.rt.fallback_plan.status(self.alias), "ready")
        watched = self.schedule_restart_on_live_original(backoff=1)
        self.exhaust_stop_retries(watched, pending=False)
        self.assert_replacement_failed_for_new_question()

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
        for status in ("restart_pending", "restart_failed", "restarted"):
            self.rt._watch_event({"port": self.server.port, "status": status, "restarts": 1})
            self.assertEqual(self.rt.fallback_plan.status(self.alias), "swapped")
        self.assertEqual([event["status"] for event in self.rt.held_events],
                         ["restart_pending", "restarted"])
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
