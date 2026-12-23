# SPDX-License-Identifier: Apache-2.0
"""Multi-phone behavior with fake companions and fake model streams only."""

import contextlib
import io
import os
import plistlib
import threading
import time
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

import gpu_link_autosetup as autosetup
import gpu_link_login_agent as login_agent
import gpu_link_worker as worker
import opos_gpu_link as link
from test_gpu_link_guard_stream import FakeHTTP, event
from test_gpu_link_main_window import FONTS, FakeRoot, FakeTk

FLIP = "TESTFLIP001"
FOLD = "TESTFOLD002"
NAMES = {FLIP: "Galaxy Z Flip6", FOLD: "Galaxy Z Fold 8"}


class MultiPhoneArgumentsTest(unittest.TestCase):
    def test_companion_keeps_single_serial_shape_and_accepts_two(self):
        single = link.arguments(["--model", "model", "--serial", FLIP])
        self.assertEqual(single.serial, FLIP)
        self.assertEqual(tuple(single.serials), (FLIP,))
        both = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD,
                               "--phone-name", f"{FLIP}={NAMES[FLIP]}",
                               "--phone-name", f"{FOLD}={NAMES[FOLD]}"])
        self.assertEqual(tuple(both.serials), (FLIP, FOLD))
        self.assertEqual(both.phone_names, NAMES)
        reversed_names = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD,
                                         "--phone-name", f"{FOLD}={NAMES[FOLD]}",
                                         "--phone-name", f"{FLIP}={NAMES[FLIP]}"])
        self.assertEqual(reversed_names.phone_names, NAMES)

    def test_duplicate_and_unlisted_phone_names_are_rejected(self):
        with contextlib.redirect_stderr(io.StringIO()):
            for flags in (["--serial", FLIP, "--serial", FLIP],
                          ["--serial", FLIP, "--phone-name", f"{FOLD}=Other"],
                          ["--serial", FLIP, "--serial", "192.0.2.2:5555"]):
                with self.subTest(flags=flags), self.assertRaises(SystemExit):
                    link.arguments(["--model", "model", *flags])

    def test_login_agent_prints_both_serials_and_names_without_installing(self):
        args = login_agent.companion_args("python3", Path("/checkout/companion"),
                                          serial=(FLIP, FOLD), phone_names=NAMES)
        self.assertEqual([args[index + 1] for index, value in enumerate(args) if value == "--serial"],
                         [FLIP, FOLD])
        self.assertEqual([args[index + 1] for index, value in enumerate(args) if value == "--phone-name"],
                         [f"{FLIP}={NAMES[FLIP]}", f"{FOLD}={NAMES[FOLD]}"])
        with contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(login_agent.main(["print", "--serial", FLIP, "--serial", FOLD,
                                               "--phone-name", f"{FLIP}={NAMES[FLIP]}",
                                               "--phone-name", f"{FOLD}={NAMES[FOLD]}"]), 0)
        plist = plistlib.loads(output.getvalue().encode())
        program = plist["ProgramArguments"]
        self.assertEqual([program[index + 1] for index, value in enumerate(program)
                          if value == "--serial"], [FLIP, FOLD])

    def test_autosetup_passes_both_serials_to_one_companion(self):
        args = autosetup.arguments(["--no-extras", "--serial", FLIP, "--serial", FOLD])
        self.assertEqual(tuple(args.serials), (FLIP, FOLD))
        runtime = SimpleNamespace(lanes=[{"id": "model", "url": "http://127.0.0.1:38400/v1/chat/completions"}])
        with patch.object(autosetup, "safe_label", return_value="OPOS GPU MacBook"):
            command = autosetup.companion_args(args, runtime, {"gpu": {"name": "GPU"}},
                                                Path("/fixture/adb"), args.serials)
        parsed = link.arguments(command)
        self.assertEqual(tuple(parsed.serials), (FLIP, FOLD))

    def test_autosetup_starts_one_runtime_without_waiting_for_either_phone(self):
        args = SimpleNamespace(detect_only=False, prefetch=False, no_phone=False,
                               runtime_dir=Path("/fixture/runtime"), adb=None, no_download=True,
                               serial=None, serials=(FLIP, FOLD), data_dir=Path("/fixture/data"),
                               models_dir=Path("/fixture/models"), keep_server=False,
                               companion_args=[])
        info = {"gpu": {"name": "Fixture GPU"}}
        runtime = SimpleNamespace(lanes=[{"id": "model", "url": "http://127.0.0.1:38400/v1/chat/completions"}],
                                  server_binary=Path("/fixture/llama-server"), stop=Mock())
        with patch.object(autosetup, "install_term_handler"), \
                patch.object(autosetup, "plan", return_value=info), \
                patch.object(autosetup, "start_runtime", return_value=runtime) as start_runtime, \
                patch.object(autosetup, "ensure_adb", return_value=Path("/fixture/adb")), \
                patch.object(autosetup, "wait_for_phone", side_effect=AssertionError("must not wait")), \
                patch.object(autosetup, "safe_label", return_value="OPOS GPU MacBook"), \
                patch.object(autosetup, "ready_lines", return_value=[]), \
                patch.object(autosetup, "banner"), \
                patch.object(link, "computer_noun", return_value="MacBook"), \
                patch("gpu_link_salad.configure"), patch("gpu_link_salad.warm"), \
                patch.object(link, "main", return_value=0) as main, \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(autosetup.run(args), 0)
        start_runtime.assert_called_once_with(args, info)
        runtime.stop.assert_called_once_with()
        self.assertEqual(tuple(link.arguments(main.call_args.args[0]).serials), (FLIP, FOLD))

    def test_companion_main_locks_both_serials_and_runs_one_fleet(self):
        guards = []
        fleets = []

        class FakeGuard:
            def __init__(self, _directory, serial):
                self.serial = serial
                self.closed = False
                guards.append(self)

            def close(self):
                self.closed = True

        class FakeFleet:
            cleanup_ok = True

            def __init__(self, args, _root, _tk, *, headless):
                self.args, self.headless = args, headless
                fleets.append(self)

            def run(self):
                pass

            def stop(self):
                pass

        with patch.object(link, "InstanceGuard", FakeGuard), \
                patch.object(link, "MultiCompanion", FakeFleet), \
                patch.object(link, "resolve_launch_adb", return_value="fake-adb"), \
                patch.object(link, "computer_noun", return_value="MacBook"), \
                patch.object(link.signal, "signal"), \
                contextlib.redirect_stdout(io.StringIO()):
            code = link.main(["--model", "model", "--server", "http://127.0.0.1:38400/v1/chat/completions",
                              "--headless", "--serial", FLIP, "--serial", FOLD],
                             data_dir=Path("/fixture/data"))
        self.assertEqual(code, 0)
        self.assertEqual([guard.serial for guard in guards], [FLIP, FOLD])
        self.assertTrue(all(guard.closed for guard in guards))
        self.assertEqual(len(fleets), 1)
        self.assertTrue(fleets[0].headless)
        self.assertEqual(tuple(fleets[0].args.serials), (FLIP, FOLD))


class MultiPhoneCoordinatorTest(unittest.TestCase):
    def test_window_shows_one_line_per_phone_and_closes_after_both_stop(self):
        args = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD,
                               "--phone-name", f"{FLIP}={NAMES[FLIP]}",
                               "--phone-name", f"{FOLD}={NAMES[FOLD]}"])
        root, tk = FakeRoot(), FakeTk()
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            fleet = link.MultiCompanion(args, root, tk, headless=False)
        fleet.statuses[FLIP].set(link.PHONE_PAUSED)
        fleet.statuses[FOLD].set("Ready for questions on the phone.")
        fleet.apps[FOLD].online = True
        fleet._refresh_window()
        self.assertEqual(fleet.status.get().splitlines(),
                         ["Galaxy Z Flip6: " + link.PHONE_PAUSED,
                          "Galaxy Z Fold 8: Ready for questions on the phone."])
        self.assertEqual(fleet.main_window["link_state"].get(), "USB-C\n1 of 2 connected")
        fleet.stop()
        self.assertTrue(self.wait_for(lambda: all(app.window_stop_done.is_set()
                                                  for app in fleet.apps.values())))
        for _delay, callback in list(root.scheduled):
            callback()
        self.assertTrue(root.destroyed)

    def test_window_recounts_after_online_changes_without_a_new_status_line(self):
        args = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD])
        root, tk = FakeRoot(), FakeTk()
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            fleet = link.MultiCompanion(args, root, tk, headless=False)
        for app in fleet.apps.values():
            app.online = True
            app.status.set("Ready for questions on the phone.")
        fleet._refresh_window()
        self.assertEqual(fleet.main_window["link_state"].get(), "USB-C\n2 of 2 connected")
        flip = fleet.apps[FLIP]
        flip.status.set(link.PHONE_PAUSED)
        flip.online = False
        flip._refresh_main_window()
        self.assertEqual(fleet.main_window["link_state"].get(), "USB-C\n1 of 2 connected")

    def test_window_keeps_a_held_model_error_under_a_paused_phone(self):
        args = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD])
        root, tk = FakeRoot(), FakeTk()
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            fleet = link.MultiCompanion(args, root, tk, headless=False)
        flip = fleet.apps[FLIP]
        flip.status.set(link.PHONE_PAUSED)
        flip.args.runtime = SimpleNamespace(
            lanes=[{"id": "model"}],
            take_held_through_last=lambda wanted: [event] if wanted(event) else [],
        )
        event = {"lane": "model", "status": "gave_up"}
        flip._show_held_runtime_errors(replace_status=False)
        flip._refresh_main_window()
        self.assertIn("Model server", fleet.main_window["error_state"].get())
        self.assertIn(FLIP, fleet.main_window["error_state"].get())
        self.assertIsNotNone(fleet.main_window["error_label"].grid_options)

    def test_window_loop_exit_waits_for_both_children_to_clean_up(self):
        args = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD])
        root, tk = FakeRoot(), FakeTk()
        with patch.object(link, "_dialog_fonts", return_value=FONTS), \
                patch.object(link, "computer_noun", return_value="MacBook"):
            fleet = link.MultiCompanion(args, root, tk, headless=False)
        release = threading.Event()
        cleaning = threading.Event()

        def slow_cleanup(app):
            cleaning.set()
            release.wait(2)
            app.cleanup_ok = True

        with patch.object(link.Companion, "_stop_connections", slow_cleanup):
            thread = threading.Thread(target=fleet.run)
            thread.start()
            self.assertTrue(cleaning.wait(2))
            try:
                thread.join(0.2)
                self.assertTrue(thread.is_alive())
            finally:
                release.set()
                thread.join(2)
        self.assertFalse(thread.is_alive())
        self.assertTrue(all(not app.window_stop_thread.is_alive() for app in fleet.apps.values()))

    def test_real_sessions_keep_separate_forwards_when_one_cable_drops(self):
        import tempfile

        presence = {FLIP: True, FOLD: False}
        forwards = {}
        next_port = iter(range(18767, 18771))

        class FakeBridge:
            def __init__(self, _adb, serial):
                self.serial = serial
                self.port = None
                self.provisional_port = None

            def authorized(self):
                return presence[self.serial]

            def create_forward(self):
                self.port = next(next_port)
                forwards[self.serial] = self.port
                return self.port

            def forward_present(self):
                return presence[self.serial] and forwards.get(self.serial) == self.port

            def remove_own_forward(self):
                if self.port is not None and forwards.get(self.serial) == self.port:
                    del forwards[self.serial]
                self.port = None

            def push_app_control(self, _key):
                pass

            def launch_models(self):
                pass

        class FakePC:
            def __init__(self, _host, _key, _label):
                pass

            def hello(self):
                pass

            def app_control(self):
                return "0" * 64

        def fake_start(app, _pc):
            app.starts = getattr(app, "starts", 0) + 1
            app.worker_stop = threading.Event()
            app.worker = SimpleNamespace(is_alive=lambda: not app.worker_stop.is_set(),
                                         join=lambda _timeout: None)

        with tempfile.TemporaryDirectory() as directory:
            for serial in (FLIP, FOLD):
                link.KeyStore(Path(directory), serial).save_first_allow(bytes(range(32)))
            args = link.arguments(["--model", "model", "--server", "http://127.0.0.1:38400/v1/chat/completions",
                                   "--key-dir", directory, "--adb", "fake-adb", "--headless", "--always-allow",
                                   "--no-launch", "--serial", FLIP, "--serial", FOLD])
            with patch.object(link, "AdbBridge", FakeBridge), patch.object(link, "PC", FakePC), \
                    patch.object(link, "authenticated_idle", return_value=True), \
                    patch.object(link, "model_server_listening", return_value=True), \
                    patch.object(link, "model_server_preflight", return_value=True), \
                    patch.object(link.Companion, "_start_worker", fake_start), \
                    contextlib.redirect_stdout(io.StringIO()):
                fleet = link.MultiCompanion(args, headless=True)
                thread = threading.Thread(target=fleet.run)
                thread.start()
                try:
                    self.assertTrue(self.wait_for(lambda: fleet.apps[FLIP].online
                                                   and not fleet.apps[FOLD].online, 4))
                    self.assertIn(FOLD, fleet.status_text())
                    self.assertNotIn(FOLD, forwards)
                    presence[FOLD] = True
                    fleet.apps[FOLD].wake.set()
                    self.assertTrue(self.wait_for(lambda: all(app.online for app in fleet.apps.values()), 4))
                    fold_port = forwards[FOLD]
                    self.assertEqual(len(forwards), 2)
                    presence[FLIP] = False
                    fleet.apps[FLIP].wake.set()
                    self.assertTrue(self.wait_for(lambda: not fleet.apps[FLIP].online and FLIP not in forwards))
                    self.assertEqual(forwards, {FOLD: fold_port})
                    self.assertTrue(fleet.apps[FOLD].online)
                    self.assertEqual(fleet.apps[FOLD].starts, 1)
                    presence[FLIP] = True
                    fleet.apps[FLIP].wake.set()
                    self.assertTrue(self.wait_for(lambda: fleet.apps[FLIP].online, 4))
                    self.assertEqual(fleet.apps[FLIP].starts, 2)
                    self.assertNotEqual(forwards[FLIP], fold_port)
                finally:
                    fleet.stop()
                    thread.join(4)
                self.assertFalse(thread.is_alive())
                self.assertEqual(forwards, {})

    def test_answer_start_names_the_phone_in_the_event_log(self):
        lines = []

        class CaptureStatus:
            def set(self, line):
                lines.append(line)

        class FakeAnswerWorker:
            def __init__(self, _pc, _source, *, emit, **_kwargs):
                self.emit = emit

            def run(self, _stop):
                self.emit("Work received with partial 0 bytes")

        args = SimpleNamespace(serial=FOLD, adb="unused-adb", key_dir=Path("/unused/keys"),
                               model="model", server="http://127.0.0.1:38400/v1/chat/completions",
                               extra_models=[], runtime=None, always_allow=True,
                               phone_name=NAMES[FOLD])
        with patch.object(link, "AnswerWorker", FakeAnswerWorker):
            app = link.Companion(args, headless=True, status=CaptureStatus())
            app._start_worker(SimpleNamespace(send=lambda *_args: (200, {"accepted": 0})))
            app.worker.join(2)
        while not app.events.empty():
            event_value = app.events.get_nowait()
            if isinstance(event_value, tuple):
                lines.append(event_value[1])
        self.assertIn("Answer started on Galaxy Z Fold 8.", lines)

    def test_late_phone_joins_and_unplugged_phone_stays_paused(self):
        presence = {FLIP: threading.Event(), FOLD: threading.Event()}
        presence[FLIP].set()
        started = {FLIP: threading.Event(), FOLD: threading.Event()}

        class FakeCompanion:
            def __init__(self, args, root=None, tk=None, headless=False, status=None, window=True):
                self.args, self.status = args, status
                self.running = True
                self.online = False
                self.cleanup_ok = True

            def run(self):
                started[self.args.serial].set()
                previous = None
                while self.running:
                    online = presence[self.args.serial].is_set()
                    if online != previous:
                        self.online = online
                        self.status.set("Ready for questions on the phone." if online else link.PHONE_PAUSED)
                        previous = online
                    time.sleep(0.01)

            def stop(self):
                self.running = False

        args = link.arguments(["--model", "model", "--serial", FLIP, "--serial", FOLD,
                               "--phone-name", f"{FLIP}={NAMES[FLIP]}",
                               "--phone-name", f"{FOLD}={NAMES[FOLD]}"])
        with patch.object(link, "Companion", FakeCompanion), contextlib.redirect_stdout(io.StringIO()):
            fleet = link.MultiCompanion(args, headless=True)
            thread = threading.Thread(target=fleet.run)
            thread.start()
            try:
                self.assertTrue(started[FLIP].wait(2))
                self.assertTrue(started[FOLD].wait(2))
                self.assertTrue(self.wait_for(lambda: "Galaxy Z Flip6: Ready" in fleet.status_text()
                                               and "Galaxy Z Fold 8: Phone paused" in fleet.status_text()))
                presence[FOLD].set()
                self.assertTrue(self.wait_for(lambda: "Galaxy Z Fold 8: Ready" in fleet.status_text()))
                presence[FLIP].clear()
                self.assertTrue(self.wait_for(lambda: "Galaxy Z Flip6: Phone paused" in fleet.status_text()))
                self.assertTrue(fleet.apps[FOLD].online)
                self.assertIn("Galaxy Z Fold 8: Ready", fleet.status_text().splitlines()[1])
                presence[FLIP].set()
                self.assertTrue(self.wait_for(lambda: fleet.apps[FLIP].online))
            finally:
                fleet.stop()
                thread.join(2)
            self.assertFalse(thread.is_alive())

    @staticmethod
    def wait_for(check, timeout=2):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if check():
                return True
            time.sleep(0.01)
        return False

    def test_each_phone_has_its_own_saved_pairing(self):
        import tempfile
        with tempfile.TemporaryDirectory() as directory:
            flip = link.KeyStore(Path(directory), FLIP)
            fold = link.KeyStore(Path(directory), FOLD)
            flip.save_first_allow(bytes(range(32)))
            self.assertEqual(flip.load(), bytes(range(32)))
            self.assertIsNone(fold.load())
            fold.save_first_allow(bytes(range(32, 64)))
            self.assertEqual(flip.load(), bytes(range(32)))
            self.assertEqual(fold.load(), bytes(range(32, 64)))


class FairModelQueueTest(unittest.TestCase):
    def test_hidden_first_segment_continues_until_text_arrives(self):
        fake = FakeHTTP(lambda _body, index: [event("", finish="length"), b"data: [DONE]\n"]
                        if index == 0 else [event("Actual answer.", finish="stop"), b"data: [DONE]\n"])
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0"}), \
                patch.object(worker.http.client, "HTTPConnection", fake):
            source = worker.ServerSource({"question": "q", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model",
                                         scheduler=worker.ModelTurnQueue(), phone=FLIP)
            try:
                source.worker.join(2)
                self.assertFalse(source.worker.is_alive())
                self.assertEqual(len(fake.requests), 2)
                self.assertEqual(source.snapshot()[0], b"Actual answer.")
                self.assertFalse(source.snapshot()[-1])
            finally:
                source.close()

    def test_repeated_hidden_segments_fail_with_a_bound(self):
        fake = FakeHTTP(lambda _body, _index: [event("", finish="length"), b"data: [DONE]\n"])
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0"}), \
                patch.object(worker.http.client, "HTTPConnection", fake):
            source = worker.ServerSource({"question": "q", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model",
                                         scheduler=worker.ModelTurnQueue(), phone=FLIP)
            try:
                source.worker.join(2)
                self.assertFalse(source.worker.is_alive())
                self.assertTrue(source.snapshot()[-1])
                self.assertLessEqual(len(fake.requests), 5)
            finally:
                source.close()

    def test_guard_final_check_runs_only_after_the_last_segment(self):
        class FinalJudge:
            def __init__(self):
                self.final_inputs = []

            def update(self, _text):
                return None

            def final(self, text):
                self.final_inputs.append(text)
                return "word_salad" if text == "First segment. " else None

        judge = FinalJudge()
        fake = FakeHTTP(lambda _body, index: [event("First segment. ", finish="length"), b"data: [DONE]\n"]
                        if index == 0 else [event("Last segment.", finish="stop"), b"data: [DONE]\n"])
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "1"}), \
                patch.object(worker.http.client, "HTTPConnection", fake), \
                patch.object(worker.ServerSource, "_new_salad", return_value=judge):
            source = worker.ServerSource({"question": "q", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model",
                                         scheduler=worker.ModelTurnQueue(), phone=FLIP)
            try:
                source.worker.join(2)
                self.assertFalse(source.worker.is_alive())
                self.assertEqual(source.snapshot()[0], b"First segment. Last segment.")
                self.assertFalse(source.snapshot()[-1])
                self.assertEqual(judge.final_inputs, ["First segment. Last segment."])
            finally:
                source.close()

    def test_slow_prefill_does_not_yield_before_visible_text(self):
        from test_gpu_link_guard_stream import FakeResponse

        scheduler = SimpleNamespace(waiting_phones=lambda: (FOLD,))
        with patch.object(worker.ServerSource, "_run", lambda _source: None), \
                patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0"}):
            source = worker.ServerSource({"question": "q", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model",
                                         scheduler=scheduler, phone=FLIP)
        response = FakeResponse([event(""), event("Visible text.", finish="stop"), b"data: [DONE]\n"])
        try:
            with patch.object(worker, "time", SimpleNamespace(monotonic=Mock(side_effect=(0, 3, 3, 3)))):
                source._read(response)
            self.assertEqual(source.snapshot()[:3], (b"Visible text.", False, "stop"))
        finally:
            source.close()

    def test_final_judge_does_not_block_lease_snapshots(self):
        judging, finish = threading.Event(), threading.Event()

        def final(_text):
            judging.set()
            finish.wait(3)
            return None

        judge = SimpleNamespace(update=lambda _text: None, final=final)
        fake = FakeHTTP(lambda _body, _index: [event("Final answer.", finish="stop"), b"data: [DONE]\n"])
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "1"}), \
                patch.object(worker.http.client, "HTTPConnection", fake), \
                patch.object(worker.ServerSource, "_new_salad", return_value=judge):
            source = worker.ServerSource({"question": "q", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model")
            took_snapshot = threading.Event()

            def snapshot():
                source.snapshot()
                took_snapshot.set()

            reader = threading.Thread(target=snapshot)
            try:
                self.assertTrue(judging.wait(2))
                reader.start()
                self.assertTrue(took_snapshot.wait(1))
            finally:
                finish.set()
                source.close()
                if reader.ident is not None:
                    reader.join(2)

    def test_local_turn_limit_yields_when_server_ignores_token_cap(self):
        from test_gpu_link_guard_stream import FakeResponse

        queue = worker.ModelTurnQueue()
        owner = queue.acquire(FLIP, threading.Event())
        stop = threading.Event()

        def wait_turn():
            ticket = queue.acquire(FOLD, stop)
            if ticket is not None:
                queue.release(ticket)

        waiting = threading.Thread(target=wait_turn)
        waiting.start()
        self.assertTrue(MultiPhoneCoordinatorTest.wait_for(lambda: queue.waiting_phones() == (FOLD,)))
        with patch.object(worker.ServerSource, "_run", lambda _source: None), \
                patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0"}):
            source = worker.ServerSource({"question": "q", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model",
                                         scheduler=queue, phone=FLIP)
        response = FakeResponse([event("Four words repeated. " * 4) for _ in range(20)])
        try:
            source._read(response)
            self.assertLess(response.read_count, 20)
            self.assertEqual(source.finish, "length")
        finally:
            source.close()
            stop.set()
            queue.release(owner)
            waiting.join(2)

    def test_cancelled_waiter_does_not_block_the_next_phone(self):
        queue = worker.ModelTurnQueue()
        owner_stop, flip_stop, fold_stop = threading.Event(), threading.Event(), threading.Event()
        owner = queue.acquire("owner", owner_stop)
        granted = []

        def wait_turn(phone, stop):
            ticket = queue.acquire(phone, stop)
            if ticket is not None:
                granted.append(phone)
                queue.release(ticket)

        flip = threading.Thread(target=wait_turn, args=(FLIP, flip_stop))
        fold = threading.Thread(target=wait_turn, args=(FOLD, fold_stop))
        flip.start()
        self.assertTrue(MultiPhoneCoordinatorTest.wait_for(lambda: queue.waiting_phones() == (FLIP,)))
        fold.start()
        self.assertTrue(MultiPhoneCoordinatorTest.wait_for(lambda: queue.waiting_phones() == (FLIP, FOLD)))
        flip_stop.set()
        self.assertTrue(MultiPhoneCoordinatorTest.wait_for(lambda: queue.waiting_phones() == (FOLD,)))
        queue.release(owner)
        flip.join(2)
        fold.join(2)
        self.assertEqual(granted, [FOLD])
        self.assertFalse(flip.is_alive())
        self.assertFalse(fold.is_alive())

    def test_failed_stream_releases_its_turn(self):
        queue = worker.ModelTurnQueue()
        first_started = threading.Event()
        fail_first = threading.Event()
        order = []

        def fake_stream(source, _prefix):
            order.append(source.phone)
            if source.phone == FLIP:
                first_started.set()
                self.assertTrue(fail_first.wait(2))
                raise OSError("fixture failure")
            with source.lock:
                source.data = b"Fold answer."
                source.finish = "stop"

        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0"}), \
                patch.object(worker.ServerSource, "_stream_once", fake_stream):
            flip = worker.ServerSource({"question": "q", "partial": ""},
                                       "http://127.0.0.1:38400/v1/chat/completions", "model",
                                       scheduler=queue, phone=FLIP)
            self.assertTrue(first_started.wait(2))
            fold = worker.ServerSource({"question": "q", "partial": ""},
                                       "http://127.0.0.1:38400/v1/chat/completions", "model",
                                       scheduler=queue, phone=FOLD)
            self.assertTrue(MultiPhoneCoordinatorTest.wait_for(lambda: queue.waiting_phones() == (FOLD,)))
            fail_first.set()
            flip.worker.join(2)
            fold.worker.join(2)
            try:
                self.assertEqual(order, [FLIP, FOLD])
                self.assertTrue(flip.snapshot()[-1])
                self.assertEqual(fold.snapshot()[0], b"Fold answer.")
            finally:
                flip.close()
                fold.close()

    def test_capped_stream_continues_the_same_answer(self):
        fake = FakeHTTP(lambda _body, index: [event("First part. ", finish="length"), b"data: [DONE]\n"]
                        if index == 0 else [event("Last part.", finish="stop"), b"data: [DONE]\n"])
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0", "OPOS_GPU_LINK_REASONING_EFFORT": "none"}), \
                patch.object(worker.http.client, "HTTPConnection", fake):
            source = worker.ServerSource({"question": "A question", "partial": ""},
                                         "http://127.0.0.1:38101/v1/chat/completions", "model",
                                         scheduler=worker.ModelTurnQueue(), phone=FLIP)
            try:
                source.worker.join(2)
                self.assertFalse(source.worker.is_alive())
                self.assertEqual(source.snapshot()[0], b"First part. Last part.")
                self.assertEqual(len(fake.requests), 2)
                self.assertTrue(all(1 <= body["max_tokens"] <= 128 for body in fake.requests))
                for body in fake.requests:
                    self.assertEqual(body.get("chat_template_kwargs"), {"enable_thinking": False})
                self.assertEqual(fake.requests[1]["messages"][-1],
                                 {"role": "assistant", "content": "First part. "})
            finally:
                source.close()

    def test_long_answer_yields_to_waiting_phone_before_finishing(self):
        queue = worker.ModelTurnQueue()
        first_started = threading.Event()
        first_can_finish = threading.Event()
        order = []

        def fake_stream(source, prefix):
            order.append((source.phone, prefix))
            if source.phone == FLIP and not prefix:
                first_started.set()
                self.assertTrue(first_can_finish.wait(2))
                with source.lock:
                    source.data = b"First part. "
                    source.finish = "length"
            elif source.phone == FLIP:
                with source.lock:
                    source.data += b"Last part."
                    source.finish = "stop"
            else:
                with source.lock:
                    source.data = b"Fold answer."
                    source.finish = "stop"

        def job():
            return {"question": "A question", "partial": ""}
        with patch.dict("os.environ", {"OPOS_GPU_LINK_GUARD": "0"}), \
                patch.object(worker.ServerSource, "_stream_once", fake_stream):
            flip = worker.ServerSource(job(), "http://127.0.0.1:38400/v1/chat/completions", "model",
                                       scheduler=queue, phone=FLIP)
            self.assertTrue(first_started.wait(2))
            fold = worker.ServerSource(job(), "http://127.0.0.1:38400/v1/chat/completions", "model",
                                       scheduler=queue, phone=FOLD)
            self.assertTrue(MultiPhoneCoordinatorTest.wait_for(lambda: FOLD in queue.waiting_phones()))
            first_can_finish.set()
            flip.worker.join(2)
            fold.worker.join(2)
            try:
                self.assertFalse(flip.worker.is_alive())
                self.assertFalse(fold.worker.is_alive())
                self.assertEqual([phone for phone, _ in order], [FLIP, FOLD, FLIP])
                self.assertEqual(order[-1][1], "First part. ")
                self.assertEqual(flip.snapshot()[0], b"First part. Last part.")
                self.assertEqual(fold.snapshot()[0], b"Fold answer.")
            finally:
                flip.close()
                fold.close()


if __name__ == "__main__":
    unittest.main()
