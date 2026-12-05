import unittest
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import demo_smoke as smoke


def snapshot(phone=None, gpu=None, g1=None, m1=None, *, identified=True):
    # The full host snapshot returns request metadata beside phone, gpu and models.
    data = {"boot": "service-boot", "rev": 4, "presets": [],
            "phone": {"ready": True, "answer": phone},
            "gpu": {"ready": True, "answer": gpu, "link": {}},
            "models": [{"pane": "m1", "kind": "phone", "ready": True, "answer": m1},
                       {"pane": "g1", "kind": "pc", "ready": True, "answer": g1}]}
    if identified:
        data.update(request_id_version=2, request_id_epoch="a" * 32)
    return data


class DemoSmokeTests(unittest.TestCase):
    def setUp(self):
        self.phone = MagicMock()
        self.request_id = "b" * 32
        patcher = patch.object(smoke.uuid, "uuid4", return_value=SimpleNamespace(hex=self.request_id))
        patcher.start()
        self.addCleanup(patcher.stop)
        self.done = {"request_id": self.request_id,
                     "question": "check", "state": "done", "text": "some answer"}

    def test_same_request_must_finish_on_every_expected_pane(self):
        older = dict(self.done, request_id="older")
        self.phone.api.side_effect = [
            snapshot(older, older, older, older),
            snapshot(self.done, dict(self.done, state="answering"), older, self.done),
            snapshot(self.done, self.done, self.done, self.done),
        ]
        smoke.check(self.phone, ["phone", "gpu", "m1", "g1"], "check", 10, sleep=lambda _: None)
        self.assertEqual(self.phone.api.call_count, 3)
        self.phone.api.assert_any_call({"action": "ask", "question": "check",
                                       "panes": ["phone", "gpu", "m1", "g1"],
                                       "request_id": self.request_id, "request_id_epoch": "a" * 32})

    def test_unadvertised_identity_is_still_verified_when_echoed(self):
        self.phone.api.side_effect = [
            snapshot(identified=False),
            snapshot(self.done, self.done, identified=False),
        ]
        smoke.check(self.phone, ["phone", "gpu"], "check", 10)
        self.assertEqual(self.phone.api.call_count, 2)
        self.assertEqual(self.phone.api.call_args.args[0], dict(
            action="ask", question="check", panes=["phone", "gpu"], request_id=self.request_id))

    def test_legacy_tracks_only_fresh_ids_returned_by_one_post(self):
        old = dict(self.done, request_id=None, id="old")
        new_phone = dict(old, id="new-phone")
        new_gpu = dict(old, id="new-gpu")
        for returned, polled, error in (
            (snapshot(new_phone, dict(new_gpu, state="answering")), snapshot(new_phone, new_gpu), None),
            (snapshot(new_phone, old), None, "fresh Ask receipt for gpu"),
            (snapshot(new_phone, dict(new_gpu, state="answering")), snapshot(new_phone, old), "gpu"),
        ):
            with self.subTest(error=error):
                self.phone.reset_mock()
                self.phone.api.side_effect = [snapshot(old, old, identified=False), returned, polled]
                clock = iter([0, 1, 11])
                args = (self.phone, ["phone", "gpu"], "check", 10)
                kwargs = dict(sleep=lambda _: None, monotonic=lambda clock=clock: next(clock))
                if error:
                    with self.assertRaisesRegex(ValueError, error):
                        smoke.check(*args, **kwargs)
                else:
                    smoke.check(*args, **kwargs)
                self.assertEqual(sum(bool(call.args) for call in self.phone.api.call_args_list), 1)

    def test_invalid_advertised_epoch_refuses_before_post(self):
        self.phone.api.return_value = dict(snapshot(), request_id_epoch=None)
        with self.assertRaisesRegex(smoke.AskNotSentError, "no valid request epoch"):
            smoke.check(self.phone, ["phone", "gpu"], "check", 10)
        self.phone.api.assert_called_once_with()

    def test_started_is_not_success_and_older_answers_do_not_count(self):
        self.phone.api.side_effect = [
            snapshot(),
            snapshot(dict(self.done, state="answering"), dict(self.done, request_id="older")),
        ]
        clock = iter([0, 11])
        with self.assertRaisesRegex(ValueError, "phone, gpu"):
            smoke.check(self.phone, ["phone", "gpu"], "check", 10, monotonic=lambda: next(clock))

    def test_empty_and_failed_terminal_rows_fail(self):
        for answer, error in [(dict(self.done, text=" "), "empty text"),
                              (dict(self.done, state="failed"), "failed")]:
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error):
                smoke.pending_answers(snapshot(self.done, answer), ["phone", "gpu"], self.request_id, "check")

    def test_missing_lane_refuses_before_ask(self):
        data = snapshot()
        data["models"] = []
        self.phone.api.return_value = data
        with self.assertRaisesRegex(ValueError, "g1"):
            smoke.check(self.phone, ["phone", "gpu", "g1"], "check", 10)
        self.phone.api.assert_called_once_with()

    def test_readiness_check_never_asks(self):
        self.phone.api.return_value = snapshot()
        smoke.check(self.phone, ["phone", "gpu", "g1"], None, 10)
        self.phone.api.assert_called_once_with()

    def test_owned_forward_is_removed_after_failure(self):
        with (patch.object(smoke.subprocess, "run", return_value=SimpleNamespace(stdout="34567\n")) as run,
              patch.object(smoke, "check", side_effect=ValueError("incomplete")),
              patch("sys.stderr")):
            with self.assertRaises(SystemExit):
                smoke.main(["--serial", "TEST", "--panes", "phone", "gpu", "--question", "check"])
        self.assertEqual(run.call_args_list[0].args[0], ["adb", "-s", "TEST", "forward", "tcp:0", "tcp:8765"])
        self.assertEqual(run.call_args_list[1].args[0], ["adb", "-s", "TEST", "forward", "--remove", "tcp:34567"])
