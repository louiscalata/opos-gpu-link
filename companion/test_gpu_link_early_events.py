"""Model-server events raised before the phone link subscribes still reach the operator."""
import queue
import threading
import unittest
from types import SimpleNamespace
from unittest.mock import patch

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


def companion_lines(rt):
    """Run one companion session against rt and return the lines it queued, in order."""
    app = link.Companion.__new__(link.Companion)
    app.running, app.events = True, queue.SimpleQueue()
    app.args = SimpleNamespace(model=LEAD, runtime=rt, extra_models=[])
    with patch.object(link, "StandIn"):
        app._start_worker(worker.PC("127.0.0.1:38641", bytes(range(32))))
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
                         "Error: Model port is busy. Free it, then retry.")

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

        with patch.object(link, "StandIn", Blocking):
            app._start_worker(worker.PC("127.0.0.1:38641", bytes(range(32))))
            self.assertTrue(listening.wait(2))
            app.generation += 1  # what _stop_worker does first, before the worker unlistens
            rt._watch_event({"port": 18090, "status": "restarted"})
            self.assertEqual(len(rt.callbacks), 1)  # the stale listener is still registered
            self.assertEqual([e["status"] for e in rt.held_events], ["restarted"])
            release.set()
            app.worker.join(2)
        self.assertNotIn("Model server for Nemotron 3.5 Bolt restarted.", drain(app))
        app.generation += 1  # leave the stale generation behind before the next session
        with patch.object(link, "StandIn"):
            app._start_worker(worker.PC("127.0.0.1:38641", bytes(range(32))))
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

        with patch.object(link, "StandIn", Blocking):
            app._start_worker(worker.PC("127.0.0.1:38641", bytes(range(32))))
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


if __name__ == "__main__":
    unittest.main()
