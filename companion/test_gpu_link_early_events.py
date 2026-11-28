"""Model-server events raised before the phone link subscribes still reach the operator."""
import queue
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import gpu_link_autosetup as setup
import gpu_link_worker as worker
import opos_gpu_link as link

LEAD = setup.ALIAS


def runtime():
    rt = setup.Runtime()
    rt.lanes = [dict(id=LEAD, label="Original", maker="Local", on_gpu=True,
                     url="http://127.0.0.1:18090/v1/chat/completions")]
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
    lines = []
    while not app.events.empty():
        lines.append(app.events.get()[1])
    return app, lines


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
        self.assertEqual(lines, ["Model server stopped. Restarting it.", "Model server restarted.",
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
        self.assertEqual(lines[0], "A model is ready after recovery.")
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


if __name__ == "__main__":
    unittest.main()
