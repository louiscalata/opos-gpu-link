# SPDX-License-Identifier: Apache-2.0
"""Private rewrite actions and signed jobs without a phone listener."""

import contextlib
import importlib
import json
import math
import socket
import statistics
import threading
import time
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler
from pathlib import Path

import pytest
from opos import ai_answers, gpu_link, link_api
from opos import gpu_link_proto as proto
from opos.store import Store

from tests.gpu_link_fake_pc import Clock, FakePC, RandomBytes

RESULT = {"question": "What makes the sky blue?", "summary": "We discussed sunlight."}


@pytest.fixture
def lane(tmp_path):
    store = Store(tmp_path)
    answers = ai_answers.AnswerStore(store)
    clock = Clock()
    model = tmp_path / "model.gguf"
    model.write_bytes(b"fixture")
    link = gpu_link.LinkService(answers, store, model, clock=clock, rand=RandomBytes())
    link._hasher.join(2)
    pc = FakePC(link)
    assert pc.enrol().status == 202
    assert link.allow(pc.code)
    assert pc.hello().status == 200
    api = link_api.LinkApi(answers=lambda: answers, link=lambda: link)
    yield api, pc, clock, answers
    link.close()


def action(api, kind, ident=1, **fields):
    status, result = api.post({"action": f"rewrite_{kind}", "request_id": f"{ident:032x}", **fields})
    assert status == 200
    assert result["request_id"] == f"{ident:032x}"
    return result


def enqueue(api, ident=1):
    return action(api, "enqueue", ident, question="Why is it blue?", context="We discussed the sky.")


def poll(pc, *active):
    reply = pc.request("GET", "/v1/rewrite/work?active=" + ",".join(active))
    assert reply.status == 200
    return pc.data(reply)


def finish(pc, work, result=RESULT):
    return pc.request("POST", "/v1/rewrite/result", proto.dumps({
        "request_id": work["request_id"], "lease": work["lease"], "result": result,
    }))


def test_private_actions_and_legacy_reply_shapes(lane):
    api, pc, _, answers = lane
    assert set(pc.data(pc.hello())) == {"proto", "label", "epoch"}
    assert pc.data(pc.status("ready")) == {"cancel": None}
    answer = answers.ask("gpu", "Plain question")
    old_work = pc.data(pc.work())
    assert set(old_work) == {"lease", "model_sha256", "question", "partial"}
    assert old_work["question"] == "Plain question"
    assert enqueue(api, 2)["state"] == "unavailable"

    assert poll(pc) == {"work": None, "cancel": []}
    before = api.snapshot()
    assert enqueue(api)["state"] == "queued"
    assert enqueue(api)["state"] == "queued"
    work = poll(pc)["work"]
    assert work["remaining_ms"] == 8000
    assert enqueue(api)["state"] == "running"
    assert poll(pc, work["lease"])["work"] is None
    assert finish(pc, work).status == 204
    assert action(api, "read") == {"request_id": work["request_id"], "state": "done", "result": RESULT}
    assert answers.current("gpu")["id"] == answer["id"]
    assert not answers.has_request_id(work["request_id"])
    assert api.snapshot() == before


def test_cancel_expiration_and_lease_binding(lane):
    api, pc, clock, _ = lane
    assert pc.send("GET", "/v1/rewrite/work?active=").status == 401
    assert enqueue(api, 9)["state"] == "unavailable"
    poll(pc)
    assert enqueue(api, 9)["state"] == "unavailable"
    assert action(api, "cancel", 8)["state"] == "cancelled"
    assert enqueue(api, 8)["state"] == "cancelled"
    enqueue(api)
    enqueue(api, 2)
    first = poll(pc)["work"]
    second = poll(pc, first["lease"])["work"]
    assert first["lease"] != second["lease"]
    assert finish(pc, dict(first, lease=second["lease"])).status == 404
    assert action(api, "cancel")["state"] == "cancelled"
    assert poll(pc, first["lease"], second["lease"])["cancel"] == [first["lease"]]
    assert finish(pc, first).status == 404
    clock.advance(8)
    assert action(api, "read", 2)["state"] == "expired"
    assert finish(pc, second).status == 404
    assert enqueue(api, 2)["state"] == "expired"


@pytest.mark.parametrize("result", [
    {"question": "", "summary": ""},
    {"question": "é" * 513, "summary": ""},
    {"question": "Valid?", "summary": "x" * 3073},
    {"question": "x" * 1024, "summary": "x" * 3072},
])
def test_phone_refuses_invalid_results(lane, result):
    api, pc, _, _ = lane
    poll(pc)
    enqueue(api)
    work = poll(pc)["work"]
    assert finish(pc, work, result).status in (400, 413)
    assert action(api, "read")["state"] == "running"


def test_result_exact_utf8_and_payload_limit(lane):
    api, pc, clock, answers = lane
    poll(pc)
    enqueue(api)
    clock.advance(3)
    work = poll(pc)["work"]
    assert work["remaining_ms"] == 5000
    question = "é" * 512
    summary = "x" * (4096 - len(proto.dumps({"question": question, "summary": ""})))
    result = {"question": question, "summary": summary}
    assert len(proto.dumps(result)) == 4096
    assert finish(pc, work, result).status == 204
    assert action(api, "read")["result"] == result
    assert action(api, "cancel")["state"] == "cancelled"
    assert "result" not in action(api, "read")
    plain = "Keep this question as typed.  "
    assert api.post({"action": "ask", "question": plain, "panes": ["gpu"], "request_id": work["request_id"]})[0] == 200
    assert answers.current("gpu")["question"] == plain


@pytest.fixture
def companion(monkeypatch):
    root = Path(__file__).resolve().parents[2]
    monkeypatch.syspath_prepend(str(root / "companion"))
    return importlib.import_module("gpu_link_rewrite")


class LocalPc:
    request_limit = 1

    def __init__(self, pc):
        self.pc = pc
        self.epoch = None

    def hello(self):
        self.pc.hello()
        self.epoch = self.pc.epoch

    def send(self, method, target, body=b""):
        reply = self.pc.request(method, target, body)
        from gpu_link_worker import checked_reply

        return reply.status, checked_reply(target, reply.status, reply.body)


def test_new_companion_old_phone_falls_back(lane, companion, monkeypatch):
    api, pc, _, _ = lane
    parse_target = proto.parse_target

    def legacy_target(method, target):
        if target.startswith("/v1/rewrite/"):
            raise proto.ProtoError("request")
        return parse_target(method, target)

    monkeypatch.setattr(proto, "parse_target", legacy_target)
    worker = companion.RewriteWorker(LocalPc(pc), None)
    worker.run(threading.Event())
    assert enqueue(api)["state"] == "unavailable"
    assert pc.data(pc.status("ready")) == {"cancel": None}


def test_cli_configuration_and_1235_refusal(companion, capsys):
    cli = importlib.import_module("opos_gpu_link")
    args = cli.arguments(["--label", "Fixture", "--model", "fixture"])
    assert args.rewrite_url is None and args.rewrite_model is None
    with pytest.raises(SystemExit) as refused:
        cli.arguments(["--rewrite-url", "http://localhost:01235/v1/chat/completions"])
    assert refused.value.code == 2
    assert "rewrite URL cannot use port 1235" in capsys.readouterr().err
    with pytest.raises(companion.ToolError, match="1235"):
        companion.RewriteModel("https://[::1]:1235/v1/chat/completions", "fixture")


@pytest.fixture
def fake_model(monkeypatch):
    """Run a real HTTP handler through anonymous socket pairs, with no listener."""
    handler = None
    threads = []

    def connect(connection):
        assert (connection.host, connection.port) == ("127.0.0.1", 49152)
        if handler is None:
            raise ConnectionRefusedError("fake model is down")
        client, server = socket.socketpair()
        client.settimeout(connection.timeout)
        connection.sock = client

        def serve(request_handler=handler):
            with server:
                request_handler(server, ("127.0.0.1", 49152), None)

        thread = threading.Thread(target=serve)
        threads.append(thread)
        thread.start()

    monkeypatch.setattr(HTTPConnection, "connect", connect)

    @contextlib.contextmanager
    def running(*, status=200, content=None, hold=None):
        nonlocal handler
        requests = []
        if content is None:
            content = json.dumps(RESULT)

        class Handler(BaseHTTPRequestHandler):
            def do_POST(self):
                requests.append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
                if hold is not None:
                    hold.wait(3)
                body = json.dumps({"choices": [{"message": {"content": content}}]}).encode()
                with contextlib.suppress(BrokenPipeError, ConnectionResetError):
                    self.send_response(status)
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

            def log_message(self, *args):
                pass

        handler = Handler
        try:
            yield requests
        finally:
            handler = None
            if hold is not None:
                hold.set()
            for thread in threads:
                thread.join(2)
                assert not thread.is_alive()
            threads.clear()

    return running


def model_at(companion):
    return companion.RewriteModel("http://127.0.0.1:49152/v1/chat/completions", "fixture")


def complete(companion, model, budget=1, call=None):
    return model.complete("Why is it blue?", "We discussed the sky.", time.monotonic() + budget,
                          call or companion.RewriteCall())


def test_model_up_down_back_and_one_shot(companion, fake_model):
    with fake_model() as requests:
        model = model_at(companion)
        assert complete(companion, model) == RESULT
        assert len(requests) == 1
        request = requests[0]
        assert request["temperature"] == 0 and request["max_tokens"] == 512
        assert request["stream"] is False and request["response_format"] == {"type": "json_object"}
        assert json.loads(request["messages"][1]["content"]) == {
            "question": "Why is it blue?", "context": "We discussed the sky.",
        }
    started = time.monotonic()
    assert complete(companion, model, budget=2) is None
    assert time.monotonic() - started < 1
    with fake_model() as requests:
        assert complete(companion, model) == RESULT
        assert len(requests) == 1


@pytest.mark.parametrize(("status", "content"), [(503, None), (200, "not json")])
def test_model_refusal_is_one_attempt(companion, fake_model, status, content):
    with fake_model(status=status, content=content) as requests:
        assert complete(companion, model_at(companion)) is None
        assert len(requests) == 1


def test_slow_model_obeys_remaining_budget(companion, fake_model):
    hold = threading.Event()
    with fake_model(hold=hold) as requests:
        model = model_at(companion)
        started = time.monotonic()
        assert complete(companion, model, budget=0.15) is None
        assert time.monotonic() - started < 1
        assert len(requests) == 1
        assert complete(companion, model, budget=0) is None
        assert len(requests) == 1


def wait_for(condition, limit=3):
    deadline = time.monotonic() + limit
    while time.monotonic() < deadline:
        if value := condition():
            return value
        time.sleep(0.005)
    raise AssertionError("timed out")


@contextlib.contextmanager
def running_worker(pc, companion):
    worker = companion.RewriteWorker(LocalPc(pc), model_at(companion))
    stop = threading.Event()
    thread = threading.Thread(target=worker.run, args=(stop,))
    thread.start()
    try:
        yield
    finally:
        stop.set()
        thread.join(2)
        assert not thread.is_alive()


def test_parallel_jobs_and_cancel_running_socket(lane, companion, fake_model):
    api, pc, _, _ = lane
    hold = threading.Event()
    poll(pc)
    with fake_model(hold=hold) as requests, running_worker(pc, companion):
        for ident in range(1, 6):
            assert enqueue(api, ident)["state"] == "queued"
        wait_for(lambda: len(requests) == 4)
        assert action(api, "read", 5)["state"] == "queued"
        assert action(api, "cancel")["state"] == "cancelled"
        wait_for(lambda: len(requests) == 5)
        hold.set()
        wait_for(lambda: action(api, "read", 5)["state"] == "done")
        assert action(api, "read")["state"] == "cancelled"


def test_model_failure_reaches_private_read(lane, companion, fake_model):
    api, pc, _, _ = lane
    poll(pc)
    with fake_model(status=503) as requests, running_worker(pc, companion):
        assert enqueue(api)["state"] == "queued"
        wait_for(lambda: action(api, "read")["state"] == "failed")
        assert enqueue(api)["state"] == "failed"
        assert len(requests) == 1


@pytest.mark.parametrize(("delivery_error", "model_status"), [("reset", 200), ("server", 503)])
def test_retry_delivers_same_result_without_repeating_model(lane, companion, fake_model, monkeypatch,
                                                         delivery_error, model_status):
    api, pc, _, _ = lane
    send = LocalPc.send
    posts = []

    def fail_first_post(self, method, target, body=b""):
        if target == proto.REWRITE_RESULT:
            posts.append(body)
            if len(posts) == 1:
                if delivery_error == "reset":
                    raise ConnectionResetError
                return 503, {"error": "state"}
        return send(self, method, target, body)

    monkeypatch.setattr(LocalPc, "send", fail_first_post)
    poll(pc)
    with fake_model(status=model_status) as requests, running_worker(pc, companion):
        assert enqueue(api)["state"] == "queued"
        state = "done" if model_status == 200 else "failed"
        result = wait_for(lambda: (reply := action(api, "read"))["state"] == state and reply)
        assert result.get("result") == (RESULT if state == "done" else None)
    assert len(requests) == 1
    assert len(posts) == 2 and posts[0] == posts[1]


@pytest.mark.parametrize("end", ["cancelled", "expired", "rejected"])
def test_result_delivery_stops_at_lease_boundary(lane, companion, fake_model, monkeypatch, end):
    api, pc, clock, _ = lane
    send = LocalPc.send
    posts = []
    cancel_seen = threading.Event()
    lease_released = threading.Event()

    def fail_post(self, method, target, body=b""):
        if target == proto.REWRITE_RESULT:
            posts.append(self.request_limit)
            if end == "cancelled" and len(posts) == 1:
                assert action(api, "cancel")["state"] == "cancelled"
                assert cancel_seen.wait(2)
            if end == "rejected":
                return 404, {"error": "lease"}
            raise ConnectionResetError
        reply = send(self, method, target, body)
        if target.startswith(proto.REWRITE_WORK):
            if reply[1]["cancel"]:
                cancel_seen.set()
            if posts and target == proto.REWRITE_WORK:
                lease_released.set()
        return reply

    monkeypatch.setattr(LocalPc, "send", fail_post)
    poll(pc)
    enqueue(api)
    if end == "expired":
        clock.advance(7.5)
    with fake_model() as requests, running_worker(pc, companion):
        assert lease_released.wait(3)
        if end == "expired":
            assert all(0 < limit <= 0.5 for limit in posts)
            clock.advance(0.5)
        else:
            assert len(posts) == 1
        assert action(api, "read")["state"] == ("running" if end == "rejected" else end)
    assert len(requests) == 1


def test_fake_model_round_trip_latency(lane, companion, fake_model):
    api, pc, _, _ = lane
    pc.link._clock = time.monotonic
    poll(pc)
    timings = []
    with fake_model() as requests, running_worker(pc, companion):
        for ident in range(1, 25):
            started = time.monotonic()
            assert enqueue(api, ident)["state"] == "queued"
            result = wait_for(lambda ident=ident: action(api, "read", ident).get("result"))
            timings.append((time.monotonic() - started) * 1000)
            assert result == RESULT
    assert len(requests) == len(timings)
    p95 = sorted(timings)[math.ceil(0.95 * len(timings)) - 1]
    print(f"fake model rewrite round trip, n={len(timings)}: p50={statistics.median(timings):.1f} ms, p95={p95:.1f} ms")
