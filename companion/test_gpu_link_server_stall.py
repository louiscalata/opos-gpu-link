# SPDX-License-Identifier: Apache-2.0
"""A model server that stalls or crashes mid-answer pauses the answer and resumes it, not fails it."""
from __future__ import annotations

import json
import threading
import unittest
from unittest.mock import patch
from urllib.parse import urlsplit

import gpu_link_worker as worker
import opos_gpu_link as link

FIRST = "Section 1: reproduce the failing test locally. "
REST = "Section 2: read the auth logs. Section 3: fix the token clock."


class Phone:
    """Just enough of the phone service: a lease-less status twice pauses; a paused answer is re-offered."""

    def __init__(self):
        self.state, self.text, self.lease, self.misses = "waiting", "", None, 0
        self.leases, self.errors, self.status_states, self.offers = 0, [], [], []
        self.epoch = b"epoch"

    def status(self, lease=None, tokens=None, tps=None, error=None, state=None):
        self.status_states.append(state)
        if error is not None:
            if lease == self.lease:
                self.state, self.lease = "failed", None
                self.errors.append(error)
            return 200, {"cancel": None}
        if self.lease is not None and lease != self.lease:
            self.misses += 1
            if self.misses >= 2:
                self.state, self.lease, self.misses = "paused", None, 0
        return 200, {"cancel": None}

    def send(self, method, target, raw=b""):
        if method == "GET":
            if self.state not in ("waiting", "paused", "answering") or self.state == "answering" and self.lease:
                return 204, {}
            self.leases += 1
            self.lease = f"{self.leases:032x}"
            self.state, self.misses = "answering", 0
            self.offers.append(self.text)
            return 200, {"lease": self.lease, "partial": self.text, "question": "Debug a failing auth test",
                         "model_id": "lead"}
        body = worker.proto.loads(raw, worker.proto.TEXT_BODY_LIMIT)
        if target != f"/v1/runs/{self.lease}/text":
            return 404, {"error": "lease"}
        self.text += body["text"]
        if body["done"]:
            self.state, self.lease = "done", None
        return 200, {"acked": len(self.text.encode())}


class Source:
    def __init__(self, data, error, done=True):
        self.data, self.error, self.done = data.encode(), error, done
        self.error_code = "server"

    def snapshot(self):
        return self.data, self.done, "stop", None, self.error

    def close(self):
        pass


def drive(reactor, clock, until, limit=400):
    for _ in range(limit):
        if until():
            return True
        reactor.step()
        clock[0] += 0.25
    return until()


class ServerStallTests(unittest.TestCase):
    def setUp(self):
        self.clock = [0.0]
        self.phone = Phone()
        self.ready = [False]
        self.jobs = []

        def factory(job):
            self.jobs.append(job)
            if len(self.jobs) == 1:
                return Source(FIRST, error=False, done=False)  # streams, then the server stalls
            return Source(job["partial"] + REST, error=False)

        self.reactor = worker.AnswerWorker(self.phone, factory, rate=4, emit=lambda _line: None,
                                           clock=lambda: self.clock[0], give_up_after=30,
                                           server_ready=lambda: self.ready[0])

    def test_managed_idle_worker_reports_loading_and_does_not_claim_work(self):
        self.reactor.gate_idle_work = True
        self.reactor.step()
        self.assertEqual(self.phone.status_states, ["loading"])
        self.assertEqual(self.phone.leases, 0)
        self.ready[0] = True
        self.clock[0] += 1
        self.reactor.step()
        self.assertIsNone(self.phone.status_states[-1])
        self.assertEqual(self.phone.leases, 1)

    def test_terminal_owned_crash_marks_phone_error_without_holding(self):
        job = {"lease": "crashed-lease", "question": "A question", "partial": ""}
        self.phone.state, self.phone.lease = "answering", job["lease"]
        source = Source("partial", error=True)
        source.terminal_crash = True
        self.reactor.job, self.reactor.source = job, source
        self.reactor._status()
        self.assertEqual(self.phone.state, "failed")
        self.assertEqual(self.phone.errors, ["server"])
        self.assertIsNone(self.reactor.holding_since)

        other = Phone()
        other.state, other.lease = "answering", job["lease"]
        resumable = worker.AnswerWorker(other, lambda _job: Source("", error=False), emit=lambda _line: None)
        resumable.job, resumable.source = job, Source("partial", error=True)
        resumable._status()
        self.assertEqual(other.errors, [])
        self.assertIsNotNone(resumable.holding_since)

    def test_stall_pauses_then_resumes_from_the_acknowledged_text(self):
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.text == FIRST))
        self.reactor.source.error = True  # the stream times out: the server stopped answering
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.state == "paused"))
        self.assertEqual(self.phone.errors, [])
        self.assertIn("loading", self.phone.status_states)  # the phone sees the MacBook warming, not failed
        self.clock[0] += 30
        drive(self.reactor, self.clock, lambda: False, limit=20)
        self.assertEqual(self.phone.state, "paused")  # never asked again while the server is down
        self.assertEqual(len(self.jobs), 1)
        self.ready[0] = True
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.state == "done"))
        self.assertEqual(self.phone.offers, ["", FIRST])
        self.assertEqual(self.jobs[1]["partial"], FIRST)
        self.assertEqual(self.phone.text, FIRST + REST)
        self.assertEqual(self.phone.errors, [])
        self.assertIsNone(self.reactor.recovery)

    def test_a_managed_server_that_never_answers_retries_held_work_after_the_hold_limit(self):
        self.reactor.gate_idle_work = True
        self.ready[0] = True
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.text == FIRST))
        self.ready[0] = False
        self.reactor.source.error = True
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.state == "paused"))
        self.clock[0] += worker.RECOVERY_MAX_HOLD
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.state == "done"))
        self.assertEqual(self.phone.errors, [])

    def test_idle_status_is_not_ready_when_server_probe_fails_and_is_not_repeated(self):
        messages, statuses, ready = [], [], [False]
        self.phone.status = lambda *args, **kwargs: (statuses.append(kwargs.get("state")) or (200, {"cancel": None}))
        reactor = worker.AnswerWorker(self.phone, lambda _job: None, emit=messages.append,
                                      clock=lambda: self.clock[0], server_ready=lambda: ready[0])
        reactor._status()
        self.clock[0] += 1
        reactor._status()
        ready[0] = True
        self.clock[0] += 1
        reactor._status()
        self.clock[0] += 1
        reactor._status()
        self.assertEqual(messages.count("Status ready"), 1)
        self.assertEqual(messages.count("Status unavailable"), 1)

    def test_repeated_failures_without_progress_end_in_the_error(self):
        def failing(job):
            self.jobs.append(job)
            return Source(job["partial"], error=True)

        self.reactor.source_factory = failing
        self.ready[0] = True
        self.assertTrue(drive(self.reactor, self.clock, lambda: self.phone.state == "failed", limit=2000))
        self.assertEqual(self.phone.errors, ["server"])
        self.assertEqual(len(self.jobs), worker.RECOVERY_TRIES + 1)

    def test_garbled_and_model_errors_still_fail_at_once(self):
        for code in ("garbled", "model", "fallback_failed", "model_start"):
            phone = Phone()

            def factory(job, code=code):
                source = Source(job["partial"], error=True)
                source.error_code = code
                return source

            clock = [0.0]
            reactor = worker.AnswerWorker(phone, factory, emit=lambda _line: None, clock=lambda: clock[0],
                                          server_ready=lambda: True)
            self.assertTrue(drive(reactor, clock, lambda: phone.state == "failed"), code)
            self.assertEqual(phone.errors, [code])
            self.assertEqual(phone.leases, 1, code)
            self.assertNotIn("loading", phone.status_states, code)

    def test_garbled_prefix_drains_when_lane_has_a_different_error(self):
        prefix = "safe text " * 70
        for code in ("fallback_failed", "model_start"):
            with self.subTest(code=code):
                phone, clock = Phone(), [0.0]

                def factory(job):
                    source = Source(prefix, error=True)
                    source.error_code = code
                    source.drain_garbled = True
                    return source

                reactor = worker.AnswerWorker(phone, factory, emit=lambda _line: None, clock=lambda: clock[0])
                self.assertTrue(drive(reactor, clock, lambda: phone.state == "failed"))
                self.assertEqual(phone.text, prefix)
                self.assertEqual(phone.errors, [code])
                self.assertEqual(phone.leases, 1)

    def test_garbled_prefix_survives_lost_ack_with_unicode(self):
        prefix = "Safe café 漢字. " * 60

        class LostAckPhone(Phone):
            def __init__(self):
                super().__init__()
                self.lost = False

            def hello(self):
                self.epoch = b"epoch"

            def send(self, method, target, raw=b""):
                if method == "POST" and not self.lost:
                    self.lost = True
                    super().send(method, target, raw)
                    raise ConnectionResetError("lost acknowledgement")
                if method == "POST" and self.lost:
                    body = worker.proto.loads(raw, worker.proto.TEXT_BODY_LIMIT)
                    if body["offset"] < len(self.text.encode()):
                        return 409, {"stored": len(self.text.encode())}
                return super().send(method, target, raw)

        phone = LostAckPhone()
        phone.state, phone.lease = "answering", "lease"
        source = Source(prefix, error=True)
        source.error_code, source.drain_garbled = "fallback_failed", True
        clock = [0.0]
        reactor = worker.AnswerWorker(phone, lambda _job: source, emit=lambda _line: None, clock=lambda: clock[0])
        reactor.job = {"lease": "lease", "partial": "", "question": "Q"}
        reactor.source = source
        reactor.step()
        self.assertIsNotNone(reactor.pending)
        self.assertEqual(phone.state, "answering")
        self.assertTrue(drive(reactor, clock, lambda: phone.state == "failed"))
        self.assertEqual(phone.text, prefix)
        self.assertEqual(phone.errors, ["fallback_failed"])

    def test_garbled_drain_transport_failure_has_a_bounded_retry_window(self):
        class OfflinePostPhone(Phone):
            def hello(self):
                self.epoch = b"epoch"

            def send(self, method, target, raw=b""):
                raise ConnectionResetError("offline")

        phone, clock = OfflinePostPhone(), [0.0]
        phone.state, phone.lease = "answering", "lease"
        source = Source("safe text", error=True)
        source.error_code, source.drain_garbled = "fallback_failed", True
        reactor = worker.AnswerWorker(phone, lambda _job: source, emit=lambda _line: None,
                                      clock=lambda: clock[0], give_up_after=3)
        reactor.job = {"lease": "lease", "partial": "", "question": "Q"}
        reactor.source = source
        with self.assertRaises(worker.GiveUpError):
            drive(reactor, clock, lambda: False, limit=80)

    def test_garbled_drain_discards_pending_post_when_phone_ends_lease(self):
        class EndedLeasePhone(Phone):
            def __init__(self, reason):
                super().__init__()
                self.reason = reason
                self.posts = 0

            def hello(self):
                self.epoch = b"epoch"

            def send(self, method, target, raw=b""):
                if method == "POST":
                    self.posts += 1
                    raise ConnectionResetError("offline")
                return 204, {}

            def status(self, lease=None, tokens=None, tps=None, error=None, state=None):
                if self.posts and lease == self.lease:
                    if self.reason == "expired":
                        return 404, {"error": "lease"}
                    return 200, {"cancel": lease}
                return super().status(lease, tokens, tps, error, state)

        for reason in ("expired", "cancelled"):
            with self.subTest(reason=reason):
                phone, clock = EndedLeasePhone(reason), [0.0]
                phone.state, phone.lease = "answering", "lease"
                source = Source("safe text", error=True)
                source.error_code, source.drain_garbled = "fallback_failed", True
                reactor = worker.AnswerWorker(phone, lambda _job: source, emit=lambda _line: None,
                                              clock=lambda: clock[0])
                reactor.job = {"lease": phone.lease, "partial": "", "question": "Q"}
                reactor.source = source
                reactor.step()
                self.assertIsNotNone(reactor.pending)
                clock[0] = reactor.retry_at
                reactor.step()
                self.assertIsNone(reactor.job)
                self.assertIsNone(reactor.pending)
                self.assertEqual(phone.posts, 1)
                self.assertEqual(phone.errors, [])


class HoldBookkeepingTests(unittest.TestCase):
    def test_rapid_phone_stops_keep_the_server_and_phone_session_warm(self):
        session = object()
        server = object()
        sources = []

        class RunningSource(Source):
            def __init__(self, data, error=False, done=False):
                super().__init__(data, error, done)
                self.close_count = 0

            def close(self):
                self.close_count += 1

        def factory(job):
            source = RunningSource(job["partial"], done=False)
            source.server = server
            sources.append(source)
            return source

        phone = Phone()
        phone.session = session
        cancelled = [None]

        def status(lease=None, *_args, **_kwargs):
            if cancelled[0] == lease:
                cancelled[0] = None
                phone.state, phone.lease = "waiting", None
                return 200, {"cancel": lease}
            return 200, {"cancel": None}

        phone.status = status
        clock = [0.0]
        reactor = worker.AnswerWorker(phone, factory, emit=lambda _line: None,
                                      clock=lambda: clock[0])
        reactor._work()
        for _ in range(5):
            cancelled[0] = reactor.job["lease"]
            reactor._status()
            self.assertIsNone(reactor.job)
            reactor._work()  # a Send immediately after Stop gets a fresh lease
            self.assertIsNotNone(reactor.job)
            clock[0] += 0.01

        self.assertEqual(len(sources), 6)
        self.assertTrue(all(source.server is server for source in sources))
        self.assertEqual([source.close_count for source in sources], [1] * 5 + [0])
        self.assertIs(phone.session, session)
        self.assertEqual(phone.errors, [])

    def test_slow_reader_join_does_not_turn_stop_into_a_stream_failure(self):
        source = worker.ServerSource.__new__(worker.ServerSource)
        source.stop = threading.Event()
        source.lock = threading.Lock()
        source.sock = None

        class SlowReader:
            def __init__(self):
                self.joined = None

            def join(self, timeout):
                self.joined = timeout

            def is_alive(self):
                return True

        source.worker = SlowReader()
        source.close()
        self.assertTrue(source.stop.is_set())
        self.assertEqual(source.worker.joined, 4)

    def test_slow_probe_is_spaced_from_its_end(self):
        clock, probes = [0.0], []

        def slow_probe():
            probes.append(clock[0])
            clock[0] += 1.5  # a hung server times the probe out
            return False

        reactor = worker.AnswerWorker(
            Phone(), lambda job: self.fail("unexpected work"), emit=lambda _line: None,
            clock=lambda: clock[0], server_ready=slow_probe,
        )
        reactor.holding_since = 0.0
        clock[0] = worker.RECOVERY_MIN_HOLD
        for _ in range(60):
            reactor._recovered()
            clock[0] += 0.1
        gaps = [b - a for a, b in zip(probes, probes[1:], strict=False)]
        self.assertTrue(gaps and all(gap >= 2.5 - 1e-9 for gap in gaps), gaps)

    def test_cancel_or_a_new_run_resets_the_budget(self):
        reactor = worker.AnswerWorker(Phone(), lambda job: Source(job["partial"], error=False, done=False),
                                      emit=lambda _line: None, clock=lambda: 0.0)
        reactor.recovery = ("Q", worker.RECOVERY_TRIES, 50)
        reactor.pc.send = lambda *_args: (200, {"lease": "1" * 32, "partial": "", "question": "Q"})
        reactor._work()
        self.assertIsNone(reactor.recovery)
        reactor.recovery = ("Q", 2, 0)
        reactor.pc.status = lambda *_args, **_kwargs: (200, {"cancel": reactor.job["lease"]})
        reactor._status()
        self.assertIsNone(reactor.recovery)

    def test_a_final_error_resets_the_budget(self):
        reactor = worker.AnswerWorker(
            Phone(), lambda job: self.fail("unexpected work"), emit=lambda _line: None,
            clock=lambda: 0.0,
        )
        reactor.job = {"lease": "2" * 32, "question": "Q", "partial": ""}
        failed = Source("", error=True)
        failed.error_code = "model"
        reactor.source, reactor.recovery = failed, ("Q", 1, 0)
        reactor._status()
        self.assertIsNone(reactor.recovery)


class ServerAnswersTests(unittest.TestCase):
    def fake(self, behaviour):
        class Response:
            def __init__(self, status):
                self.status = status

            def read(self, _n):
                return b""

        class Connection:
            made = []

            def __init__(self, *args, **_kwargs):
                self.args = args
                self.headers = None
                Connection.made.append(self)

            def request(self, *_args, headers=None, **_kwargs):
                self.headers = headers
                if behaviour == "hang":
                    raise TimeoutError("timed out")

            def getresponse(self):
                return Response(behaviour)

            def close(self):
                pass

        return Connection

    def test_health_probe(self):
        # Only a 2xx proves the model server: a 404 from an unrelated service on a busy
        # port must not hide the "Model port is busy" error.
        for behaviour, expected in ((200, True), (204, True), (404, False), (301, False),
                                    (503, False), ("hang", False)):
            with patch.object(link.http.client, "HTTPConnection", self.fake(behaviour)):
                self.assertEqual(link.model_server_answers("http://127.0.0.1:38400/v1/chat/completions"),
                                 expected, behaviour)

    def test_health_probe_keeps_https_and_sends_key_only_over_tls_or_loopback(self):
        plain, tls = self.fake(200), self.fake(200)
        with patch.dict(link.os.environ, {"OPOS_GPU_LINK_SERVER_KEY": "k" * 40}), \
                patch.object(link.http.client, "HTTPConnection", plain), \
                patch.object(link.http.client, "HTTPSConnection", tls):
            self.assertTrue(link.model_server_answers("https://127.0.0.1:38443/v1/chat/completions"))
            self.assertEqual(plain.made, [])
            self.assertEqual(len(tls.made), 1)
            self.assertEqual(tls.made[0].args[:2], ("127.0.0.1", 38443))
            self.assertEqual(tls.made[0].headers, {"Authorization": "Bearer " + "k" * 40})
            self.assertTrue(link.model_server_answers("https://localhost/v1/chat/completions"))
            self.assertEqual(tls.made[1].args[:2], ("127.0.0.1", 443))
            self.assertTrue(link.model_server_answers("http://127.0.0.1:38400/v1/chat/completions"))
            self.assertEqual(plain.made[0].headers, {"Authorization": "Bearer " + "k" * 40})
            # Plain HTTP to a host that is not loopback never carries the key, even if
            # endpoint() ever let one through; today endpoint() refuses it before any socket.
            with patch.object(link, "endpoint", return_value=("192.0.2.7", 8080, urlsplit(
                    "http://192.0.2.7:8080/v1/chat/completions"))):
                self.assertTrue(link.model_server_answers("http://192.0.2.7:8080/v1/chat/completions"))
            self.assertEqual(plain.made[1].headers, {})
            self.assertFalse(link.model_server_answers("http://192.0.2.7:8080/v1/chat/completions"))
            self.assertEqual(len(plain.made), 2)



class ServerIdentifiedTests(unittest.TestCase):
    URL = "http://127.0.0.1:38400/v1/chat/completions"
    MODEL = "nemotron-bolt"
    LLAMA_HEALTH = (200, b'{"status":"ok"}')
    LISTED = (200, b'{"object":"list","data":[{"id":"nemotron-bolt","object":"model"}]}')

    def fake(self, replies):
        """A connection answering each path from replies: path -> (status, body) or "hang"."""
        class Response:
            def __init__(self, status, body):
                self.status, self.body = status, body

            def read(self, _n):
                return self.body

        class Connection:
            paths = []

            def __init__(self, *_args, **_kwargs):
                self.path = None

            def request(self, _method, path, headers=None):
                Connection.paths.append(path)
                self.path = path
                if replies.get(path) == "hang":
                    raise TimeoutError("timed out")

            def getresponse(self):
                status, body = replies.get(self.path, (404, b""))
                return Response(status, body)

            def close(self):
                pass

        return Connection

    def identified(self, replies, url=URL):
        fake = self.fake(replies)
        with patch.object(link.http.client, "HTTPConnection", fake):
            return link.model_server_identified(url, self.MODEL), fake.paths

    def test_expected_llama_server_is_identified(self):
        ok, paths = self.identified({"/health": self.LLAMA_HEALTH, "/v1/models": self.LISTED})
        self.assertTrue(ok)
        self.assertEqual(paths, ["/health", "/v1/models"])
        native = (200, b'{"models":[{"name":"nemotron-bolt","model":"nemotron-bolt"}],"data":[]}')
        self.assertTrue(self.identified({"/health": self.LLAMA_HEALTH, "/v1/models": native})[0])

    def test_a_2xx_from_another_server_is_not_proof(self):
        other_model = (200, b'{"data":[{"id":"some-other-model"}]}')
        cases = {
            "any 2xx health body": {"/health": (200, b"OK"), "/v1/models": self.LISTED},
            "health not ok": {"/health": (200, b'{"status":"loading"}'), "/v1/models": self.LISTED},
            "empty 204": {"/health": (204, b""), "/v1/models": self.LISTED},
            "another llama.cpp model": {"/health": self.LLAMA_HEALTH, "/v1/models": other_model},
            "no models route": {"/health": self.LLAMA_HEALTH},
            "models not json": {"/health": self.LLAMA_HEALTH, "/v1/models": (200, b"<html>")},
            "models hang": {"/health": self.LLAMA_HEALTH, "/v1/models": "hang"},
            "health 404": {"/health": (404, b'{"status":"ok"}'), "/v1/models": self.LISTED},
            "health hang": {"/health": "hang", "/v1/models": self.LISTED},
        }
        for name, replies in cases.items():
            with self.subTest(name):
                self.assertFalse(self.identified(replies)[0])

    def test_unparsable_bodies_fail_identity_instead_of_raising(self):
        # 32000 levels stay under the 64 KiB read cap but past Python's recursion limit.
        deep = (200, b"[" * 32000 + b"]" * 32000)
        cases = {
            "deep health": {"/health": deep, "/v1/models": self.LISTED},
            "deep models": {"/health": self.LLAMA_HEALTH, "/v1/models": deep},
            "models not utf-8": {"/health": self.LLAMA_HEALTH, "/v1/models": (200, b"\xff\xfe{")},
        }
        for name, replies in cases.items():
            with self.subTest(name):
                self.assertFalse(self.identified(replies)[0])
        # Whether a given depth overflows depends on the Python build (3.12+ bounds the C
        # stack, older ones use the recursion limit), so also force each parser failure.
        for error in (RecursionError("maximum recursion depth exceeded"), MemoryError(),
                      ValueError("bad"), TypeError("bad")):
            for path in ("/health", "/v1/models"):
                with self.subTest(error=type(error).__name__, path=path):
                    calls = []
                    real_loads = link.json.loads

                    def loads(body, path=path, error=error, calls=calls):
                        calls.append(body)
                        if len(calls) == (1 if path == "/health" else 2):
                            raise error
                        return real_loads(body)

                    with patch.object(link.json, "loads", side_effect=loads):
                        self.assertFalse(self.identified(
                            {"/health": self.LLAMA_HEALTH, "/v1/models": self.LISTED})[0])
                    self.assertEqual(len(calls), 1 if path == "/health" else 2)

    def test_listed_model_file_path_matches_by_basename_or_stem(self):
        # llama-server without --alias lists the model file path as its id.
        def listing(name):
            return (200, json.dumps({"data": [{"id": name}],
                                     "models": [{"name": name, "model": name}]}).encode())

        def identified(listed, model):
            fake = self.fake({"/health": self.LLAMA_HEALTH, "/v1/models": listed})
            with patch.object(link.http.client, "HTTPConnection", fake):
                return link.model_server_identified(self.URL, model)

        for listed, model in (("/models/Foo-Q4_K_M.gguf", "Foo-Q4_K_M"),
                              ("/models/foo-q4_k_m.GGUF", "Foo-Q4_K_M"),
                              ("C:\\models\\Foo-Q4_K_M.gguf", "Foo-Q4_K_M"),
                              ("/models/Foo-Q4_K_M.gguf", "/other/dir/Foo-Q4_K_M.gguf"),
                              ("Foo-Q4_K_M", "/models/Foo-Q4_K_M.gguf"),
                              ("/models/Foo-Q4_K_M.gguf", "Foo-Q4_K_M.gguf")):
            with self.subTest(listed=listed, model=model):
                self.assertTrue(identified(listing(listed), model))
        native = (200, b'{"models":[{"name":"/m/Foo-Q4_K_M.gguf"}],"data":[]}')
        self.assertTrue(identified(native, "Foo-Q4_K_M"))
        for listed, model in (("/models/Bar-Q4_K_M.gguf", "Foo-Q4_K_M"),
                              ("/models/Foo-Q8_0.gguf", "Foo-Q4_K_M"),
                              ("/models/Foo-Q4_K_M.gguf", "/models/Bar.gguf"),
                              ("/models/", "Foo-Q4_K_M"),
                              ("", "Foo-Q4_K_M")):
            with self.subTest(other=listed, model=model):
                self.assertFalse(identified(listing(listed), model))
        self.assertTrue(identified(self.LISTED, self.MODEL))  # the companion's own --alias

    def test_oversize_reply_fails_with_a_reason(self):
        big = b'{"data":[{"id":"nemotron-bolt"}],"pad":"' + b"x" * link.MODEL_REPLY_CAP + b'"}'
        for path, replies in (("/v1/models", {"/health": self.LLAMA_HEALTH, "/v1/models": (200, big)}),
                              ("/health", {"/health": (200, b'{"status":"ok","p":"' + big + b'"}'),
                                           "/v1/models": self.LISTED})):
            with self.subTest(path=path):
                notes = []
                with patch.object(link.http.client, "HTTPConnection", self.fake(replies)):
                    self.assertFalse(link.model_server_identified(self.URL, self.MODEL, notes=notes))
                self.assertEqual(notes, [f"Model server identity not checked: its {path} reply "
                                         "is over 64 KiB."])
        notes = []
        with patch.object(link.http.client, "HTTPConnection",
                          self.fake({"/health": self.LLAMA_HEALTH, "/v1/models": self.LISTED})):
            self.assertTrue(link.model_server_identified(self.URL, self.MODEL, notes=notes))
        self.assertEqual(notes, [])

    def test_unhealthy_server_is_not_asked_for_its_models(self):
        _, paths = self.identified({"/health": (503, b'{"status":"loading"}')})
        self.assertEqual(paths, ["/health"])

    def test_models_route_sits_beside_the_chat_route(self):
        self.assertEqual(link.models_path("/v1/chat/completions"), "/v1/models")
        self.assertEqual(link.models_path("/proxy/v1/chat/completions"), "/proxy/v1/models")
        self.assertEqual(link.models_path("/completion"), "/v1/models")
        _, paths = self.identified({"/health": self.LLAMA_HEALTH},
                                   url="http://127.0.0.1:38400/proxy/v1/chat/completions")
        self.assertEqual(paths, ["/health", "/proxy/v1/models"])

    def test_rejected_endpoint_makes_no_request(self):
        self.assertEqual(self.identified({}, url="http://192.0.2.7:8080/v1/chat/completions"),
                         (False, []))


if __name__ == "__main__":
    unittest.main()
