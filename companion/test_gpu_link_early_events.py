"""Model-server events raised before the phone link subscribes still reach the operator."""

import http.client
import queue
import threading
import unittest
from types import SimpleNamespace
from unittest.mock import ANY, MagicMock, patch

import gpu_link_autosetup as setup
import gpu_link_worker as worker
import opos_gpu_link as link

LEAD = setup.ALIAS


def runtime():
    rt = setup.Runtime()
    rt.lanes = [dict(id=LEAD, label="Nemotron 3.5 Bolt", maker="NVIDIA", on_gpu=True,
                     url="http://127.0.0.1:18090/v1/chat/completions"),
                dict(id="g1", label="Granite 4.1 3B", maker="IBM", on_gpu=True,
                     url="http://127.0.0.1:18091/v1/chat/completions")]
    rt.on_gpu, rt.evidence = True, ["VRAM rose"]
    rt.launches = {18090: {"alias": LEAD}}
    return rt


def fake_phone():
    pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
    pc.send = MagicMock(return_value=(200, {"accepted": 0}))
    return pc


def companion_lines(rt):
    """Run one companion session against rt and return the lines it queued, in order."""
    app = link.Companion.__new__(link.Companion)
    app.running, app.events = True, queue.SimpleQueue()
    app.args = SimpleNamespace(model=LEAD, runtime=rt, extra_models=[])
    with patch.object(link, "AnswerWorker"):
        app._start_worker(fake_phone())
        app.worker.join(2)
    return app, drain(app)


def drain_raw(app):
    events = []
    while not app.events.empty():
        events.append(app.events.get())
    return events


def drain(app):
    lines = []
    while not app.events.empty():
        event = app.events.get()
        lines.append(event[1] if isinstance(event, tuple) else event)
    return lines


class EarlyRuntimeEvents(unittest.TestCase):
    def test_restart_failure_is_not_reported_during_shutdown(self):
        rt = runtime()
        rt.stopping.set()
        rt._watch_event({"port": 18090, "status": "restart_failed"})
        self.assertEqual(rt.held_events, [])

    def test_failed_restart_before_subscribe_reaches_companion_once(self):
        rt = runtime()
        rt._watch_event({"port": 18090, "status": "restart_failed"})
        _, lines = companion_lines(rt)
        self.assertIn("Model server restart attempt for Nemotron 3.5 Bolt failed.", lines)
        _, next_lines = companion_lines(rt)
        self.assertNotIn("Model server restart attempt for Nemotron 3.5 Bolt failed.", next_lines)

    def test_restart_failure_is_coalesced_and_cleared_by_recovery(self):
        rt = runtime()
        rt._watch_event({"port": 18090, "status": "restart_failed"})
        rt._watch_event({"port": 18090, "status": "restart_failed"})
        self.assertEqual([event["status"] for event in rt.held_events], ["restart_failed"])
        rt._watch_event({"port": 18090, "status": "restarted"})
        _, lines = companion_lines(rt)
        self.assertEqual(lines[0], "Model server for Nemotron 3.5 Bolt restarted.")
        self.assertFalse(any("failed" in line for line in lines))

    def test_new_lane_status_removes_held_restart_failure_even_when_accepted(self):
        for status in ("restart_pending", "restarted", "gave_up", "fallback", "fallback_failed",
                       "port_busy", "ownership_refused", "cleanup_failed", "supervisor_error"):
            with self.subTest(status=status):
                rt = runtime()
                rt._watch_event({"port": 18090, "status": "restart_failed"})
                rt.callbacks.append(lambda event: True)
                rt._notify({"lane": LEAD, "status": status, "revision": 1})
                self.assertFalse(any(event["status"] == "restart_failed" for event in rt.held_events))

    def test_event_before_subscribe_is_replayed_once_in_order(self):
        rt = runtime()
        rt._watch_event({"port": 18090, "status": "restart_pending"})
        rt._watch_event({"port": 18090, "status": "restarted"})
        seen = []
        rt.listen(seen.append)
        rt._notify({"lane": LEAD, "status": "gave_up", "revision": 0})
        self.assertEqual([e["status"] for e in seen], ["restart_pending", "restarted", "gave_up"])
        self.assertEqual(rt.held_events, [])
        later = []
        rt.listen(later.append)  # already delivered: a second listener gets no replay
        self.assertEqual(later, [])

    def test_events_held_between_sessions_reach_the_next_listener(self):
        rt = runtime()
        first = []
        rt.listen(first.append)
        rt.unlisten(first.append)
        rt._notify({"lane": LEAD, "status": "fallback", "revision": 1})
        second = []
        rt.listen(second.append)
        self.assertEqual(first, [])
        self.assertEqual([e["status"] for e in second], ["fallback"])

    def test_companion_prints_early_restart_once_and_flags_ready(self):
        rt = runtime()
        rt._watch_event({"port": 18090, "status": "restart_pending"})
        rt._watch_event({"port": 18090, "status": "restarted"})
        app, lines = companion_lines(rt)
        self.assertEqual(lines, ["Model server for Nemotron 3.5 Bolt stopped. Restarting it.",
                                 "Model server for Nemotron 3.5 Bolt restarted.",
                                 "Reconnecting if the phone is ready."])
        _, again = companion_lines(rt)
        self.assertEqual(again, ["Reconnecting if the phone is ready."])  # no duplicate replay
        self.assertTrue(rt.lead_recovered())
        self.assertIsNone(rt.on_gpu)
        self.assertIsNone(rt.lanes[0]["on_gpu"])
        self.assertEqual(app._ready_words("Ready for questions on the phone."),
                         "Ready for questions on the phone. GPU not rechecked after recovery.")

    def test_early_fallback_is_printed(self):
        rt = runtime()
        rt._notify({"lane": LEAD, "status": "fallback", "revision": 1})
        app, lines = companion_lines(rt)
        self.assertEqual(lines[0], "A replacement for Nemotron 3.5 Bolt is ready after recovery.")
        self.assertTrue(app._ready_words("Ready.").endswith("GPU not rechecked after recovery."))

    def test_ready_words_unchanged_without_recovery(self):
        rt = runtime()
        app, lines = companion_lines(rt)
        self.assertEqual(lines, ["Reconnecting if the phone is ready."])
        self.assertFalse(rt.lead_recovered())
        self.assertTrue(rt.on_gpu)
        self.assertEqual(app._ready_words("Ready for questions on the phone."),
                         "Ready for questions on the phone.")
        app.args = SimpleNamespace(runtime=None)
        self.assertEqual(app._ready_words("Ready."), "Ready.")

    def test_extra_lane_restart_does_not_flag_the_lead(self):
        rt = runtime()
        rt._notify({"lane": "g1", "status": "restarted", "revision": 0})
        self.assertFalse(rt.lead_recovered())
        app, lines = companion_lines(rt)
        self.assertEqual(lines[0], "Model server for Granite 4.1 3B restarted.")
        self.assertEqual(app._ready_words("Ready."), "Ready.")

    def test_fallback_names_the_replaced_model(self):
        rt = runtime()
        rt.lanes[0]["label"] = "Qwen3 4B"  # the runtime relabels the lane before it notifies
        rt._notify({"lane": LEAD, "status": "fallback", "revision": 1, "model": "Nemotron 3.5 Bolt"})
        _, lines = companion_lines(rt)
        self.assertEqual(lines[0], "A replacement for Nemotron 3.5 Bolt is ready after recovery.")

    def test_unnamed_or_unprintable_model_keeps_the_plain_line(self):
        self.assertEqual(link.runtime_event_line({"status": "restarted"}), "Model server restarted.")
        self.assertEqual(link.runtime_event_line({"status": "restarted", "model": "bad\nname"}),
                         "Model server restarted.")
        self.assertEqual(link.runtime_event_line({"status": "port_busy", "model": "Nemotron 3.5 Bolt"}),
                         "Error: Model port is busy. Free it, then restart GPU Link.")

    def test_event_reaching_a_stopped_session_is_held_for_the_next(self):
        rt = runtime()
        app = link.Companion.__new__(link.Companion)
        app.running, app.events = True, queue.SimpleQueue()
        app.args = SimpleNamespace(model=LEAD, runtime=rt, extra_models=[])
        listening, release = threading.Event(), threading.Event()

        class Blocking:
            def __init__(self, *_args, **_kwargs):
                pass

            def run(self, _stop):
                listening.set()
                release.wait(5)  # hold run() before its finally can unlisten

        with patch.object(link, "AnswerWorker", Blocking):
            app._start_worker(fake_phone())
            self.assertTrue(listening.wait(2))
            app.generation += 1  # what _stop_worker does first, before the worker unlistens
            rt._watch_event({"port": 18090, "status": "restarted"})
            self.assertEqual(len(rt.callbacks), 1)  # the stale listener is still registered
            self.assertEqual([e["status"] for e in rt.held_events], ["restarted"])
            release.set()
            app.worker.join(2)
        self.assertNotIn("Model server for Nemotron 3.5 Bolt restarted.", drain(app))
        app.generation += 1  # leave the stale generation behind before the next session
        with patch.object(link, "AnswerWorker"):
            app._start_worker(fake_phone())
            app.worker.join(2)
        self.assertEqual(drain(app), ["Model server for Nemotron 3.5 Bolt restarted.",
                                      "Reconnecting if the phone is ready."])
        self.assertEqual(rt.held_events, [])

    def test_line_accepted_just_before_stop_survives_tick(self):
        rt = runtime()
        app = link.Companion.__new__(link.Companion)
        app.running, app.events = True, queue.SimpleQueue()
        app.args = SimpleNamespace(model=LEAD, runtime=rt, extra_models=[])
        listening, release = threading.Event(), threading.Event()

        class Blocking:
            def __init__(self, *_args, **_kwargs):
                pass

            def run(self, _stop):
                listening.set()
                release.wait(5)

        with patch.object(link, "AnswerWorker", Blocking):
            app._start_worker(fake_phone())
            self.assertTrue(listening.wait(2))
            rt._watch_event({"port": 18090, "status": "restarted"})  # accepted while current
            app.generation += 1  # then the session is invalidated before tick() shows it
            release.set()
            app.worker.join(2)
        shown = []
        for event in drain_raw(app):
            if not isinstance(event, tuple) or event[0] == app.generation:
                shown.append(event[1] if isinstance(event, tuple) else event)
        self.assertIn("Model server for Nemotron 3.5 Bolt restarted.", shown)


class Recorder:
    def __init__(self):
        self.lines = []

    def set(self, message):
        self.lines.append(message)

    def get(self):
        return self.lines[-1] if self.lines else ""


def offline_companion(rt):
    """A companion that has not passed the model check, so no session listens to rt."""
    app = link.Companion.__new__(link.Companion)
    app.running, app.headless, app.events = True, True, queue.SimpleQueue()
    app.args = SimpleNamespace(model=LEAD, runtime=rt, extra_models=[], always_allow=True,
                               server="http://127.0.0.1:18090/v1/chat/completions")
    app.status, app.clock = Recorder(), lambda: 100.0
    app.bridge = MagicMock()
    app.bridge.authorized.return_value = True
    app.bridge.forward_present.return_value = True
    app.granted, app.online, app.detached_at = True, False, None
    app.preflight_thread = app.preflight_done = app.preflight_cancel = None
    app.worker = app.worker_stop = None
    app.next_try, app.retry_delay, app.blocked_until_detach = 0, 3, False
    app.session_pc, app.session_launch_failed = object(), False
    app.window_held_error = None
    app.window_extra_errors = {}
    app.window_extra_seqs = {}
    app.window_held_seq = 0
    app.app_control_thread = None
    app.app_control_failed = False
    app.preflight_answered = False
    app.link_probe_thread = None
    return app


MODEL_CHECK_FAILED = "Error: Model check failed. Check the model server and selected model; retrying."


def gave_up_while_unlistened(rt):
    rt._watch_event({"port": 18090, "status": "restart_pending"})
    rt._notify({"lane": LEAD, "status": "gave_up", "revision": 0})


class HeldErrorsWithoutSession(unittest.TestCase):
    PENDING = "Model server for Nemotron 3.5 Bolt stopped. Restarting it."
    GAVE_UP = "Error: Model server for Nemotron 3.5 Bolt could not be restarted. Check its log, then retry."

    def test_failed_model_check_shows_the_held_gave_up_error(self):
        rt = runtime()
        gave_up_while_unlistened(rt)
        app = offline_companion(rt)
        app.preflight_thread = threading.Thread(target=lambda: None)
        app.preflight_thread.start()
        app.preflight_done, app.preflight_cancel = threading.Event(), threading.Event()
        app.preflight_done.set()
        app.preflight_result = False
        with patch("builtins.print") as printed:
            app._finish_preflight(True, True)
        # The visible status names the cause, set once: no "Model check failed" flash first.
        self.assertEqual(app.status.lines, [self.GAVE_UP])
        printed.assert_called_once_with("GPU Link: " + self.PENDING, flush=True)
        self.assertEqual(rt.held_events, [])  # shown once, never replayed as stale lines later

    def test_failed_model_check_without_a_held_error_keeps_its_own_status(self):
        app = offline_companion(runtime())
        app.preflight_thread = threading.Thread(target=lambda: None)
        app.preflight_thread.start()
        app.preflight_done, app.preflight_cancel = threading.Event(), threading.Event()
        app.preflight_done.set()
        app.preflight_result = False
        app._finish_preflight(True, True)
        self.assertEqual(app.status.lines, [MODEL_CHECK_FAILED])

    def test_server_down_before_the_check_shows_the_held_gave_up_error(self):
        rt = runtime()
        gave_up_while_unlistened(rt)
        app = offline_companion(rt)
        down = link.RetryLater(link.MODEL_SERVER_UNAVAILABLE, model_server=True)
        with patch.object(app, "_connect", side_effect=down), patch("builtins.print"):
            app.tick()
        self.assertEqual(app.status.lines, [self.GAVE_UP])  # no "Model server unavailable" flash
        self.assertEqual(rt.held_events, [])

    def test_held_non_errors_wait_for_the_next_session(self):
        rt = runtime()
        gave_up_while_unlistened(rt)
        rt._notify({"lane": "g1", "status": "restarted", "revision": 0})
        app = offline_companion(rt)
        with patch("builtins.print") as printed:
            app._show_held_runtime_errors()
        self.assertEqual(app.status.lines, [self.GAVE_UP])  # the error is the status
        printed.assert_called_once_with("GPU Link: " + self.PENDING, flush=True)  # before it, separately
        self.assertEqual([e["status"] for e in rt.held_events], ["restarted"])
        no_errors = offline_companion(runtime())
        no_errors._show_held_runtime_errors()
        self.assertEqual(no_errors.status.lines, [])


class NotingRecorder(Recorder):
    """Records the current status and separate printed lines in one ordered log."""

    def __init__(self):
        super().__init__()
        self.log = []

    def set(self, message):
        super().set(message)
        self.log.append(("status", message))

    def note(self, message):
        self.log.append(("note", message))

    def notes(self):
        return [message for kind, message in self.log if kind == "note"]


class HeldErrorsKeepTheCurrentStep(unittest.TestCase):
    PENDING = HeldErrorsWithoutSession.PENDING
    GAVE_UP = HeldErrorsWithoutSession.GAVE_UP
    PAUSED = "Phone paused. Replug or allow USB access to resume."

    def noting_companion(self, rt):
        app = offline_companion(rt)
        app.status = NotingRecorder()
        return app

    def test_unplugged_phone_prints_the_gave_up_error_once_after_phone_paused(self):
        rt = runtime()
        gave_up_while_unlistened(rt)
        app = self.noting_companion(rt)
        app.bridge.authorized.return_value = False  # unplugged or awaiting USB authorization
        app.tick()
        app.tick()
        self.assertEqual(app.status.log[:3], [("status", self.PAUSED), ("note", self.PENDING),
                                              ("note", self.GAVE_UP)])
        self.assertEqual(app.status.notes(), [self.PENDING, self.GAVE_UP])  # no duplicate
        self.assertEqual(app.status.lines[-1], self.PAUSED)  # the step to follow stays current
        self.assertEqual(rt.held_events, [])

    def test_gave_up_while_unplugged_prints_on_the_next_tick(self):
        rt = runtime()
        app = self.noting_companion(rt)
        app.bridge.authorized.return_value = False
        app.tick()
        self.assertEqual(app.status.notes(), [])
        gave_up_while_unlistened(rt)  # the watchdog gives up while the phone is still away
        rt._notify({"lane": "g1", "status": "restarted", "revision": 0})
        app.tick()
        self.assertEqual(app.status.notes(), [self.PENDING, self.GAVE_UP])
        self.assertEqual(app.status.lines[-1], self.PAUSED)
        self.assertEqual([e["status"] for e in rt.held_events], ["restarted"])  # for the next session

    def test_same_text_without_the_model_server_flag_keeps_its_own_status(self):
        # The typed flag alone decides: the model-server retry's own text without it is
        # treated like any other retry, so the held error prints separately.
        rt = runtime()
        gave_up_while_unlistened(rt)
        app = self.noting_companion(rt)
        with patch.object(app, "_connect", side_effect=link.RetryLater(
                link.MODEL_SERVER_UNAVAILABLE, model_server=False)):
            app.tick()
        self.assertEqual(app.status.notes(), [self.PENDING, self.GAVE_UP])
        self.assertEqual(app.status.lines, [link.MODEL_SERVER_UNAVAILABLE])

    def test_unverified_usb_link_stays_the_status_and_error_prints_separately(self):
        rt = runtime()
        gave_up_while_unlistened(rt)
        app = self.noting_companion(rt)
        lost = link.RetryLater(link.USB_LINK_UNVERIFIED)
        with patch.object(app, "_connect", side_effect=lost):
            app.tick()
            app.next_try = 0
            app.tick()
        self.assertEqual(app.status.log[-1], ("status", link.USB_LINK_UNVERIFIED))
        first = app.status.log.index(("status", link.USB_LINK_UNVERIFIED))
        self.assertEqual(app.status.log[first + 1:first + 3],
                         [("note", self.PENDING), ("note", self.GAVE_UP)])
        self.assertEqual(app.status.notes(), [self.PENDING, self.GAVE_UP])  # printed once
        self.assertEqual(rt.held_events, [])

    def test_model_server_retry_still_names_the_cause_as_status(self):
        rt = runtime()
        gave_up_while_unlistened(rt)
        app = self.noting_companion(rt)
        with patch.object(app, "_connect", side_effect=link.RetryLater(link.MODEL_SERVER_UNAVAILABLE,
                                                                       model_server=True)):
            app.tick()
        self.assertEqual(app.status.notes(), [self.PENDING])
        self.assertEqual(app.status.lines, [self.GAVE_UP])  # set once: no flicker from the retry line

    def test_broken_stdout_during_the_diagnostic_still_schedules_the_usb_retry(self):
        class RaisingStdout:
            def __init__(self, error):
                self.error = error

            def write(self, _text):
                raise self.error

            def flush(self):
                raise self.error

        for broken in (BrokenPipeError(32, "Broken pipe"), ValueError("I/O operation on closed file")):
            with self.subTest(error=type(broken).__name__):
                rt = runtime()
                gave_up_while_unlistened(rt)
                app = offline_companion(rt)
                app.status = Recorder()  # window status: the diagnostic goes to the terminal
                stdout = RaisingStdout(broken)
                with patch.object(app, "_connect", side_effect=link.RetryLater(link.USB_LINK_UNVERIFIED)), \
                        patch.object(app, "_schedule_retry", wraps=app._schedule_retry) as retry, \
                        patch("sys.stdout", stdout):
                    app.tick()  # must not raise
                retry.assert_called_once_with()
                self.assertEqual(app.status.lines[-1], link.USB_LINK_UNVERIFIED)
                self.assertEqual(rt.held_events, [])

    def test_broken_terminal_stdout_still_schedules_the_retry(self):
        class RaisingStdout:
            def __init__(self, error):
                self.error = error

            def write(self, _text):
                raise self.error

            def flush(self):
                raise self.error

        down = link.RetryLater(link.MODEL_SERVER_UNAVAILABLE, model_server=True)
        for broken in (BrokenPipeError(32, "Broken pipe"), OSError(5, "Input/output error"),
                       ValueError("I/O operation on closed file")):
            for error in (link.RetryLater(link.USB_LINK_UNVERIFIED), down):
                for held in (True, False):
                    with self.subTest(error=type(broken).__name__, retry=str(error), held=held):
                        rt = runtime()
                        if held:
                            gave_up_while_unlistened(rt)
                        app = offline_companion(rt)
                        app.status = link.ConsoleStatus()  # terminal mode: every status write prints
                        with patch.object(app, "_connect", side_effect=error), \
                                patch.object(app, "_schedule_retry", wraps=app._schedule_retry) as retry, \
                                patch("sys.stdout", RaisingStdout(broken)):
                            app.tick()  # must not raise
                        retry.assert_called_once_with()
                        self.assertEqual(app.next_try, 103.0)
                        self.assertEqual(rt.held_events, [])

    def test_console_note_prints_without_changing_the_status(self):
        status = link.ConsoleStatus()
        with patch("builtins.print") as printed:
            status.set(link.USB_LINK_UNVERIFIED)
            status.note(self.GAVE_UP)
            status.set(link.USB_LINK_UNVERIFIED)  # still current: not printed again
        self.assertEqual([c.args[0] for c in printed.call_args_list],
                         ["GPU Link: " + link.USB_LINK_UNVERIFIED, "GPU Link: " + self.GAVE_UP])
        self.assertEqual(status.last, link.USB_LINK_UNVERIFIED)

    def test_window_status_without_note_prints_the_line_to_the_terminal(self):
        app = link.Companion.__new__(link.Companion)
        app.status = Recorder()
        with patch("builtins.print") as printed:
            app._note(self.GAVE_UP)
        printed.assert_called_once_with("GPU Link: " + self.GAVE_UP, flush=True)
        self.assertEqual(app.status.lines, [])


class HeldErrorAfterReplug(unittest.TestCase):
    """Unplugged when the watchdog gives up, then replugged while the server stays down."""

    PENDING = HeldErrorsWithoutSession.PENDING
    GAVE_UP = HeldErrorsWithoutSession.GAVE_UP
    PAUSED = HeldErrorsKeepTheCurrentStep.PAUSED
    DOWN = link.RetryLater(link.MODEL_SERVER_UNAVAILABLE, model_server=True)

    def unplugged_then_replugged(self, app, rt):
        app.bridge.authorized.return_value = False
        app.tick()
        gave_up_while_unlistened(rt)  # the watchdog gives up while the phone is away
        app.tick()
        app.tick()
        app.bridge.authorized.return_value = True  # replugged; the server is still down

    def retry(self, app, error=DOWN):
        app.next_try = 0
        with patch.object(app, "_connect", side_effect=error):
            app.tick()

    def printed(self, printed):
        return [c.args[0] for c in printed.call_args_list]

    def test_window_shows_the_held_error_as_status_after_replug(self):
        rt = runtime()
        app = offline_companion(rt)  # Recorder has no note(): the window's StringVar
        with patch("builtins.print") as printed:
            self.unplugged_then_replugged(app, rt)
            # The pause stays the status; the window names the error on its own line.
            self.assertEqual(app.status.lines[-1], self.PAUSED)
            self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))
            self.assertEqual(app._window_error_line(), self.GAVE_UP)
            self.retry(app)
            self.assertEqual(app.status.lines[-1], self.GAVE_UP)
            self.retry(app)  # every later model-server retry still names the cause
            self.assertEqual(app.status.lines[-1], self.GAVE_UP)
            self.assertNotIn(link.MODEL_SERVER_UNAVAILABLE, app.status.lines)  # no flicker
        # The terminal got each line once, while the phone was away.
        self.assertEqual(self.printed(printed), ["GPU Link: " + self.PENDING, "GPU Link: " + self.GAVE_UP])
        self.assertEqual(rt.held_events, [])

    def test_window_keeps_a_usb_step_and_shows_the_error_at_the_model_server_retry(self):
        rt = runtime()
        app = offline_companion(rt)
        with patch("builtins.print") as printed:
            self.unplugged_then_replugged(app, rt)
            self.retry(app, link.RetryLater(link.USB_LINK_UNVERIFIED))
            self.assertEqual(app.status.lines[-1], link.USB_LINK_UNVERIFIED)  # not displaced
            self.retry(app)
            self.assertEqual(app.status.lines[-1], self.GAVE_UP)
        self.assertEqual(len(printed.call_args_list), 2)  # no duplicate terminal print

    def test_window_drops_the_held_error_once_a_session_starts(self):
        rt = runtime()
        app = offline_companion(rt)
        with patch("builtins.print"):
            self.unplugged_then_replugged(app, rt)
            self.retry(app)
        app.preflight_thread = threading.Thread(target=lambda: None)
        app.preflight_thread.start()
        app.preflight_done, app.preflight_cancel = threading.Event(), threading.Event()
        app.preflight_done.set()
        app.preflight_result = True  # the model check passes: a session starts
        app.session_pc = object()  # what the replug's _connect paired before the check
        app.preflight_link_losses, app.app_control_failed = 0, False
        with patch.object(app, "_start_worker"):
            app._finish_preflight(True, True)
        self.assertTrue(app.online)
        self.assertIsNone(app.window_held_error)
        app.online = False  # the server stops again later, without a new watchdog error
        self.retry(app)
        self.assertEqual(app.status.lines[-1], link.MODEL_SERVER_UNAVAILABLE)

    def test_terminal_prints_the_error_once_and_keeps_its_own_status_after_replug(self):
        rt = runtime()
        app = offline_companion(rt)
        app.status = link.ConsoleStatus()
        with patch("builtins.print") as printed:
            self.unplugged_then_replugged(app, rt)
            self.retry(app)
            self.retry(app)
        lines = self.printed(printed)
        self.assertEqual(lines.count("GPU Link: " + self.GAVE_UP), 1)  # printed while away, not again
        self.assertEqual(lines.count("GPU Link: " + self.PENDING), 1)
        self.assertLess(lines.index("GPU Link: " + self.PAUSED), lines.index("GPU Link: " + self.GAVE_UP))
        self.assertEqual(lines[-1], "GPU Link: " + link.MODEL_SERVER_UNAVAILABLE)
        self.assertEqual(app.status.last, link.MODEL_SERVER_UNAVAILABLE)
        self.assertNotIn("GPU Link: " + self.PAUSED + "\n" + self.GAVE_UP, lines)
        self.assertIsNone(app.window_held_error)
        self.assertEqual(rt.held_events, [])

    def check_model(self, app, answers, probed=True):
        """Run the real model-check thread; the one-token check fails and the expected
        server answers or not. probed says whether a held error made it look."""
        app.wake = threading.Event()
        with patch.object(link, "model_server_preflight", return_value=False), \
                patch.object(link, "model_server_identified", return_value=answers) as identified:
            app._start_preflight()
            app.preflight_thread.join(2)
        if probed:
            identified.assert_called_once_with(app.args.server, app.args.model, notes=ANY)
        else:
            identified.assert_not_called()
        app.preflight_link_losses = 0
        app._finish_preflight(True, True)

    def connect_listening(self, app):
        """The paired session reconnects while the model port accepts TCP."""
        app.session_pc = object()
        with patch.object(link, "model_server_listening", return_value=True), \
                patch.object(app, "_start_preflight") as preflight:
            app._connect(True)
        preflight.assert_called_once_with()

    def test_window_drops_the_held_error_when_the_model_server_answers_again(self):
        rt = runtime()
        app = offline_companion(rt)
        with patch("builtins.print"):
            self.unplugged_then_replugged(app, rt)
            self.retry(app)
        self.assertEqual(app.status.lines[-1], self.GAVE_UP)
        self.connect_listening(app)  # the owner restarted the server by hand
        self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))  # an open port is no proof
        self.check_model(app, answers=True)  # e.g. the wrong model is selected
        self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)  # not the stale cause
        self.assertIsNone(app.window_held_error)
        app.bridge.authorized.return_value = False
        app.tick()
        self.assertEqual(app.status.lines[-1], self.PAUSED)
        self.assertEqual(app._window_error_line(), "")

    def test_open_port_without_an_answer_keeps_the_held_cause(self):
        port_busy = "Error: Model port is busy. Free it, then restart GPU Link."
        cases = (("gave_up", lambda rt: gave_up_while_unlistened(rt), self.GAVE_UP),
                 ("port_busy", lambda rt: rt._notify({"lane": LEAD, "status": "port_busy",
                                                      "revision": 0}), port_busy))
        for name, raise_error, line in cases:
            with self.subTest(held=name):
                # A hung server (process still up) or a foreign listener still accepts TCP.
                rt = runtime()
                app = offline_companion(rt)
                with patch("builtins.print"):
                    app.bridge.authorized.return_value = False
                    app.tick()
                    raise_error(rt)
                    app.tick()
                    app.bridge.authorized.return_value = True
                    for _ in range(2):  # two failed retries both name the cause
                        self.connect_listening(app)
                        self.assertEqual(app.window_held_error, (LEAD, line))
                        self.check_model(app, answers=False)
                        self.assertEqual(app.status.lines[-1], line)
                self.assertNotIn(MODEL_CHECK_FAILED, app.status.lines)
                self.assertEqual(app.window_held_error, (LEAD, line))

    def test_fresh_check_failure_wins_over_a_queued_error_the_answer_made_stale(self):
        for terminal in (False, True):
            with self.subTest(terminal=terminal):
                rt = runtime()
                app = offline_companion(rt)
                if terminal:
                    app.status = NotingRecorder()
                app.window_held_error = None if terminal else (LEAD, self.GAVE_UP)
                gave_up_while_unlistened(rt)  # queued, not yet read, when the server came back
                with patch("builtins.print"):
                    self.connect_listening(app)
                    self.check_model(app, answers=True)
                self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)
                self.assertNotIn(self.GAVE_UP, app.status.lines)
                self.assertIsNone(app.window_held_error)
                self.assertEqual(rt.held_events, [])  # dropped, never replayed to a later session
                if terminal:  # the terminal still printed what happened, once
                    self.assertEqual(app.status.notes(), [self.PENDING, self.GAVE_UP])

    def test_answer_keeps_a_held_extra_lane_error(self):
        granite = "Error: Model server for Granite 4.1 3B could not be restarted. Check its log, then retry."
        rt = runtime()
        app = offline_companion(rt)
        app.window_held_error = ("g1", granite)
        app.window_extra_errors = {"g1": granite}
        with patch("builtins.print"):
            self.connect_listening(app)
            # Only a lead error can go stale on a lead answer, so there is nothing to probe.
            self.check_model(app, answers=True, probed=False)
        self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)
        self.assertEqual(app.window_held_error, ("g1", granite))

    def test_clearing_the_lead_error_keeps_a_queued_extra_lane_error(self):
        granite = "Error: Model server for Granite 4.1 3B could not be restarted. Check its log, then retry."
        rt = runtime()
        app = offline_companion(rt)
        with patch("builtins.print"):
            app.bridge.authorized.return_value = False
            app.tick()
            # Granite and then Nemotron (the lead) give up while the phone is away.
            rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})
            gave_up_while_unlistened(rt)
            app.tick()
            self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))  # the lead outranks
            app.bridge.authorized.return_value = True
            self.connect_listening(app)
            self.check_model(app, answers=True)  # the lead server answers again
        self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)
        # Granite's failure is still unresolved, so the window still names it.
        self.assertEqual(app.window_held_error, ("g1", granite))
        app.bridge.authorized.return_value = False
        app.tick()
        self.assertEqual(app.status.lines[-1], self.PAUSED)
        self.assertEqual(app._window_error_line(), granite)
        app._clear_window_errors()  # a session starts: every held cause is gone
        self.assertIsNone(app.window_held_error)
        self.assertEqual(app.window_extra_errors, {})

    GRANITE_DOWN = "Error: Model server for Granite 4.1 3B could not be restarted. Check its log, then retry."
    GRANITE_BACK = "Model server for Granite 4.1 3B restarted."

    def test_recovered_extra_lane_leaves_the_window_error_list(self):
        for recovery in ("restarted", "fallback"):
            with self.subTest(recovery=recovery):
                rt = runtime()
                app = offline_companion(rt)
                with patch("builtins.print") as printed:
                    app.bridge.authorized.return_value = False
                    app.tick()
                    rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})
                    app.tick()
                    self.assertEqual(app._window_error_line(), self.GRANITE_DOWN)
                    rt._notify({"lane": "g1", "status": recovery, "revision": 1})
                    app.tick()
                self.assertEqual(app.status.lines[-1], self.PAUSED)
                self.assertEqual(app._window_error_line(), "")  # no stale Granite line
                self.assertIsNone(app.window_held_error)
                self.assertEqual(app.window_extra_errors, {})
                self.assertEqual(rt.held_events, [])  # taken with its error, not replayed later
                lines = self.printed(printed)
                self.assertEqual(lines[0], "GPU Link: " + self.GRANITE_DOWN)
                self.assertEqual(len(lines), 2)  # the recovery printed once, after the error
                if recovery == "restarted":
                    self.assertEqual(lines[1], "GPU Link: " + self.GRANITE_BACK)

    def test_recovery_in_the_same_batch_as_its_error_clears_it(self):
        rt = runtime()
        app = offline_companion(rt)
        rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})
        rt._notify({"lane": "g1", "status": "restarted", "revision": 1})
        with patch("builtins.print"):
            app.bridge.authorized.return_value = False
            app.tick()
            app.tick()
        self.assertEqual(app._window_error_line(), "")
        self.assertEqual(app.window_extra_errors, {})
        self.assertEqual(rt.held_events, [])

    def test_recovery_of_one_extra_lane_keeps_another_lanes_error(self):
        rt = runtime()
        rt.lanes.append(dict(id="q2", label="Qwen 3 4B", maker="Alibaba", on_gpu=True,
                             url="http://127.0.0.1:18092/v1/chat/completions"))
        qwen = "Error: Model server for Qwen 3 4B could not be restarted. Check its log, then retry."
        app = offline_companion(rt)
        with patch("builtins.print"):
            app.bridge.authorized.return_value = False
            app.tick()
            rt._notify({"lane": "q2", "status": "gave_up", "revision": 0})
            rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})
            app.tick()
            self.assertEqual(app._window_error_line(), self.GRANITE_DOWN)  # newest shown
            rt._notify({"lane": "g1", "status": "restarted", "revision": 1})
            app.tick()
        self.assertEqual(app._window_error_line(), qwen)  # Qwen is still down
        self.assertEqual(app.window_extra_errors, {"q2": qwen})

    def test_recovered_extra_lane_after_the_lead_error_cleared(self):
        rt = runtime()
        app = offline_companion(rt)
        with patch("builtins.print"):
            app.bridge.authorized.return_value = False
            app.tick()
            rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})
            gave_up_while_unlistened(rt)
            app.tick()
            app.bridge.authorized.return_value = True
            self.connect_listening(app)
            self.check_model(app, answers=True)  # the lead answers: Granite's error is shown next
            self.assertEqual(app.window_held_error, ("g1", self.GRANITE_DOWN))
            rt._notify({"lane": "g1", "status": "restarted", "revision": 1})
            app.bridge.authorized.return_value = False
            app.tick()
        self.assertEqual(app.status.lines[-1], self.PAUSED)
        self.assertEqual(app._window_error_line(), "")
        self.assertIsNone(app.window_held_error)

    def test_recovery_without_a_held_error_waits_for_the_session(self):
        rt = runtime()
        app = offline_companion(rt)
        rt._notify({"lane": "g1", "status": "restarted", "revision": 0})  # no Granite error held
        with patch("builtins.print") as printed:
            app.bridge.authorized.return_value = False
            app.tick()
            app.tick()
        printed.assert_not_called()
        self.assertEqual([e["status"] for e in rt.held_events], ["restarted"])

    def test_no_held_error_skips_the_identity_probe(self):
        # Nothing cached or queued: a server answer would clear nothing, so the failed
        # check does not spend up to two more requests on it.
        app = offline_companion(runtime())
        with patch("builtins.print"):
            self.check_model(app, answers=True, probed=False)
        self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)
        self.assertFalse(app.preflight_answered)

    def test_error_held_during_the_check_still_gets_the_identity_probe(self):
        # Nothing is held when the check starts. While it runs the watchdog gives up on
        # the lead server (queued, or already cached by Tk's thread) and the server then
        # comes back. The probe is decided after the check, so the stale
        # "Model server ... stopped." does not name the cause of this failure.
        def queued(app, rt):
            rt._notify({"lane": LEAD, "status": "gave_up", "revision": 0})
            rt._notify({"lane": LEAD, "status": "restarted", "revision": 0})

        def cached(app, rt):
            app.window_held_error = (LEAD, self.GAVE_UP)

        for name, hold in (("queued", queued), ("cached", cached)):
            with self.subTest(held=name):
                rt = runtime()
                app = offline_companion(rt)
                app.wake = threading.Event()
                self.assertFalse(app._stale_errors_to_check())

                def check(*_args, app=app, rt=rt, hold=hold, **_kwargs):
                    hold(app, rt)
                    return False

                with patch("builtins.print"), \
                        patch.object(link, "model_server_preflight", side_effect=check), \
                        patch.object(link, "model_server_identified", return_value=True) as identified:
                    app._start_preflight()
                    app.preflight_thread.join(2)
                    identified.assert_called_once_with(app.args.server, app.args.model, notes=ANY)
                    self.assertTrue(app.preflight_answered)
                    app.preflight_link_losses = 0
                    app._finish_preflight(True, True)
                self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)
                self.assertNotIn(self.GAVE_UP, app.status.lines)
                self.assertIsNone(app.window_held_error)

    def test_passed_check_does_not_probe_health(self):
        app = offline_companion(runtime())
        app.wake = threading.Event()
        app.window_held_error = (LEAD, self.GAVE_UP)  # even with a cause to clear
        with patch.object(link, "model_server_preflight", return_value=True), \
                patch.object(link, "model_server_identified") as health:
            app._start_preflight()
            app.preflight_thread.join(2)
        health.assert_not_called()
        self.assertTrue(app.preflight_result)
        self.assertFalse(app.preflight_answered)

    def test_extra_lane_error_does_not_replace_a_lead_failure(self):
        granite = "Error: Model server for Granite 4.1 3B could not be restarted. Check its log, then retry."
        rt = runtime()
        app = offline_companion(rt)
        with patch("builtins.print") as printed:
            self.unplugged_then_replugged(app, rt)
            rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})  # later, while away
            app.bridge.authorized.return_value = False
            app.tick()
            self.assertEqual(app.status.lines[-1], self.PAUSED)
            self.assertEqual(app._window_error_line(), self.GAVE_UP)  # the lead error stays shown
            app.bridge.authorized.return_value = True
            self.retry(app)
            self.assertEqual(app.status.lines[-1], self.GAVE_UP)  # the lead cause stays
        self.assertEqual(self.printed(printed), ["GPU Link: " + line for line in (
            self.PENDING, self.GAVE_UP, granite)])
        self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))

    def test_extra_lane_error_alone_keeps_the_model_server_status(self):
        granite = "Error: Model server for Granite 4.1 3B could not be restarted. Check its log, then retry."
        for terminal in (False, True):
            with self.subTest(terminal=terminal):
                rt = runtime()
                rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})
                app = offline_companion(rt)
                if terminal:
                    app.status = NotingRecorder()
                with patch("builtins.print") as printed:
                    self.retry(app)
                    self.retry(app)
                self.assertEqual(app.status.lines, [link.MODEL_SERVER_UNAVAILABLE] * 2)
                if terminal:
                    self.assertEqual(app.status.notes(), [granite])
                    self.assertIsNone(app.window_held_error)
                else:
                    self.assertEqual(self.printed(printed), ["GPU Link: " + granite])
                    self.assertEqual(app.window_held_error, ("g1", granite))
                self.assertEqual(rt.held_events, [])

    def test_window_tick_with_probed_liveness_through_unplug_and_replug(self):
        rt = runtime()
        app = offline_companion(rt)
        app.headless = False  # the window's tick: liveness comes from the off-thread probe
        app.connect_thread = app.connect_result = None
        app.root = MagicMock()
        app.bridge.authorized.side_effect = AssertionError("the window probes off Tk's thread")
        app.bridge.forward_present.side_effect = AssertionError("the window probes off Tk's thread")
        away, back = (False, False, False, None), (True, True, False, None)
        probes = []
        with patch.object(app, "_window_liveness", side_effect=lambda: probes.pop(0)), \
                patch.object(app, "_connect", side_effect=self.DOWN) as connect, \
                patch("builtins.print") as printed:
            probes[:] = [None, away]  # the first tick only starts the probe
            app.tick()
            app.tick()
            self.assertEqual(app.status.lines[-1], self.PAUSED)
            gave_up_while_unlistened(rt)  # the watchdog gives up while the phone is away
            probes[:] = [away, away]
            app.tick()
            app.tick()
            self.assertEqual(app.status.lines[-1], self.PAUSED)
            self.assertEqual(app._window_error_line(), self.GAVE_UP)
            connect.assert_not_called()
            before_replug = list(app.status.lines)
            app.next_try = 0
            probes[:] = [back]
            app.tick()  # replugged; the server is still down
            app.root.after.assert_called_with(100, app.tick)
            app.connect_thread.join(2)
            app.tick()
            app.root.after.assert_called_with(1000, app.tick)
            connect.assert_called_once_with(True, on_window=app._window_call)
            self.assertEqual(app.status.lines, before_replug + [self.GAVE_UP])
        self.assertNotIn(link.MODEL_SERVER_UNAVAILABLE, app.status.lines)
        self.assertEqual(self.printed(printed), ["GPU Link: " + self.PENDING, "GPU Link: " + self.GAVE_UP])
        self.assertEqual([call.args[0] for call in app.root.after.call_args_list],
                         [100, 1000, 1000, 1000, 100, 1000])
        self.assertEqual(rt.held_events, [])


    def test_error_after_the_identity_check_began_is_still_held(self):
        # The server answers the identity check, but the watchdog records a new lead
        # error while that check runs: the answer may predate it, so it stays held
        # (queued, or already cached by Tk's thread) and names this failure.
        def queued(app, rt):
            rt._notify({"lane": LEAD, "status": "gave_up", "revision": 1})

        def cached(app, rt):
            queued(app, rt)
            app._show_held_runtime_errors(replace_status=False)  # Tk's tick takes it

        for name, arrive in (("queued", queued), ("cached", cached)):
            with self.subTest(arrived=name):
                rt = runtime()
                app = offline_companion(rt)
                app.wake = threading.Event()
                with patch("builtins.print"):
                    gave_up_while_unlistened(rt)
                    app._show_held_runtime_errors(replace_status=False)  # cached before the check
                    self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))

                    def identified(*_args, app=app, rt=rt, arrive=arrive, **_kwargs):
                        arrive(app, rt)
                        return True

                    with patch.object(link, "model_server_preflight", return_value=False), \
                            patch.object(link, "model_server_identified", side_effect=identified):
                        app._start_preflight()
                        app.preflight_thread.join(2)
                    self.assertTrue(app.preflight_answered)
                    app.preflight_link_losses = 0
                    app._finish_preflight(True, True)
                self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))
                self.assertEqual(app.status.lines[-1], self.GAVE_UP)
                self.assertEqual(rt.held_events, [])
                self.assertIsNone(app.preflight_identity_mark)
                # The next answered check started after it, so then it is stale.
                self.check_model(app, answers=True)
                self.assertIsNone(app.window_held_error)
                self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)

    def test_queued_extra_lane_error_survives_a_lead_answer(self):
        rt = runtime()
        app = offline_companion(rt)
        app.window_held_error = (LEAD, self.GAVE_UP)
        rt._notify({"lane": "g1", "status": "gave_up", "revision": 0})  # queued, not yet taken
        with patch("builtins.print"):
            self.check_model(app, answers=True)
        self.assertEqual(app.window_held_error, ("g1", self.GRANITE_DOWN))
        self.assertEqual(app.window_extra_errors, {"g1": self.GRANITE_DOWN})
        self.assertEqual(app.status.lines[-1], MODEL_CHECK_FAILED)
        self.assertEqual(rt.held_events, [])

    def test_repeated_error_and_recovery_of_one_extra_lane(self):
        rt = runtime()
        app = offline_companion(rt)
        for status in ("gave_up", "restarted", "gave_up", "restarted", "restarted"):
            rt._notify({"lane": "g1", "status": status, "revision": 0})
        with patch("builtins.print") as printed:
            app.bridge.authorized.return_value = False
            app.tick()
            app.tick()
        self.assertIsNone(app.window_held_error)
        self.assertEqual(app.window_extra_errors, {})
        self.assertEqual(len(printed.call_args_list), 4)
        # The last recovery follows no error of its own: it waits for the session.
        self.assertEqual([e["status"] for e in rt.held_events], ["restarted"])

    def test_queued_events_are_copied_under_the_runtime_event_lock(self):
        rt = runtime()
        app = offline_companion(rt)
        entered = []

        class Lock:
            def __enter__(self):
                entered.append(True)

            def __exit__(self, *_exc):
                return False

        rt.event_lock = Lock()
        rt.held_events.append({"lane": LEAD, "status": "gave_up", "revision": 0})
        self.assertTrue(app._stale_errors_to_check())
        self.assertEqual(entered, [True])

        class Changing(list):
            fails = 1

            def __iter__(self):
                if Changing.fails:
                    Changing.fails -= 1
                    raise RuntimeError("deque mutated during iteration")
                return super().__iter__()

        app.args.runtime = SimpleNamespace(
            lanes=rt.lanes, held_events=Changing([{"lane": LEAD, "status": "gave_up", "revision": 0}]))
        self.assertTrue(app._stale_errors_to_check())  # retried after the concurrent change

    def test_identity_check_exception_still_settles_the_answer(self):
        app = offline_companion(runtime())
        app.wake = threading.Event()
        app.window_held_error = (LEAD, self.GAVE_UP)
        hook = threading.excepthook
        threading.excepthook = lambda _args: None

        def identified(*_args, **_kwargs):
            app.preflight_answered = True  # e.g. stale from an earlier check
            raise RuntimeError("boom")

        try:
            with patch.object(link, "model_server_preflight", return_value=False), \
                    patch.object(link, "model_server_identified", side_effect=identified):
                app._start_preflight()
                app.preflight_thread.join(2)
        finally:
            threading.excepthook = hook
        self.assertTrue(app.preflight_done.is_set())
        self.assertFalse(app.preflight_answered)
        self.assertEqual(app.preflight_identity_notes, [])

    def test_oversize_identity_reply_is_reported_once(self):
        app = offline_companion(runtime())
        app.window_held_error = (LEAD, self.GAVE_UP)
        note = "Model server identity not checked: its /v1/models reply is over 64 KiB."

        def identified(*_args, notes=None, **_kwargs):
            notes.append(note)
            return False

        with patch("builtins.print") as printed:
            for _ in range(2):
                app.wake = threading.Event()
                with patch.object(link, "model_server_preflight", return_value=False), \
                        patch.object(link, "model_server_identified", side_effect=identified):
                    app._start_preflight()
                    app.preflight_thread.join(2)
                app.preflight_link_losses = 0
                app._finish_preflight(True, True)
        self.assertEqual(self.printed(printed).count("GPU Link: " + note), 1)
        self.assertEqual(app.window_held_error, (LEAD, self.GAVE_UP))  # not proof: kept


class ReplayedFallbackAdvertisement(unittest.TestCase):
    EXTRA = [dict(id="g1", label="Granite 4.1 3B", maker="IBM", gpu=None)]

    def run_session(self, rt, accepted, during=lambda app: None, fail_refresh=False):
        app = link.Companion.__new__(link.Companion)
        app.running, app.events = True, queue.SimpleQueue()
        app.args = SimpleNamespace(model=LEAD, runtime=rt, extra_models=self.EXTRA)
        pc = worker.PC("127.0.0.1:38641", bytes(range(32)), "Computer")
        pc.epoch = bytes(range(16))
        sent = []
        clock = [0.0]
        listening, release, refreshed = threading.Event(), threading.Event(), threading.Event()

        def advertise(client, _models, current):
            sent.append((client, threading.current_thread(), current.revision))
            if fail_refresh and len(sent) == 2:
                raise http.client.BadStatusLine("bad reply")
            return accepted, current.revision

        class Blocking:
            def __init__(self, client, *_args, **_kwargs):
                self.client = client

            def run(self, stop):
                if self.client is not pc:
                    stop.wait(5)
                    return
                listening.set()
                if release.wait(5):
                    self.before_step()
                    if fail_refresh:
                        self.before_step()  # The failed revision is backed off.
                        clock[0] += 2
                        self.before_step()
                    refreshed.set()
                stop.wait(5)

        with patch.object(link, "advertise_runtime_models", advertise), \
                patch.object(link, "AnswerWorker", Blocking), patch.object(link, "LanePC"), \
                patch.object(link, "time", SimpleNamespace(monotonic=lambda: clock[0])):
            app._start_worker(pc)
            try:
                self.assertTrue(listening.wait(2))
                during(app)
                release.set()
                self.assertTrue(refreshed.wait(2))
                stopped = app.worker_stop.is_set()
            finally:
                release.set()
                app.worker_stop.set()
                app.worker.join(2)
        self.assertTrue(all(client is pc and owner is app.worker for client, owner, _ in sent))
        return [revision for _, _, revision in sent], stopped

    def test_replayed_fallback_does_not_repeat_a_declined_advertisement(self):
        rt = runtime()
        rt.revision = 1
        rt._notify({"lane": LEAD, "status": "fallback", "revision": 1})
        sent, stopped = self.run_session(rt, accepted=False)
        self.assertEqual(sent, [1])
        self.assertFalse(stopped)

    def test_live_fallback_does_not_retry_a_declined_advertisement(self):
        rt = runtime()

        def fallback(_app):
            rt.revision = 1
            rt._notify({"lane": LEAD, "status": "fallback", "revision": 1})

        self.assertEqual(self.run_session(rt, accepted=False, during=fallback), ([0], False))

    def test_live_fallback_after_the_first_advertisement_still_refreshes(self):
        rt = runtime()

        def fallback(_app):
            for revision in (1, 2):
                rt.revision = revision
                rt._notify({"lane": "g1", "status": "fallback", "revision": revision})

        sent, stopped = self.run_session(rt, accepted=True, during=fallback)
        self.assertEqual(sent, [0, 2])
        self.assertFalse(stopped)
        self.assertEqual(self.run_session(rt, accepted=True), ([2], False))

    def test_refresh_http_failure_retries_without_stopping_lead(self):
        rt = runtime()

        def fallback(_app):
            rt.revision = 1
            rt._notify({"lane": "g1", "status": "fallback", "revision": 1})

        self.assertEqual(self.run_session(rt, True, fallback, fail_refresh=True), ([0, 1, 1], False))
        self.assertEqual(self.run_session(rt, True), ([1], False))


if __name__ == "__main__":
    unittest.main()
