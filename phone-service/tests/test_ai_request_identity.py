# SPDX-License-Identifier: Apache-2.0
"""Request identifiers remain attached to durable answer records."""

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from opos import ai_answers
from opos.store import Store


class RequestIdentity(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.answers = ai_answers.AnswerStore(Store(self.root))

    def test_id_survives_state_changes_and_reload_without_changing_legacy_rows(self):
        request_id = "a1" * 16
        first = self.answers.ask("phone", "Same question", request_id=request_id)
        second = self.answers.ask("gpu", "Same question", request_id=request_id)
        legacy = self.answers.ask("m1", "Old client")
        self.answers.begin(first["id"])
        self.answers.fail(first["id"], "test")
        other = self.answers.ask("phone", "Same question", request_id="c3" * 16)
        self.assertEqual(self.answers.get(first["id"])["request_id"], request_id)
        self.assertEqual(other["request_id"], "c3" * 16)
        reloaded = ai_answers.AnswerStore(Store(self.root))
        self.assertEqual(reloaded.get(first["id"])["request_id"], request_id)
        self.assertEqual(reloaded.get(second["id"])["request_id"], request_id)
        self.assertNotIn("request_id", reloaded.get(legacy["id"]))

    def test_context_survives_reload_and_stays_with_its_request(self):
        first = self.answers.ask("gpu", "Same question", request_id="a1" * 16, notebook_context="First")
        self.answers.begin(first["id"])
        self.answers.pause(first["id"])
        second = self.answers.ask("gpu", "Same question", request_id="a2" * 16, notebook_context="Second")
        reloaded = ai_answers.AnswerStore(Store(self.root))
        self.assertEqual(reloaded.notebook_context(first["id"]), "First")
        self.assertEqual(reloaded.notebook_context(second["id"]), "Second")
        for answer in reloaded.snapshot()["answers"]:
            self.assertEqual(answer["question"], "Same question")
            self.assertNotIn("notebook_context", answer)

    def test_invalid_identifier_never_creates_a_record(self):
        for invalid in ("", "A" * 32, "a" * 31, "a" * 33, "g" * 32, 1, [], True):
            with self.subTest(invalid=invalid):
                with self.assertRaises(ValueError):
                    self.answers.ask("phone", "Question", request_id=invalid)
                self.assertEqual(self.answers.snapshot()["answers"], [])

    def test_old_record_with_invalid_extra_field_remains_readable(self):
        answer = self.answers.ask("phone", "Old client")
        path = self.root / f"ai-answer-{answer['id']}.json"
        saved = json.loads(path.read_text())
        saved["answer"]["request_id"] = "not-a-valid-id"
        path.write_text(json.dumps(saved))
        reloaded = ai_answers.AnswerStore(Store(self.root))
        self.assertEqual(reloaded.get(answer["id"])["question"], "Old client")
        self.assertNotIn("request_id", reloaded.get(answer["id"]))
        self.assertEqual(reloaded.startup_notice, "")

    def test_page_propagates_one_identifier_and_rejects_invalid_before_storage(self):
        script = r'''
import sys, tempfile, types
from pathlib import Path
from unittest import mock
from opos import ai_answers
from opos.store import Store
for name in ("ai_model_pool", "appdoc", "apps", "assist", "muse"):
    sys.modules["opos." + name] = types.ModuleType("opos." + name)
sys.modules["opos.apps"].App = lambda *args: args
sys.modules["opos.apps"].register = lambda app: app
sys.modules["opos.ai_model_pool"].PANES = ()
sys.modules["opos.ai_model_pool"].models = lambda: ()
from opos import ai_page
with tempfile.TemporaryDirectory() as directory:
    answers = ai_answers.AnswerStore(Store(Path(directory)))
    page = ai_page.PageState()
    with mock.patch.object(ai_page, "_service", return_value=None), \
         mock.patch.object(ai_answers, "shared", return_value=answers), \
         mock.patch.object(page, "_start_jobs"), \
         mock.patch.object(page, "snapshot", return_value={}), \
         mock.patch.object(ai_page, "_STATE", page):
        status, refusal = ai_page.post({"action": "ask", "question": "Both",
                                       "panes": ["phone", "gpu"], "request_id": "a3" * 16,
                                       "request_id_epoch": page.request_epoch})
        assert status == 400 and refusal["request_not_started"] is True
        assert refusal["error"] == "A selected answer source is unavailable."
        assert refusal["request_id_epoch"] == page.request_epoch
        assert not answers.snapshot()["answers"]
        status, _ = ai_page.post({"action": "ask", "question": "Both",
                                  "panes": ["phone", "gpu"], "request_id": "a3" * 16,
                                  "request_id_epoch": page.request_epoch})
        assert status == 409
        status, _ = ai_page.post({"action": "ask", "question": "Legacy",
                                  "panes": ["phone", "gpu"]})
        assert status == 200 and answers.latest("phone")["question"] == "Legacy"
        answers.fail(answers.latest("phone")["id"], "test")
        status, _ = ai_page.post({"action": "ask", "question": "Fresh",
                                  "panes": ["phone"], "request_id": "a4" * 16,
                                  "request_id_epoch": page.request_epoch})
        assert status == 200 and answers.latest("phone")["question"] == "Fresh"
        answers.fail(answers.latest("phone")["id"], "test")
        for request_id, context, error in (
            (None, "context", "valid request identifier"),
            ("c1" * 16, None, "must be text"),
            ("c2" * 16, "é" * 3000 + "a", "6,000 bytes"),
        ):
            payload = {"action": "ask", "question": "Typed?", "panes": ["phone"],
                       "notebook_context": context}
            if request_id is not None:
                payload["request_id"] = request_id
            status, refusal = ai_page.post(payload)
            assert status == 400 and error in refusal["error"], refusal
        context = "Notebook context for the full host."
        status, _ = ai_page.post({"action": "ask", "question": "Typed?", "panes": ["phone"],
                                  "request_id": "c3" * 16, "notebook_context": context})
        assert status == 200
        answer = answers.latest("phone")
        assert answer["question"] == "Typed?" and "notebook_context" not in answer
        worker = ai_page.PhoneWorker(answers, answer["id"])
        route = object()
        with mock.patch.object(ai_page, "_route", return_value=route), \
             mock.patch.object(ai_page._DECODE_GATE, "phone_turn", return_value=True), \
             mock.patch.object(worker, "_read") as read:
            assert worker._work() is None
            read.assert_called_once_with(route, context)
for disappearing in ("g1", "m1"):
    with tempfile.TemporaryDirectory() as directory:
        answers = ai_answers.AnswerStore(Store(Path(directory)))
        page = ai_page.PageState()
        advertised = [{"pane": "g1", "id": "pc-model"}]
        configured = [types.SimpleNamespace(pane="m1")]
        link = types.SimpleNamespace(snapshot=lambda: {"pc": {"models": list(advertised)}})
        with mock.patch.object(ai_page, "_service", return_value=link), \
             mock.patch.object(ai_page.ai_model_pool, "PANES", ("m1",)), \
             mock.patch.object(ai_page.ai_model_pool, "models", side_effect=lambda: tuple(configured)), \
             mock.patch.object(ai_answers, "shared", return_value=answers), \
             mock.patch.object(page, "_start_jobs"), \
             mock.patch.object(page, "snapshot", return_value={}), \
             mock.patch.object(ai_page, "_STATE", page):
            requested = ["phone", disappearing]
            assert ai_page._chosen_panes(requested)[0] == requested
            if disappearing == "g1":
                advertised.clear()
            else:
                configured.clear()
            status, refusal = ai_page.post({"action": "ask", "question": "Both",
                                            "panes": requested, "request_id": "a5" * 16,
                                            "request_id_epoch": page.request_epoch})
            assert status == 400 and refusal["request_not_started"] is True
            assert refusal["request_id_epoch"] == page.request_epoch
            assert not answers.snapshot()["answers"]
            if disappearing == "g1":
                advertised.append({"pane": "g1", "id": "pc-model"})
            else:
                configured.append(types.SimpleNamespace(pane="m1"))
            status, _ = ai_page.post({"action": "ask", "question": "Both",
                                      "panes": requested, "request_id": "a6" * 16,
                                      "request_id_epoch": page.request_epoch})
            assert status == 200
            assert {row["pane"] for row in answers.snapshot()["answers"]} == set(requested)
with tempfile.TemporaryDirectory() as directory:
    answers = ai_answers.AnswerStore(Store(Path(directory)))
    page = ai_page.PageState()
    token = "b2" * 16
    with mock.patch.object(ai_page, "_chosen_panes", return_value=(["phone", "gpu"], {})), \
         mock.patch.object(ai_answers, "shared", return_value=answers), \
         mock.patch.object(page, "_start_jobs"), \
         mock.patch.object(ai_page, "_STATE", page), \
         mock.patch.object(ai_page, "_route", return_value=None), \
         mock.patch.object(ai_page, "_service", return_value=None):
        status, snapshot = ai_page.post({"action": "ask", "question": "Same\u0001 question",
                                        "panes": ["phone", "gpu"], "request_id": token,
                                        "request_id_epoch": page.request_epoch})
        assert status == 200
        assert answers.latest("phone")["request_id"] == token
        assert answers.latest("gpu")["request_id"] == token
        assert snapshot["request_id_version"] == 2
        assert snapshot["request_id_epoch"] == page.request_epoch
        assert snapshot["phone"]["answer"]["question"] == "Same question"
        assert snapshot["phone"]["answer"]["request_id"] == token
        assert snapshot["gpu"]["answer"]["request_id"] == token
        reloaded = ai_answers.AnswerStore(Store(Path(directory)))
        with mock.patch.object(ai_answers, "shared", return_value=reloaded):
            after_restart = ai_page.PageState().snapshot()
        assert after_restart["phone"]["answer"]["request_id"] == token
        assert after_restart["gpu"]["answer"]["request_id"] == token
        restarted_page = ai_page.PageState()
        with mock.patch.object(ai_answers, "shared", return_value=reloaded), \
             mock.patch.object(ai_page, "_STATE", restarted_page):
            status, replay = ai_page.post({"action": "ask", "question": "Same question",
                                           "panes": ["phone", "gpu"], "request_id": token,
                                           "request_id_epoch": restarted_page.request_epoch})
        assert status == 409 and "request_not_started" not in replay
        assert len(reloaded.snapshot()["answers"]) == 2
        for invalid in (None, "bad", 12):
            status, invalid_refusal = ai_page.post({"action": "ask", "question": "Other",
                                                    "panes": ["phone"], "request_id": invalid,
                                                    "request_id_epoch": page.request_epoch})
            assert status == 400 and "request_not_started" not in invalid_refusal
        status, refusal = ai_page.post({"action": "ask", "question": "",
                                        "panes": ["phone"], "request_id": token,
                                        "request_id_epoch": page.request_epoch})
        assert status == 409 and "request_not_started" not in refusal
        fresh = "d4" * 16
        status, refusal = ai_page.post({"action": "ask", "question": "",
                                        "panes": ["phone"], "request_id": fresh,
                                        "request_id_epoch": page.request_epoch})
        assert status == 400 and refusal["request_not_started"] is True
        assert refusal["request_id_version"] == 2 and refusal["request_id"] == fresh
        assert refusal["request_id_epoch"] == page.request_epoch
        status, replay = ai_page.post({"action": "ask", "question": "Valid later",
                                      "panes": ["phone"], "request_id": fresh,
                                      "request_id_epoch": page.request_epoch})
        assert status == 409 and replay["error"] == "This request cannot be sent again."
        assert "request_not_started" not in replay
        with mock.patch.object(answers, "has_request_id", side_effect=[False, OSError("unreadable")]):
            status, refusal = ai_page.post({"action": "ask", "question": "",
                                            "panes": ["phone"], "request_id": "e5" * 16,
                                            "request_id_epoch": page.request_epoch})
        assert status == 400 and "request_not_started" not in refusal
        with mock.patch.object(answers, "has_request_id", side_effect=OSError("unreadable")):
            status, refusal = ai_page.post({"action": "ask", "question": "Other",
                                            "panes": ["phone"], "request_id": "e6" * 16,
                                            "request_id_epoch": page.request_epoch})
        assert status == 500 and "request_not_started" not in refusal
        status, refusal = ai_page.post({"action": "ask", "question": "",
                                        "panes": ["phone"], "request_id": "f6" * 16,
                                        "request_id_epoch": "0" * 32})
        assert status == 409 and "request_not_started" not in refusal
        with mock.patch.object(ai_page, "_chosen_panes", return_value=(["m1"], {})), \
             mock.patch.object(page, "_start_jobs"):
            status, refusal = ai_page.post({"action": "ask", "question": "After restart",
                                            "panes": ["m1"], "request_id": "f8" * 16,
                                            "request_id_epoch": "0" * 32})
        assert status == 409 and "request_not_started" not in refusal
        assert len(answers.snapshot()["answers"]) == 2
        page.seen_request_ids.update(f"{i:032x}" for i in range(ai_page.MAX_REQUEST_PROOFS))
        status, refusal = ai_page.post({"action": "ask", "question": "",
                                        "panes": ["phone"], "request_id": "f7" * 16,
                                        "request_id_epoch": page.request_epoch})
        assert status == 400 and "request_not_started" not in refusal
        assert len(answers.snapshot()["answers"]) == 2
with tempfile.TemporaryDirectory() as directory:
    answers = ai_answers.AnswerStore(Store(Path(directory)))
    page = ai_page.PageState()
    original = answers.ask
    def fail_second(pane, question, **kwargs):
        if pane == "gpu":
            raise ValueError("simulated failure")
        return original(pane, question, **kwargs)
    with mock.patch.object(ai_page, "_chosen_panes", return_value=(["phone", "gpu"], {})), \
         mock.patch.object(ai_answers, "shared", return_value=answers), \
         mock.patch.object(answers, "ask", side_effect=fail_second), \
         mock.patch.object(answers, "fail", side_effect=ValueError("rollback failure")), \
         mock.patch.object(ai_page, "_STATE", page):
        status, refusal = ai_page.post({"action": "ask", "question": "Partial",
                                       "panes": ["phone", "gpu"], "request_id": "b2" * 16,
                                       "request_id_epoch": page.request_epoch})
        assert status == 500 and "request_not_started" not in refusal
        assert answers.latest("phone")["request_id"] == "b2" * 16
with tempfile.TemporaryDirectory() as directory:
    answers = ai_answers.AnswerStore(Store(Path(directory)))
    page = ai_page.PageState()
    with mock.patch.object(ai_page, "_chosen_panes", return_value=(["phone"], {})), \
         mock.patch.object(ai_answers, "shared", return_value=answers), \
         mock.patch.object(page, "_start_jobs"), \
         mock.patch.object(page, "snapshot", side_effect=ValueError("snapshot failure")), \
         mock.patch.object(ai_page, "_STATE", page):
        status, refusal = ai_page.post({"action": "ask", "question": "Accepted",
                                       "panes": ["phone"], "request_id": "c3" * 16,
                                       "request_id_epoch": page.request_epoch})
        assert status == 500 and "request_not_started" not in refusal
        assert answers.latest("phone")["request_id"] == "c3" * 16
'''
        result = subprocess.run([sys.executable, "-c", script], text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_retry_leaves_a_paused_pc_answer_when_startup_notice_is_set(self):
        script = r'''
import sys, tempfile, types
from pathlib import Path
from unittest import mock
from opos import ai_answers
from opos.store import Store
for name in ("ai_model_pool", "appdoc", "apps", "assist", "muse"):
    sys.modules["opos." + name] = types.ModuleType("opos." + name)
sys.modules["opos.apps"].App = lambda *args: args
sys.modules["opos.apps"].register = lambda app: app
sys.modules["opos.ai_model_pool"].PANES = ()
sys.modules["opos.ai_model_pool"].models = lambda: ()
from opos import ai_page
NOTICE = "A saved answer was damaged and moved aside. Restart AI mode to continue."
with tempfile.TemporaryDirectory() as directory:
    answers = ai_answers.AnswerStore(Store(Path(directory)))
    row = answers.ask("gpu", "How does a GPU render a frame?")
    answers.begin(row["id"])
    answers.append(row["id"], 0, b"partial text", done=False)
    answers.pause(row["id"])
    answers._startup_notice = NOTICE
    cancelled = []
    def cancel(ident):
        cancelled.append(ident)
        answers.cancel(ident)
    link = types.SimpleNamespace(snapshot=lambda: {"pc": {"models": []}}, cancel=cancel)
    page = ai_page.PageState()
    with mock.patch.object(ai_page, "_service", return_value=link), \
         mock.patch.object(ai_answers, "shared", return_value=answers), \
         mock.patch.object(ai_page, "_STATE", page):
        status, body = ai_page.post({"action": "retry", "pane": "gpu", "id": row["id"]})
    assert status == 400, (status, body)
    assert body["error"] == NOTICE, body
    kept = answers.get(row["id"])
    assert kept["state"] == "paused", kept
    assert kept["text"] == "partial text", kept
    assert cancelled == [], cancelled
'''
        env = os.environ.copy()
        env["PYTHONDONTWRITEBYTECODE"] = "1"
        result = subprocess.run(
            [sys.executable, "-B", "-c", script], text=True, capture_output=True,
            env=env, stdin=subprocess.DEVNULL,
        )
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
