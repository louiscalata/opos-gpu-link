# SPDX-License-Identifier: Apache-2.0
"""The standalone app API: the token page, the snapshot, actions, HTTP checks and the phone lane."""

from __future__ import annotations

import contextlib
import hashlib
import http.client
import io
import importlib.util
import json
import os
import re
import socket
import sys
import tempfile
import threading
import time
from types import ModuleType
import unittest
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import run_link
import opos
from opos import ai_answers, app_control, gpu_link_proto, gpu_link_server, link_api, secure
from opos.ai_answers import AnswerStore
from opos.gpu_link import LinkService
from opos.store import Store
from tests.gpu_link_fake_pc import REOPEN_NO_CHANGE, Clock, FakePC, RandomBytes

TOKEN_RE = re.compile(r'<meta\s+name="opos-token"\s+content="([A-Za-z0-9_-]+)"')  # as AiClient.java


def wait_for(check, seconds=5.0):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        value = check()
        if value:
            return value
        time.sleep(0.01)
    raise AssertionError("condition never became true")


class FakeLlama:
    """A loopback OpenAI-compatible server that streams fixed pieces."""

    def __init__(self, pieces=("Blue ", "light ", "scatters."), hold=None, finish="stop", done=True,
                 status=200, content_type="text/event-stream", chunked=False, stream_error=False):
        outer = self
        self.pieces, self.hold, self.requests = pieces, hold, []
        self.finish, self.done, self.status, self.content_type = finish, done, status, content_type

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                try:
                    self.answer()
                except (BrokenPipeError, ConnectionResetError):
                    pass  # the phone cancelled and closed the stream

            def answer(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                outer.requests.append((self.path, body))
                self.send_response(outer.status)
                self.send_header("Content-Type", outer.content_type)
                if chunked:
                    self.send_header("Transfer-Encoding", "chunked")
                self.end_headers()
                for piece in outer.pieces:
                    event = {"choices": [{"delta": {"content": piece}, "finish_reason": None}]}
                    self.write_event(f"data: {json.dumps(event)}\n\n".encode())
                    self.wfile.flush()
                    if outer.hold is not None:
                        outer.hold.wait(5)
                if outer.finish is not None:
                    done = {"choices": [{"delta": {}, "finish_reason": outer.finish}]}
                    self.write_event(f"data: {json.dumps(done)}\n\n".encode())
                if stream_error:
                    self.write_event(b'data: {"error":{"message":"backend failed"}}\n\n')
                if outer.done:
                    self.write_event(b"data: [DONE]\n\n")
                if chunked:
                    self.wfile.write(b"0\r\n\r\n")

            def write_event(self, event):
                if not chunked:
                    self.wfile.write(event)
                    return
                for fragment in (event[:8], event[8:]):
                    self.wfile.write(f"{len(fragment):x}\r\n".encode() + fragment + b"\r\n")

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.server.daemon_threads = True
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.url = f"http://127.0.0.1:{self.server.server_address[1]}/v1"

    def close(self):
        if self.hold is not None:
            self.hold.set()
        self.server.shutdown()
        self.server.server_close()


class Base(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(dir=Path(__file__).parent)
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        self.store = Store(root / "state")
        self.answers = AnswerStore(self.store)
        self.model = root / "test-model.gguf"
        self.model.write_bytes(b"model bytes\x00\xff" * 16)
        self.sha = hashlib.sha256(self.model.read_bytes()).hexdigest()
        self.clock = Clock()
        self.link = LinkService(self.answers, self.store, self.model, clock=self.clock, rand=RandomBytes())
        self.addCleanup(self.link.close)
        if self.link._hasher:
            self.link._hasher.join(2)
        self.pc = FakePC(self.link)
        self.assertEqual(self.pc.hello().status, 200)
        self.use_link = True

    def api(self, phone=None):
        api = link_api.LinkApi(phone, answers=lambda: self.answers,
                               link=lambda: self.link if self.use_link else None)
        self.addCleanup(api.close)
        return api

    def proof(self, action, arg=""):
        """What the launcher sends: an HMAC with the installed control key over the latest challenge."""
        key = bytes.fromhex(json.loads((Path(self.store.root) / "app-control.json").read_text())["key"])
        return app_control.proof(key, action, arg, self.link.snapshot()["control"]["challenge"])

    def enrolled(self, ready=True):
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertTrue(self.link.allow(self.pc.code))
        self.assertEqual(self.pc.hello().status, 200)
        if ready:
            self.assertEqual(self.pc.status("ready").status, 200)


class SnapshotTests(Base):
    def test_shape_matches_what_the_app_reads(self):
        data = self.api().snapshot()
        self.assertEqual(set(data), {"boot", "rev", "phone", "gpu", "models", "presets",
                                     "request_id_version", "request_id_epoch"})
        self.assertEqual(data["request_id_version"], 2)
        self.assertRegex(data["request_id_epoch"], r"\A[0-9a-f]{32}\Z")
        self.assertEqual(set(data["phone"]), {"model", "where", "ready", "answer", "live_speed"})
        self.assertFalse(data["phone"]["ready"])
        self.assertEqual(data["phone"]["where"], "on this phone")
        self.assertEqual(data["gpu"]["where"], "on the PC's GPU")
        self.assertIsNone(data["gpu"]["link"]["pc"])
        self.assertEqual(data["gpu"]["link"]["enrol"], "open")
        self.assertEqual([item["label"] for item in data["presets"]],
                         ["Why the sky is blue", "A welcoming garden", "A long guide (20 sections)"])
        self.assertEqual(data["models"], [])

    def test_rev_moves_only_on_change(self):
        api = self.api()
        first = api.snapshot()["rev"]
        self.assertEqual(api.snapshot()["rev"], first)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.snapshot()["rev"], first + 1)
        self.assertEqual(api.snapshot()["gpu"]["link"]["pending"]["code"], self.pc.code)

    def test_gpu_ready_needs_a_live_ready_pc(self):
        api = self.api()
        self.enrolled(ready=False)
        self.assertFalse(api.snapshot()["gpu"]["ready"])
        self.assertEqual(self.pc.status("ready").status, 200)
        data = api.snapshot()
        self.assertTrue(data["gpu"]["ready"])
        self.assertEqual(data["gpu"]["link"]["pc"]["label"], "Test PC")

    def test_api_keeps_known_replacement_fallback_label(self):
        api = self.api()
        self.enrolled(ready=False)
        label = "LFM2 2.6B (baseline) (fallback for Original)"
        body = gpu_link_proto.dumps(dict(state="ready", lease=None, copied=None, total=None,
                                         gpu=None, tokens=None, tps=None, error=None, lead_label=label))
        request = self.pc.prepare("POST", "/v1/status", body)
        request[2]["X-Link-Proto"] = "2"
        self.assertEqual(self.pc.send(*request).status, 200)
        gpu = api.snapshot()["gpu"]
        self.assertEqual(gpu["model"], label)
        self.assertEqual(gpu["link"]["pc"]["lead_label"], label)

    def test_advertised_pc_models_become_pc_lanes(self):
        api = self.api()
        self.enrolled()
        model = {"id": "big-model", "label": "Big model", "maker": "Lab", "gpu": None}
        self.assertEqual(self.pc.advertise([model]).status, 200)
        self.assertEqual(self.pc.lane_status("g1", "ready").status, 200)
        lanes = api.snapshot()["models"]
        self.assertEqual([(item["pane"], item["kind"], item["label"], item["ready"]) for item in lanes],
                         [("g1", "pc", "Big model", True)])

    def test_lfm2_is_a_visible_baseline_without_changing_advertisement(self):
        api = self.api()
        self.enrolled()
        source = {"id": "lfm2-1.2b", "label": "LFM2 1.2B", "maker": "Liquid AI", "gpu": None}
        self.assertEqual(self.pc.advertise([source]).status, 200)
        lane = api.snapshot()["models"][0]
        self.assertEqual((lane["label"], lane["maker"], lane["model"]),
                         ("LFM2 1.2B (baseline)", "Liquid AI", "LFM2 1.2B (baseline)"))
        self.assertEqual(self.link._advertised["g1"]["label"], "LFM2 1.2B")
        self.assertEqual(source["label"], "LFM2 1.2B")

    def test_saved_mac_answer_uses_display_label_in_every_view(self):
        api = self.api()
        answer = self.answers.ask("gpu", "Question", model="Nemotron-3.5-Bolt-E4B")
        self.answers.note(answer["id"], where="M5 Pro PC")
        with mock.patch.dict(os.environ, {"OPOS_GPU_LINK_PC_DISPLAY": "M5 Pro PC=M5 Pro MacBook Pro"}):
            gpu = api.snapshot()["gpu"]
        self.assertEqual(gpu["where"], "M5 Pro MacBook Pro")
        self.assertEqual(gpu["answer"]["where"], "M5 Pro MacBook Pro")
        self.assertEqual(gpu["answer"]["model"], "Nemotron 3.5 Bolt")
        self.assertEqual(self.answers.get(answer["id"])["where"], "M5 Pro PC")

    def test_saved_extra_answer_keeps_maker_and_mac_name(self):
        api = self.api()
        answer = self.answers.ask("g1", "Question", model="LFM2-1.2B")
        self.answers.note(answer["id"], where="M5 Pro PC")
        with mock.patch.dict(os.environ, {"OPOS_GPU_LINK_PC_DISPLAY": "M5 Pro PC=M5 Pro MacBook Pro"}):
            lane = api.snapshot()["models"][0]
        self.assertEqual((lane["label"], lane["maker"], lane["answer"]["where"]),
                         ("LFM2 1.2B (baseline)", "Liquid AI", "M5 Pro MacBook Pro"))
        self.assertEqual(self.answers.get(answer["id"])["model"], "LFM2-1.2B")


class ActionTests(Base):
    def test_advertisement_waits_for_ask_on_the_old_pane(self):
        self.enrolled()
        model = {"id": "vendor/original", "label": "Model", "maker": "Maker", "gpu": None}
        self.assertEqual(self.pc.advertise([model]).status, 200)
        api = self.api()
        saving, release, replacing = threading.Event(), threading.Event(), threading.Event()
        store_ask = self.answers.ask

        def delayed_ask(*args, **kwargs):
            saving.set()
            self.assertTrue(release.wait(5))
            return store_ask(*args, **kwargs)

        def replace():
            replacing.set()
            return self.pc.advertise([dict(model, id="vendor/replacement")])

        with mock.patch.object(self.answers, "ask", side_effect=delayed_ask), ThreadPoolExecutor(2) as pool:
            ask = pool.submit(api.post, {"action": "ask", "panes": ["g1"], "question": "question"})
            try:
                self.assertTrue(saving.wait(5))
                change = pool.submit(replace)
                self.assertTrue(replacing.wait(5))
                with self.assertRaises(TimeoutError):
                    change.result(timeout=0.2)
            finally:
                release.set()
            self.assertEqual(ask.result(timeout=5)[0], 200)
            self.assertEqual(change.result(timeout=5).status, 200)
        self.assertEqual(self.answers.latest("g1")["error"], "model")
        self.assertEqual(self.pc.lane_work("g1").status, 204)

    def test_identified_ask_refuses_partial_selection_but_legacy_still_uses_available_pane(self):
        api = self.api()
        self.enrolled()
        epoch = api.snapshot()["request_id_epoch"]
        request_id = "1" * 32
        payload = {"action": "ask", "question": "Hello", "panes": ["phone", "gpu"]}
        identified = dict(payload, request_id=request_id, request_id_epoch=epoch)
        self.assertEqual(api.post(identified), (400, {
            "error": "A selected answer source is unavailable.", "request_id_version": 2,
            "request_id": request_id, "request_id_epoch": epoch, "request_not_started": True,
        }))
        self.assertEqual(self.answers.snapshot()["answers"], [])
        self.assertEqual(api.post(identified), (409, {"error": "This request cannot be sent again."}))
        self.assertEqual(api.post(payload)[0], 200)
        self.assertIsNone(self.answers.current("phone"))
        self.assertNotIn("request_id", self.answers.current("gpu"))

    def test_identified_ask_refuses_invalid_and_duplicate_panes(self):
        api = self.api()
        self.enrolled()
        epoch = api.snapshot()["request_id_epoch"]
        cases = (
            ({}, "Choose an available phone, GPU, or model pane."),
            ({"panes": 5}, "Choose an available phone, GPU, or model pane."),
            ({"panes": ["gpu", "gpu"]}, "Choose each pane once."),
        )
        for index, (fields, message) in enumerate(cases):
            with self.subTest(fields=fields):
                request_id = f"{index:032x}"
                payload = dict(fields, action="ask", question="Hello", request_id=request_id, request_id_epoch=epoch)
                self.assertEqual(api.post(payload), (400, {
                    "error": message, "request_id_version": 2, "request_id": request_id,
                    "request_id_epoch": epoch, "request_not_started": True,
                }))
        self.assertEqual(self.answers.snapshot()["answers"], [])

    def test_proof_limit_withholds_new_proofs_without_forgetting_tracked_ids(self):
        api = self.api()
        self.enrolled()
        epoch = api.snapshot()["request_id_epoch"]
        first = {"action": "ask", "question": "", "panes": ["gpu"], "request_id": "8" * 32,
                 "request_id_epoch": epoch}
        second = dict(first, request_id="9" * 32)
        with mock.patch.object(link_api, "MAX_REQUEST_PROOFS", 1):
            self.assertTrue(api.post(first)[1]["request_not_started"])
            self.assertEqual(api.post(second), (400, {"error": "Enter a question."}))
            self.assertEqual(api.post(first), (409, {"error": "This request cannot be sent again."}))

    def test_legacy_ask_keeps_its_store_refusal_and_accepts_a_null_request_id(self):
        api = self.api()
        self.enrolled()
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"], "request_id": None}
        with mock.patch.object(self.answers, "ask", side_effect=ai_answers.FullError("full")):
            self.assertEqual(api.post(payload), (400, {"error": "Stop an unfinished answer before asking again."}))
        self.assertEqual(api.post(payload)[0], 200)
        self.assertNotIn("request_id", self.answers.current("gpu"))

    def test_retained_id_refuses_replay_after_store_and_api_restart(self):
        api = self.api()
        self.enrolled()
        epoch = api.snapshot()["request_id_epoch"]
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"],
                   "request_id": "2" * 32, "request_id_epoch": epoch}
        status, snapshot = api.post(payload)
        self.assertEqual(status, 200, snapshot)
        answer_id = snapshot["gpu"]["answer"]["id"]
        reloaded = AnswerStore(self.store)
        restarted = link_api.LinkApi(answers=lambda: reloaded, link=lambda: self.link)
        self.addCleanup(restarted.close)
        self.assertNotEqual(restarted.snapshot()["request_id_epoch"], epoch)
        self.assertEqual(restarted.post(payload), (409, {"error": "This request cannot be sent again."}))
        self.assertEqual(reloaded.get(answer_id)["request_id"], payload["request_id"])
        self.assertEqual(len(reloaded.snapshot()["answers"]), 1)

    def test_previous_epoch_cannot_replay_a_pruned_answer_after_restart(self):
        api = self.api()
        self.enrolled()
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"],
                   "request_id": "a" * 32, "request_id_epoch": api.snapshot()["request_id_epoch"]}
        with mock.patch.object(ai_answers, "MAX_ANSWERS", 1):
            status, snapshot = api.post(payload)
            self.assertEqual(status, 200, snapshot)
            self.answers.cancel(snapshot["gpu"]["answer"]["id"])
            newer = dict(payload, question="Goodbye", request_id="b" * 32)
            status, snapshot = api.post(newer)
            self.assertEqual(status, 200, snapshot)
            self.answers.cancel(snapshot["gpu"]["answer"]["id"])
            reloaded = AnswerStore(self.store)
            self.assertFalse(reloaded.has_request_id(payload["request_id"]))
            restarted = link_api.LinkApi(answers=lambda: reloaded, link=lambda: self.link)
            self.addCleanup(restarted.close)
            self.assertEqual(restarted.post(payload), (409, {"error": "The phone service restarted. Refresh before sending."}))
            self.assertFalse(reloaded.has_request_id(payload["request_id"]))
            self.assertEqual(restarted.post(dict(newer, request_id="c" * 32,
                                                 request_id_epoch=restarted.request_epoch))[0], 200)

    def test_stale_epoch_and_unreadable_store_cannot_prove_refusal(self):
        api = self.api()
        self.enrolled()
        payload = {"action": "ask", "question": "", "panes": ["gpu"], "request_id": "3" * 32}
        self.assertEqual(api.post(dict(payload, request_id_epoch="0" * 32)),
                         (409, {"error": "The phone service restarted. Refresh before sending."}))
        payload.update(request_id="4" * 32, request_id_epoch=api.snapshot()["request_id_epoch"])
        with mock.patch.object(self.answers, "has_request_id", side_effect=OSError("read failed")):
            self.assertEqual(api.post(payload), (500, {"error": "The phone could not check the request."}))

    def test_ask_with_request_id_and_no_epoch_still_runs(self):
        api = self.api()
        self.enrolled()
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"], "request_id": "d" * 32}
        status, snapshot = api.post(payload)
        self.assertEqual(status, 200, snapshot)
        self.assertEqual(snapshot["gpu"]["answer"]["request_id"], payload["request_id"])

    def test_error_after_ask_writes_is_uncertain_and_replay_refused(self):
        api = self.api()
        self.enrolled()
        request_id = "5" * 32
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"], "request_id": request_id,
                   "request_id_epoch": api.snapshot()["request_id_epoch"]}
        with mock.patch.object(api, "snapshot", side_effect=ValueError("late failure")):
            self.assertEqual(api.post(payload), (500, {"error": "The phone could not read the answer."}))
        self.assertEqual(self.answers.current("gpu")["request_id"], request_id)
        self.assertEqual(api.post(payload), (409, {"error": "This request cannot be sent again."}))

    def test_store_error_after_write_is_uncertain(self):
        api = self.api()
        self.enrolled()
        request_id = "6" * 32
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"], "request_id": request_id,
                   "request_id_epoch": api.snapshot()["request_id_epoch"]}
        save = self.answers.ask

        def write_then_error(*args, **kwargs):
            save(*args, **kwargs)
            raise ValueError("late failure")

        with mock.patch.object(self.answers, "ask", side_effect=write_then_error):
            self.assertEqual(api.post(payload), (500, {"error": "The phone could not save the answer."}))
        self.assertEqual(self.answers.current("gpu")["request_id"], request_id)
        self.assertEqual(api.post(payload), (409, {"error": "This request cannot be sent again."}))

    def test_replayed_request_does_not_enqueue_a_second_answer(self):
        api = self.api()
        self.enrolled()
        payload = {"action": "ask", "question": "Same question", "panes": ["gpu"],
                   "request_id": "1a" * 16, "request_id_epoch": api.request_epoch}
        status, first = api.post(payload)
        self.assertEqual(status, 200)
        ident = first["gpu"]["answer"]["id"]
        self.assertEqual(first["gpu"]["answer"]["state"], "waiting")

        with mock.patch.object(self.answers, "ask", wraps=self.answers.ask) as enqueue:
            self.assertEqual(api.post(payload)[0], 409)
            busy_status, busy = api.post(dict(payload, request_id="1b" * 16))
            self.assertEqual(busy_status, 400)
            self.assertTrue(busy["request_not_started"])
            work = self.pc.data(self.pc.work())
            self.assertEqual(self.pc.text(work["lease"], 0, "Partial ").status, 200)
            self.assertEqual(self.answers.get(ident)["state"], "answering")
            self.assertEqual(api.post(payload)[0], 409)
            enqueue.assert_not_called()

        self.assertEqual(api.snapshot()["gpu"]["answer"]["id"], ident)
        self.assertEqual(self.pc.text(work["lease"], len(b"Partial "), "answer.", done=True, finish="stop").status, 200)
        self.assertEqual(self.answers.get(ident)["state"], "done")
        status, second = api.post(dict(payload, request_id="1c" * 16))
        self.assertEqual(status, 200)
        self.assertNotEqual(second["gpu"]["answer"]["id"], ident)
        self.assertEqual(second["gpu"]["answer"]["question"], payload["question"])

    def test_same_question_on_different_panes_creates_two_answers(self):
        api = self.api()
        self.enrolled()
        model = {"id": "vendor/extra", "label": "Extra", "maker": "Maker", "gpu": None}
        self.assertEqual(self.pc.advertise([model]).status, 200)
        payload = {"action": "ask", "question": "Same question", "panes": ["gpu"],
                   "request_id": "2a" * 16, "request_id_epoch": api.request_epoch}
        self.assertEqual(api.post(payload)[0], 200)
        self.assertEqual(api.post(dict(payload, panes=["g1"], request_id="2b" * 16))[0], 200)
        main = self.answers.current("gpu")
        extra = self.answers.current("g1")
        self.assertEqual(main["question"], extra["question"])
        self.assertNotEqual(main["id"], extra["id"])

    def test_ask_gpu_runs_through_the_pc_and_finishes(self):
        api = self.api()
        self.enrolled()
        status, data = api.post({"action": "ask", "question": "Why is the sky blue?", "panes": ["phone", "gpu"]})
        self.assertEqual(status, 200, data)
        self.assertIsNone(data["phone"]["answer"])  # no phone model: the phone pane is skipped
        self.assertEqual(data["gpu"]["answer"]["state"], "waiting")
        work = self.pc.data(self.pc.work())
        self.assertEqual(self.pc.text(work["lease"], 0, "Rayleigh scattering.", done=True, finish="stop").status, 200)
        answer = api.snapshot()["gpu"]["answer"]
        self.assertEqual((answer["state"], answer["text"]), ("done", "Rayleigh scattering."))

    def test_refusals_use_the_app_sentences(self):
        api = self.api()
        cases = [
            ({"action": "nope"}, "Choose an AI mode action."),
            ({"action": "ask", "question": "  ", "panes": ["gpu"]}, "Enter a question."),
            ({"action": "ask", "question": "x" * 4097, "panes": ["gpu"]}, "Keep the question to 4,096 bytes or fewer."),
            ({"action": "ask", "question": "Hi", "panes": ["gpu", "gpu"]}, "Choose each pane once."),
            ({"action": "ask", "question": "Hi", "panes": ["zz"]}, "Choose an available phone, GPU, or model pane."),
            ({"action": "ask", "question": "Hi", "panes": ["m1"]}, "No selected model is available."),
            ({"action": "ask", "question": "Hi", "panes": ["g1"]}, "No selected model is available."),
            ({"action": "cancel", "id": "missing"}, "That answer was not found."),
            ({"action": "retry", "pane": "gpu"}, "There is no answer to retry."),
        ]
        for body, error in cases:
            with self.subTest(body=body):
                self.assertEqual(api.post(body), (400, {"error": error}))
        proven = [
            ("allow", {"code": "000000"}, "000000", "That request is no longer waiting."),
            ("deny", {"code": "000000"}, "000000", "That request is no longer waiting."),
            ("forget", {"expect": "0123456789abcdef"}, "0123456789abcdef", "There is no computer request to change."),
        ]
        for action, body, arg, error in proven:
            with self.subTest(action=action):
                self.assertEqual(api.post({"action": action, **body, "proof": self.proof(action, arg)}),
                                 (400, {"error": error}))
        self.assertEqual(api.post([]), (400, {"error": "Choose an AI mode action."}))
        self.use_link = False
        self.assertEqual(api.post({"action": "ask", "question": "Hi", "panes": ["gpu"]}),
                         (400, {"error": "GPU Link is off."}))
        self.assertEqual(api.post({"action": "reopen"}), (400, {"error": "GPU Link is off."}))

    def test_second_ask_waits_and_cancel_ends_it(self):
        api = self.api()
        self.enrolled()
        _, data = api.post({"action": "ask", "question": "One", "panes": ["gpu"]})
        ident = data["gpu"]["answer"]["id"]
        self.assertEqual(api.post({"action": "ask", "question": "Two", "panes": ["gpu"]}),
                         (400, {"error": "Wait for this answer, or stop it."}))
        status, data = api.post({"action": "cancel", "id": ident})
        self.assertEqual((status, data["gpu"]["answer"]["state"]), (200, "cancelled"))
        self.assertEqual(api.post({"action": "cancel", "id": ident}), (400, {"error": "That answer has already ended."}))

    def test_retry_needs_the_seen_id_and_asks_again(self):
        api = self.api()
        self.enrolled()
        _, data = api.post({"action": "ask", "question": "Again?", "panes": ["gpu"]})
        ident = data["gpu"]["answer"]["id"]
        self.assertEqual(api.post({"action": "retry", "pane": "gpu"}), (400, {"error": "Name the answer to retry."}))
        self.assertEqual(api.post({"action": "retry", "pane": "gpu", "id": "other"}),
                         (400, {"error": "That answer has already been replaced."}))
        status, data = api.post({"action": "retry", "pane": "gpu", "id": ident})
        self.assertEqual(status, 200)
        self.assertNotEqual(data["gpu"]["answer"]["id"], ident)
        self.assertEqual(data["gpu"]["answer"]["question"], "Again?")
        self.assertEqual(self.answers.get(ident)["state"], "cancelled")

    def test_safe_retry_on_gpu_still_replaces_the_answer(self):
        api = self.api()
        self.enrolled()
        _, data = api.post({"action": "ask", "question": "Again?", "panes": ["gpu"]})
        ident = data["gpu"]["answer"]["id"]

        status, data = api.post({"action": "retry", "pane": "gpu", "id": ident, "safe": 1})

        self.assertEqual(status, 200)
        self.assertNotEqual(data["gpu"]["answer"]["id"], ident)
        self.assertEqual(data["gpu"]["answer"]["question"], "Again?")
        self.assertEqual(self.answers.get(ident)["state"], "cancelled")

    def test_allow_deny_forget_and_reopen(self):
        api = self.api()
        self.assertEqual(self.pc.enrol().status, 202)
        status, data = api.post({"action": "allow", "code": self.pc.code, "proof": self.proof("allow", self.pc.code)})
        self.assertEqual((status, data["gpu"]["link"]["pc"]["label"]), (200, "Test PC"))
        other = "0" * 16
        self.assertEqual(api.post({"action": "forget", "expect": other, "proof": self.proof("forget", other)}),
                         (400, {"error": "That is a different computer now."}))
        ident = data["gpu"]["link"]["pc"]["id"]
        status, data = api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})
        self.assertEqual((status, data["gpu"]["link"]["pc"]), (200, None))
        for _ in range(3):
            self.clock.advance(120)
            self.assertEqual(self.pc.enrol().status, 202)
            self.assertEqual(api.post({"action": "deny", "code": self.pc.code,
                                       "proof": self.proof("deny", self.pc.code)})[0], 200)
        self.assertEqual(api.snapshot()["gpu"]["link"]["enrol"], "closed")
        status, data = api.post({"action": "reopen", "proof": self.proof("reopen")})
        self.assertEqual((status, data["gpu"]["link"]["enrol"]), (200, "open"))
        self.assertEqual(api.post({"action": "reopen", "proof": self.proof("reopen")}),
                         REOPEN_NO_CHANGE)

    def test_reopen_without_refusals_reports_none_to_clear(self):
        api = self.api()
        self.assertEqual(api.post({"action": "reopen", "proof": self.proof("reopen")}),
                         REOPEN_NO_CHANGE)
        state = api.snapshot()["gpu"]["link"]
        self.assertEqual((state["enrol"], state["pc"], state["pending"]), ("open", None, None))
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "reopen", "proof": self.proof("reopen")}),
                         REOPEN_NO_CHANGE)
        state = api.snapshot()["gpu"]["link"]
        self.assertEqual((state["enrol"], state["pending"]["code"]), ("open", self.pc.code))

    def test_reopen_clears_an_expired_pending_refusal(self):
        api = self.api()
        self.assertEqual(self.pc.enrol().status, 202)
        self.clock.advance(60)
        status, data = api.post({"action": "reopen", "proof": self.proof("reopen")})
        self.assertEqual((status, data["gpu"]["link"]["pending"], data["gpu"]["link"]["enrol"]),
                         (200, None, "open"))
        for _ in range(2):
            self.clock.advance(61)
            self.assertEqual(self.pc.enrol().status, 202)
            self.assertTrue(self.link.deny(self.pc.code))
        self.assertEqual(self.link.snapshot()["enrol"], "open")

    def test_pairing_save_failure_leaves_request_pending(self):
        api = self.api()
        self.assertEqual(self.pc.enrol().status, 202)
        write_json = self.store.write_json

        def fail_pairing_save(name, value, **kwargs):
            if name == "gpu-link-pc.json":
                raise OSError("disk")
            return write_json(name, value, **kwargs)

        def allow():
            code = self.pc.code
            return api.post({"action": "allow", "code": code, "proof": self.proof("allow", code)})

        with mock.patch.object(self.store, "write_json", side_effect=fail_pairing_save):
            self.assertEqual(allow(), (500, {"error": "The phone could not save the answer."}))
        link = api.snapshot()["gpu"]["link"]
        self.assertIsNone(link["pc"])
        self.assertIsNotNone(link["pending"])
        self.assertIsNone(link["storage"])
        status, data = allow()
        self.assertEqual(status, 200)
        self.assertIsNotNone(data["gpu"]["link"]["pc"])
        self.assertIsNone(data["gpu"]["link"]["pending"])

    def test_storage_failure_is_a_500(self):
        api = self.api()
        self.enrolled()
        with mock.patch.object(self.answers, "ask", side_effect=OSError("disk")):
            self.assertEqual(api.post({"action": "ask", "question": "Hi", "panes": ["gpu"]}),
                             (500, {"error": "The phone could not save the answer."}))


class AiPageReopenTests(Base):
    def host_page(self):
        names = ("ai_model_pool", "appdoc", "apps", "assist", "muse")
        stubs = {f"opos.{name}": ModuleType(f"opos.{name}") for name in names}
        stubs["opos.apps"].App = lambda *args: object()
        stubs["opos.apps"].register = lambda app: app
        spec = importlib.util.spec_from_file_location(
            "opos._ai_page_reopen_test", Path(__file__).resolve().parents[1] / "src" / "opos" / "ai_page.py")
        page = importlib.util.module_from_spec(spec)
        with mock.patch.dict(sys.modules, stubs), \
                mock.patch.dict(vars(opos), {name: stubs[f"opos.{name}"] for name in names}):
            spec.loader.exec_module(page)
        return page

    def test_host_page_replayed_request_starts_one_worker(self):
        page = self.host_page()
        payload = {"action": "ask", "question": "Same question", "panes": ["phone"],
                   "request_id": "3a" * 16, "request_id_epoch": page._STATE.request_epoch}
        with mock.patch.object(page.ai_answers, "shared", return_value=self.answers), \
                mock.patch.object(page, "_chosen_panes", return_value=(["phone"], {})), \
                mock.patch.object(page, "snapshot", return_value={}), \
                mock.patch.object(page._STATE, "_start_jobs") as start_jobs:
            self.assertEqual(page.post(payload)[0], 200)
            ident = self.answers.current("phone")["id"]
            self.assertEqual(page.post(payload)[0], 409)
            start_jobs.assert_called_once()
        self.assertEqual([row["id"] for row in self.answers.snapshot()["answers"]], [ident])

    def test_host_phone_worker_finishes_at_a_complete_utf8_boundary(self):
        page = self.host_page()
        ident = self.answers.ask("phone", "Long answer")["id"]
        self.answers.begin(ident)
        route = type("Route", (), {"name": "phone model", "where": "phone"})()

        class Stream:
            tokens = 10
            tps = None
            finish = None

            def __enter__(self):
                return self

            def __exit__(self, *_args):
                pass

            def __iter__(self):
                return iter(["a" * (ai_answers.MAX_ANSWER_BYTES - 3), "é🌍", "unused"])

        stream = Stream()
        stream.route = route
        worker = page.PhoneWorker(self.answers, ident)
        with mock.patch.object(page.muse, "stream", return_value=stream, create=True), \
                mock.patch.object(worker, "_work", side_effect=lambda: worker._read(route, "Long answer")):
            worker._run()
        answer = self.answers.get(ident)
        self.assertEqual((answer["state"], answer["finish"]), ("done", "length"))
        self.assertEqual(answer["bytes"], ai_answers.MAX_ANSWER_BYTES - 1)
        self.assertTrue(answer["text"].endswith("é"))

    def test_host_page_reopen_refuses_noop_and_clears_three_refusals(self):
        page = self.host_page()
        with mock.patch.object(page, "_service", return_value=self.link), \
                mock.patch.object(page, "snapshot", side_effect=self.link.snapshot):
            challenge = self.link.snapshot()["control"]["challenge"]
            self.assertEqual(page.post({"action": "reopen", "proof": self.proof("reopen")}),
                             REOPEN_NO_CHANGE)
            self.assertNotEqual(self.link.snapshot()["control"]["challenge"], challenge)
            self.assertEqual(self.pc.enrol().status, 202)
            pending = self.link.snapshot()["pending"]
            self.assertEqual(page.post({"action": "reopen", "proof": self.proof("reopen")}),
                             REOPEN_NO_CHANGE)
            self.assertEqual(self.link.snapshot()["pending"], pending)
            for attempt in range(3):
                if attempt:
                    self.clock.advance(61)
                    self.assertEqual(self.pc.enrol().status, 202)
                self.assertTrue(self.link.deny(self.pc.code))
            self.assertEqual(self.link.snapshot()["enrol"], "closed")
            status, data = page.post({"action": "reopen", "proof": self.proof("reopen")})
            self.assertEqual((status, data["enrol"]), (200, "open"))

    def test_host_page_noop_reopen_with_paired_computer_preserves_pairing(self):
        self.enrolled()
        page = self.host_page()
        paired = self.link.snapshot()["pc"]
        challenge = self.link.snapshot()["control"]["challenge"]
        with mock.patch.object(page, "_service", return_value=self.link), \
                mock.patch.object(page, "snapshot", side_effect=self.link.snapshot):
            self.assertEqual(page.post({"action": "reopen", "proof": self.proof("reopen")}),
                             REOPEN_NO_CHANGE)
        self.assertEqual(self.link.snapshot()["pc"], paired)
        self.assertNotEqual(self.link.snapshot()["control"]["challenge"], challenge)
        self.assertEqual(self.pc.enrol().status, 409)

class PhoneLaneTests(Base):
    def test_stop_before_or_during_connect_sends_no_request(self):
        model = link_api.PhoneModel("http://127.0.0.1:8080/v1", "tiny.gguf")
        for before_connect in (True, False):
            with self.subTest(before_connect=before_connect):
                call = link_api.PhoneCall()
                connection = mock.Mock(sock=None)

                def connect():
                    call.cancel()
                    connection.sock = mock.Mock()

                if before_connect:
                    call.cancel()
                else:
                    connection.connect.side_effect = connect
                with mock.patch.object(http.client, "HTTPConnection", return_value=connection):
                    with self.assertRaises(StopIteration) as stopped:
                        next(model.stream("Why is the sky blue?", call))
                self.assertEqual(stopped.exception.value, "cancelled")
                self.assertEqual(connection.connect.call_count, int(not before_connect))
                connection.request.assert_not_called()
                connection.close.assert_called_once()

    def test_stop_shuts_down_socket_before_publishing_cancellation(self):
        call = link_api.PhoneCall()
        sock = mock.Mock()
        call.attach(mock.Mock(sock=sock))

        def publish_cancellation():
            sock.shutdown.assert_called_once_with(socket.SHUT_RDWR)

        with mock.patch.object(call.cancelled, "set", side_effect=publish_cancellation) as publish:
            call.cancel()
        publish.assert_called_once()

    def test_stop_interrupts_blocked_request_send(self):
        model = link_api.PhoneModel("http://127.0.0.1:8080/v1", "tiny.gguf")
        call = link_api.PhoneCall()
        sock = mock.Mock()
        connection = mock.Mock(sock=sock)
        stopper = threading.Thread(target=call.cancel)

        def request(*args, **kwargs):
            stopper.start()
            self.addCleanup(stopper.join, 5)
            stopper.join(5)
            self.assertTrue(call.cancelled.is_set())
            raise OSError("socket shut down")

        connection.request.side_effect = request
        with mock.patch.object(http.client, "HTTPConnection", return_value=connection):
            with self.assertRaises(StopIteration) as result:
                next(model.stream("Why is the sky blue?", call))
        self.assertEqual(result.exception.value, "cancelled")
        sock.shutdown.assert_called_once_with(socket.SHUT_RDWR)
        connection.getresponse.assert_not_called()
        connection.close.assert_called_once()

    def test_phone_model_url_must_be_loopback_http(self):
        for url in ("https://127.0.0.1:8080/v1", "http://example.com:8080/v1", "http://127.0.0.1/v1",
                    "http://user:pw@127.0.0.1:8080/v1", "http://203.0.113.5:8080/v1"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                link_api.PhoneModel(url, "m")
        for url in ("http://127.0.0.1:8080/v1?", "http://127.0.0.1:8080/v1#", "http://127.0.0.1:99999/v1"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                link_api.PhoneModel(url, "m")
        with self.assertRaises(ValueError):
            link_api.PhoneModel("http://127.0.0.1:8080/v1", "   ")
        self.assertEqual(link_api.PhoneModel("http://127.0.0.1:8080/v1/", "m").url,
                         "http://127.0.0.1:8080/v1/chat/completions")

    def test_phone_lane_streams_into_the_store(self):
        llama = FakeLlama()
        self.addCleanup(llama.close)
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf", "Tiny"))
        self.assertTrue(api.snapshot()["phone"]["ready"])
        status, data = api.post({"action": "ask", "question": "Sky?", "panes": ["phone"]})
        self.assertEqual(status, 200, data)
        ident = data["phone"]["answer"]["id"]
        wait_for(lambda: self.answers.get(ident)["state"] == "done")
        phone = api.snapshot()["phone"]
        self.assertEqual((phone["answer"]["text"], phone["model"], phone["where"]),
                         ("Blue light scatters.", "Tiny", "on this phone"))
        path, body = llama.requests[0]
        self.assertEqual((path, body["model"], body["stream"], body["messages"][-1]["content"]),
                         ("/v1/chat/completions", "tiny.gguf", True, "Sky?"))

    def test_phone_lane_uses_context_and_retry_keeps_it_private(self):
        model = mock.Mock(spec=link_api.PhoneModel)
        model.label = "Tiny"
        model.ready.return_value = True
        model.stream.side_effect = lambda *args, **kwargs: iter(["Complete."])
        api = self.api(model)
        question, context = "Sky?", "Notebook memory:\nBlue.\n\nQuestion:\nSky?"
        request_id = "a1" * 16
        status, data = api.post({"action": "ask", "question": question, "panes": ["phone"],
                                 "request_id": request_id, "notebook_context": context})
        self.assertEqual(status, 200, data)
        for attempt in range(2):
            answer = data["phone"]["answer"]
            ident = answer["id"]
            wait_for(lambda: self.answers.get(ident)["state"] == "done")
            self.assertEqual(model.stream.call_args.args[0], context)
            self.assertEqual(answer["question"], question)
            self.assertNotIn("notebook_context", answer)
            self.assertNotIn("notebook_context", self.answers.snapshot()["answers"][0])
            self.assertEqual(answer["request_id"], request_id)
            if attempt == 0:
                status, data = api.post({"action": "retry", "pane": "phone", "id": ident})
                self.assertEqual(status, 200, data)
                self.assertNotEqual(data["phone"]["answer"]["id"], ident)
        self.assertEqual(model.stream.call_count, 2)

    def test_safe_retry_changes_only_the_phone_completion_payload(self):
        llama = FakeLlama()
        self.addCleanup(llama.close)
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        status, data = api.post({"action": "ask", "question": "Sky?", "panes": ["phone"]})
        self.assertEqual(status, 200)
        ident = data["phone"]["answer"]["id"]
        wait_for(lambda: self.answers.get(ident)["state"] == "done")
        normal_body = {"model": "tiny.gguf", "stream": True, "max_tokens": 4096,
                       "messages": [{"role": "user", "content": "Sky?"}]}
        self.assertEqual(llama.requests[-1][1], normal_body)

        with mock.patch.object(link_api.secrets, "randbits", side_effect=(101, 202)):
            for seed in (101, 202):
                status, data = api.post({"action": "retry", "pane": "phone", "id": ident, "safe": 1})
                self.assertEqual(status, 200)
                ident = data["phone"]["answer"]["id"]
                wait_for(lambda: self.answers.get(ident)["state"] == "done")
                self.assertEqual(llama.requests[-1][1],
                                 {**normal_body, "seed": seed, "temperature": 0.1, "repeat_penalty": 1.1})

        for safe in (None, "1"):
            body = {"action": "retry", "pane": "phone", "id": ident}
            if safe is not None:
                body["safe"] = safe
            status, data = api.post(body)
            self.assertEqual(status, 200)
            ident = data["phone"]["answer"]["id"]
            wait_for(lambda: self.answers.get(ident)["state"] == "done")
            self.assertEqual(llama.requests[-1][1], normal_body)

    def test_cancel_stops_a_phone_answer(self):
        llama = FakeLlama(hold=threading.Event())
        self.addCleanup(llama.close)
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        _, data = api.post({"action": "ask", "question": "Long?", "panes": ["phone"]})
        ident = data["phone"]["answer"]["id"]
        wait_for(lambda: self.answers.get(ident)["state"] in ("loading", "answering"))
        job = api.workers[ident]
        status, data = api.post({"action": "cancel", "id": ident})
        self.assertEqual((status, data["phone"]["answer"]["state"]), (200, "cancelled"))
        # Cancel closes the connection, so the blocked read wakes without the server's help.
        job.thread.join(2)
        self.assertFalse(job.thread.is_alive())
        self.assertEqual(self.answers.get(ident)["state"], "cancelled")

    def test_cancel_after_the_response_started_still_closes_the_stream(self):
        # The server answers HTTP/1.0 with Connection: close, so http.client drops its own
        # socket handle once headers arrive; cancel must still wake the blocked read.
        llama = FakeLlama(hold=threading.Event())
        self.addCleanup(llama.close)
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        _, data = api.post({"action": "ask", "question": "Long?", "panes": ["phone"]})
        ident = data["phone"]["answer"]["id"]
        wait_for(lambda: self.answers.get(ident)["text"] != "")  # first piece: headers are in
        job = api.workers[ident]
        api.post({"action": "cancel", "id": ident})
        job.thread.join(2)
        self.assertFalse(job.thread.is_alive())

    def phone_answer(self, llama):
        self.addCleanup(llama.close)
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        _, data = api.post({"action": "ask", "question": "Hi", "panes": ["phone"]})
        ident = data["phone"]["answer"]["id"]
        wait_for(lambda: self.answers.get(ident)["state"] in ai_answers.FINAL)
        return api, self.answers.get(ident)

    def test_stream_endings(self):
        cases = [
            (dict(finish="length"), ("done", "length", None)),
            (dict(finish="tool_calls"), ("done", "stop", None)),
            (dict(finish=None, done=True), ("done", "stop", None)),
            (dict(finish=None, stream_error=True), ("failed", None, "stream_error")),
            (dict(finish=None, done=False), ("failed", None, "stream_error")),  # cut off mid-answer
            (dict(status=500), ("failed", None, "stream_error")),
            (dict(content_type="application/json"), ("failed", None, "stream_error")),
            (dict(pieces=("x" * 5000,) * 3), ("done", "length", None)),
        ]
        for kwargs, expected in cases:
            with self.subTest(**{k: str(v)[:20] for k, v in kwargs.items()}):
                api, answer = self.phone_answer(FakeLlama(**kwargs))
                self.assertEqual((answer["state"], answer["finish"], answer["error"]), expected)
                self.assertTrue(api.snapshot()["phone"]["ready"])  # only an unreachable server clears ready

    def test_sse_line_can_span_http_chunks(self):
        _, answer = self.phone_answer(FakeLlama(chunked=True))
        self.assertEqual((answer["state"], answer["text"]), ("done", "Blue light scatters."))

    def test_answer_limit_keeps_complete_utf8_and_finishes(self):
        pieces = ("x" * 4095,) * 3 + ("é🌍",)
        _, answer = self.phone_answer(FakeLlama(pieces=pieces))
        self.assertEqual((answer["state"], answer["finish"]), ("done", "length"))
        self.assertEqual(answer["bytes"], ai_answers.MAX_ANSWER_BYTES - 1)

    def test_multibyte_text_survives_piece_boundaries(self):
        _, answer = self.phone_answer(FakeLlama(pieces=("caf", "é ", "🌍", "\r\nok")))
        self.assertEqual((answer["state"], answer["text"]), ("done", "café 🌍\nok"))

    def test_unreachable_phone_model_fails_with_a_code(self):
        llama = FakeLlama()
        url = llama.url
        llama.close()
        api = self.api(link_api.PhoneModel(url, "tiny.gguf"))
        _, data = api.post({"action": "ask", "question": "Hi", "panes": ["phone"]})
        ident = data["phone"]["answer"]["id"]
        wait_for(lambda: self.answers.get(ident)["state"] == "failed")
        self.assertEqual(self.answers.get(ident)["error"], "no_model")
        self.assertFalse(api.snapshot()["phone"]["ready"])

    def test_health_loading_is_not_ready_but_unsupported_health_is_compatible(self):
        for status, ready in [(200, True), (503, False), (404, True), (501, True)]:
            with self.subTest(status=status):
                connection = mock.MagicMock()
                connection.getresponse.return_value.__enter__.return_value.status = status
                model = link_api.PhoneModel("http://127.0.0.1:8080/v1", "tiny.gguf")
                with mock.patch.object(http.client, "HTTPConnection", return_value=connection):
                    self.assertEqual(model.ready(), ready)
                connection.request.assert_called_once_with("GET", "/health")

    def test_connected_model_timing_out_before_headers_is_a_stream_error(self):
        model = link_api.PhoneModel("http://127.0.0.1:8080/v1", "tiny.gguf")
        connection = mock.Mock()
        connection.getresponse.side_effect = TimeoutError("header timeout")
        with mock.patch.object(http.client, "HTTPConnection", return_value=connection), \
                self.assertRaises(link_api.StreamError):
            next(model.stream("A question", link_api.PhoneCall()))
        connection.connect.assert_called_once()
        connection.close.assert_called_once()

    def test_phone_readiness_tracks_server_loss_and_recovery(self):
        llama = FakeLlama()
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        self.assertTrue(api.snapshot()["phone"]["ready"])
        llama.close()
        time.sleep(link_api.PHONE_PROBE_INTERVAL)
        self.assertFalse(api.snapshot()["phone"]["ready"])

    def test_phone_readiness_recovers_after_server_restart(self):
        llama = FakeLlama()
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        self.assertTrue(api.snapshot()["phone"]["ready"])
        llama.close()
        time.sleep(link_api.PHONE_PROBE_INTERVAL)
        self.assertFalse(api.snapshot()["phone"]["ready"])
        # A new server on a fresh port proves probe failures do not poison later starts.
        restarted = FakeLlama()
        api.phone = link_api.PhoneModel(restarted.url, "tiny.gguf")
        self.addCleanup(restarted.close)
        self.assertTrue(api.snapshot()["phone"]["ready"])

    def test_stalled_phone_stream_fails_within_read_timeout(self):
        llama = FakeLlama(hold=threading.Event())
        api = self.api(link_api.PhoneModel(llama.url, "tiny.gguf"))
        phone = api.phone
        original = phone.stream

        def short_timeout(*args, **kwargs):
            kwargs["timeout"] = 0.2
            return original(*args, **kwargs)

        phone.stream = short_timeout
        _, data = api.post({"action": "ask", "question": "Hi", "panes": ["phone"]})
        ident = data["phone"]["answer"]["id"]
        job = api.workers[ident]
        job.thread.join(3)
        self.assertFalse(job.thread.is_alive())
        self.assertEqual(self.answers.get(ident)["state"], "failed")
        self.assertEqual(self.answers.get(ident)["error"], "stream_error")


class NotebookContextTests(Base):
    def test_maximum_escaped_ask_reaches_both_gpu_work_routes(self):
        self.enrolled()
        model = {"id": "big-model", "label": "Big model", "maker": "Lab", "gpu": None}
        self.assertEqual(self.pc.advertise([model]).status, 200)
        self.assertEqual(self.pc.lane_status("g1", "ready").status, 200)
        api = self.api()
        question, context = "q" * 4096, "c" * 6000
        payload = json.dumps({"action": "ask", "question": question, "panes": ["gpu", "g1"],
                              "request_id": "7" * 32, "request_id_epoch": api.snapshot()["request_id_epoch"],
                              "notebook_context": context})
        encoded = payload.replace(question, r"\u0071" * 4096).replace(context, r"\u0063" * 6000).encode()
        parsed = secure.read_json_body(io.BytesIO(encoded), {"Content-Length": str(len(encoded))},
                                       link_api.BODY_LIMIT)
        status, snapshot = api.post(parsed)
        self.assertEqual(status, 200, snapshot)
        answer = snapshot["gpu"]["answer"]
        self.assertEqual(answer["question"], question)
        self.assertNotIn("notebook_context", answer)
        old_job = self.pc.data(self.pc.work())
        self.assertEqual(old_job["question"], question)
        self.assertNotIn("notebook_context", old_job)
        for target in ("/v1/work?wait=0", "/v1/lanes/g1/work?wait=0"):
            request = self.pc.prepare("GET", target)
            request[2][gpu_link_proto.NOTEBOOK_CONTEXT_HEADER] = "1"
            reply = self.pc.send(*request)
            self.assertEqual(reply.status, 200, reply.body)
            job = self.pc.data(reply)
            self.assertEqual((job["question"], job["notebook_context"]), (question, context))

    def test_invalid_notebook_context_is_refused_before_storage(self):
        api = self.api()
        for request_id, context, error in (
            (None, "context", "valid request identifier"),
            ("bad id", "context", "Invalid request identifier"),
            ("7" * 32, None, "must be text"),
            ("8" * 32, ["context"], "must be text"),
            ("9" * 32, "é" * 3000 + "a", "6,000 bytes"),
        ):
            with self.subTest(request_id=request_id, error=error):
                payload = {"action": "ask", "question": "Typed?", "panes": ["gpu"],
                           "notebook_context": context}
                if request_id is not None:
                    payload["request_id"] = request_id
                status, response = api.post(payload)
                self.assertEqual(status, 400, response)
                self.assertIn(error, response["error"])
        self.assertEqual(self.answers.snapshot()["answers"], [])


class HttpTests(Base):
    """Drive the server exactly as AiClient.java does."""

    def setUp(self):
        super().setUp()
        self.server = link_api.AppServer(self.api(), port=0)
        self.server.start()
        self.addCleanup(self.server.stop)
        self.port = self.server.port

    def request(self, method, path, body=None, headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            connection.request(method, path, body, headers or {})
            response = connection.getresponse()
            return response.status, dict(response.getheaders()), response.read()
        finally:
            connection.close()

    def token(self):
        status, headers, body = self.request("GET", "/ai", headers={"Accept": "text/html"})
        self.assertEqual(status, 200)
        self.assertTrue(headers["Content-Type"].startswith("text/html"))
        return TOKEN_RE.search(body.decode()).group(1)

    def post(self, data, token=None, **overrides):
        body = json.dumps(data).encode()
        headers = {"Content-Type": "application/json; charset=utf-8", "Origin": f"http://127.0.0.1:{self.port}",
                   "X-OPOS-Token": token or self.token()}
        headers.update(overrides)
        return self.request("POST", "/api/ai", body, headers)

    def test_token_page_and_snapshot(self):
        token = self.token()
        status, headers, body = self.request("GET", "/api/ai", headers={"X-OPOS-Token": token})
        self.assertEqual(status, 200)
        self.assertEqual(headers["Cache-Control"], "no-store")
        self.assertEqual(headers["X-Content-Type-Options"], "nosniff")
        self.assertIn("gpu", json.loads(body))

    def test_missing_or_wrong_token_is_403(self):
        self.assertEqual(self.request("GET", "/api/ai")[0], 403)
        self.assertEqual(self.request("GET", "/api/ai", headers={"X-OPOS-Token": "wrong"})[0], 403)
        status, _, body = self.post({"action": "reopen"}, token="wrong")
        self.assertEqual((status, json.loads(body)), (403, {"error": "forbidden"}))

    def test_post_checks_origin_type_host_and_size(self):
        token = self.token()
        self.assertEqual(self.post({"action": "reopen"}, token, Origin="http://evil.example")[0], 403)
        self.assertEqual(self.post({"action": "reopen"}, token, **{"Content-Type": "text/plain"})[0], 415)
        self.assertEqual(self.post({"action": "reopen"}, token, Host="evil.example")[0], 403)
        status, _, body = self.post({"action": "ask", "question": "x" * link_api.BODY_LIMIT}, token)
        self.assertEqual((status, json.loads(body)), (413, {"error": "body too large"}))
        self.assertEqual(self.request("GET", "/ai", headers={"Host": "evil.example"})[0], 403)
        self.assertEqual(self.request("GET", "/other")[0], 404)
        self.assertEqual(self.request("DELETE", "/api/ai")[0], 405)

    def test_refused_post_closes_so_its_body_is_never_a_request(self):
        import socket
        body = b'GET /ai HTTP/1.1\r\nHost: 127.0.0.1:%d\r\n\r\n' % self.port
        head = (f"POST /api/ai HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\nOrigin: http://evil.example\r\n"
                f"Content-Type: application/json\r\nContent-Length: {len(body)}\r\n\r\n").encode()
        with socket.create_connection(("127.0.0.1", self.port), timeout=5) as sock:
            sock.sendall(head + body)
            data = b""
            while chunk := sock.recv(65536):
                data += chunk
        self.assertEqual(data.count(b"HTTP/1.1 "), 1)
        self.assertTrue(data.startswith(b"HTTP/1.1 403 "))

    def test_repeated_security_headers_are_refused(self):
        token = self.token()
        for name, value in (("Host", f"127.0.0.1:{self.port}"), ("Origin", f"http://127.0.0.1:{self.port}"),
                            ("X-OPOS-Token", token)):
            with self.subTest(name=name):
                body = b'{"action":"reopen"}'
                head = (f"POST /api/ai HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\n"
                        f"Origin: http://127.0.0.1:{self.port}\r\nX-OPOS-Token: {token}\r\n"
                        f"{name}: {value}\r\nContent-Type: application/json\r\n"
                        f"Content-Length: {len(body)}\r\nConnection: close\r\n\r\n").encode()
                self.assertTrue(self.raw(head + body).startswith(b"HTTP/1.1 400 "))

    def test_get_with_a_body_and_odd_methods_close(self):
        reply = self.raw(f"GET /ai HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\nContent-Length: 4\r\n\r\n".encode()
                         + f"GET /ai HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\n\r\n".encode())
        self.assertEqual(reply.count(b"HTTP/1.1 "), 1)
        self.assertTrue(reply.startswith(b"HTTP/1.1 400 "))
        self.assertIn(b"Connection: close", reply)
        for method in ("HEAD", "OPTIONS", "BREW"):
            with self.subTest(method=method):
                reply = self.raw(f"{method} /api/ai HTTP/1.1\r\nHost: 127.0.0.1:{self.port}\r\n\r\n".encode())
                self.assertRegex(reply[:12], rb"HTTP/1.1 (405|501)")
                self.assertIn(b"X-Content-Type-Options: nosniff", reply)

    def test_http_1_0_post_is_answered_and_closed(self):
        token = self.token()
        body = json.dumps({"action": "control_check", "proof": self.proof("control_check")}).encode()
        reply = self.raw((f"POST /api/ai HTTP/1.0\r\nHost: 127.0.0.1:{self.port}\r\nX-OPOS-Token: {token}\r\n"
                          f"Content-Type: application/json\r\nContent-Length: {len(body)}\r\n\r\n").encode() + body)
        self.assertTrue(reply.startswith(b"HTTP/1.0 200 ") or reply.startswith(b"HTTP/1.1 200 "), reply[:40])

    def raw(self, data):
        import socket
        with socket.create_connection(("127.0.0.1", self.port), timeout=5) as sock:
            sock.sendall(data)
            out = b""
            while chunk := sock.recv(65536):
                out += chunk
        return out

    def test_ask_and_refusal_over_http(self):
        self.enrolled()
        token = self.token()
        status, _, body = self.post({"action": "ask", "question": "Hello", "panes": ["phone", "gpu"]}, token)
        self.assertEqual(status, 200, body)
        self.assertEqual(json.loads(body)["gpu"]["answer"]["question"], "Hello")
        status, _, body = self.post({"action": "ask", "question": "Again", "panes": ["gpu"]}, token)
        self.assertEqual((status, json.loads(body)), (400, {"error": "Wait for this answer, or stop it."}))

    def test_identified_ask_uses_the_http_snapshot_epoch(self):
        self.enrolled()
        token = self.token()
        status, _, body = self.request("GET", "/api/ai", headers={"X-OPOS-Token": token})
        self.assertEqual(status, 200)
        snapshot = json.loads(body)
        self.assertEqual(snapshot["request_id_version"], 2)
        payload = {"action": "ask", "question": "Hello", "panes": ["gpu"], "request_id": "7" * 32,
                   "request_id_epoch": snapshot["request_id_epoch"]}
        status, _, body = self.post(payload, token)
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["gpu"]["answer"]["request_id"], payload["request_id"])
        status, _, body = self.post(payload, token)
        self.assertEqual((status, json.loads(body)), (409, {"error": "This request cannot be sent again."}))

    def test_binds_loopback_only(self):
        with self.assertRaises(ValueError):
            link_api.AppServer(self.api(), host="0.0.0.0", port=0)

    def test_stop_without_start_returns(self):
        server = link_api.AppServer(self.api(), port=0)
        done = threading.Event()
        threading.Thread(target=lambda: (server.stop(), done.set()), daemon=True).start()
        self.assertTrue(done.wait(3))


class RunnerTests(unittest.TestCase):
    def test_runner_serves_the_app_api(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        env = mock.patch.dict(os.environ)
        env.start()
        self.addCleanup(env.stop)
        self.addCleanup(gpu_link_server.stop)
        self.addCleanup(ai_answers.reset)
        stop, apps, started, out = threading.Event(), [], threading.Event(), io.StringIO()

        def target():
            with contextlib.redirect_stdout(out):
                run_link.main(["--port", "0", "--app-port", "0", "--state-dir", temp.name],
                              stop=stop, ready=lambda port: started.set(), app_ready=apps.append)

        thread = threading.Thread(target=target)
        thread.start()
        self.addCleanup(thread.join, 10)
        self.addCleanup(stop.set)
        self.assertTrue(started.wait(10), out.getvalue())
        port = apps[0].port
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        connection.request("GET", "/ai")
        token = TOKEN_RE.search(connection.getresponse().read().decode()).group(1)
        connection.request("GET", "/api/ai", headers={"X-OPOS-Token": token})
        data = json.loads(connection.getresponse().read())
        connection.close()
        self.assertFalse(data["phone"]["ready"])
        self.assertEqual(data["gpu"]["link"]["enrol"], "open")
        self.assertIn(f"App API on http://127.0.0.1:{port}/api/ai (no phone lane).", out.getvalue())

    def test_phone_flags_go_together_and_stay_on_loopback(self):
        for argv in (["--phone-url", "http://127.0.0.1:8080/v1"], ["--phone-model", "m"],
                     ["--phone-url", "http://10.1.2.3:8080/v1", "--phone-model", "m"]):
            with self.subTest(argv=argv), contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                run_link.arguments(argv)
        args = run_link.arguments(["--phone-url", "http://127.0.0.1:8080/v1", "--phone-model", "m"])
        self.assertEqual(args.phone.model, "m")


if __name__ == "__main__":
    unittest.main()
