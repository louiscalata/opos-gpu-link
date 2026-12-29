"""Unusual model-server replies and recovery after a model server fails."""
import contextlib
import http.client
import io
import json
import os
import threading
import unittest
from unittest.mock import patch

import gpu_link_validate as validate
import gpu_link_worker as worker
import opos_gpu_link as link

URL = "http://127.0.0.1:18099/v1/chat/completions"
JOB = {"question": "hi", "partial": ""}


class Replies:
    """A model server that answers each request with the next list of stream lines."""

    def __init__(self, *turns):
        self.turns = iter(turns)

    @contextlib.contextmanager
    def stream(self, *_args, **_kwargs):
        yield io.BytesIO(b"".join(next(self.turns)))


def event(value) -> bytes:
    return b"data: " + json.dumps(value).encode() + b"\n"


class StreamReplies(unittest.TestCase):
    def setUp(self):
        unguarded = patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0"})
        unguarded.start()
        self.addCleanup(unguarded.stop)

    def read(self, backend, **options):
        source = worker.ServerSource(dict(JOB), URL, "m", backend=backend, **options)
        source.worker.join(5)
        return source.snapshot()

    def test_token_counts_of_scheduled_turns_add_up(self):
        def turn(text, finish, tokens):
            return [event({"choices": [{"delta": {"content": text}, "finish_reason": finish}]}),
                    event({"choices": [], "usage": {"completion_tokens": tokens}}), b"data: [DONE]\n"]

        backend = Replies(turn("part1 ", "length", 64), turn("part2", "stop", 4))
        _, done, _, tokens, error = self.read(backend, scheduler=worker.ModelTurnQueue(), phone="p1")
        self.assertTrue(done)
        self.assertFalse(error)
        self.assertEqual(tokens, 68)

    def test_null_choices_and_null_delta_are_read_as_empty(self):
        backend = Replies([event({"choices": [{"delta": {"content": "hello"}}]}),
                           event({"choices": [{"delta": None, "finish_reason": "stop"}]}),
                           event({"choices": None, "usage": {"completion_tokens": 1}}), b"data: [DONE]\n"])
        data, done, _, tokens, error = self.read(backend)
        self.assertEqual((data, done, tokens, error), (b"hello", True, 1, False))

    def test_a_connection_made_after_close_is_shut_down(self):
        attached, proceed, shut = threading.Event(), threading.Event(), threading.Event()

        class Wire:
            def shutdown(self, _how):
                shut.set()

        class Slow:
            @contextlib.contextmanager
            def stream(self, host, port, url, body, headers, stopped, attach_socket, timeout):
                attached.set()
                proceed.wait(5)
                attach_socket(Wire())
                yield io.BytesIO(b"")

        source = worker.ServerSource(dict(JOB), URL, "m", backend=Slow())
        self.assertTrue(attached.wait(5))
        source.close()
        proceed.set()
        source.worker.join(5)
        self.assertTrue(shut.is_set())

    def test_null_content_with_reasoning_is_a_reasoning_only_answer(self):
        payload = json.dumps({"choices": [{"message": {"content": None, "reasoning_content": "thinking"},
                                           "finish_reason": "length"}],
                              "usage": {"completion_tokens": 16}}).encode()

        class Opener:
            def open(self, _request, timeout):
                return contextlib.closing(io.BytesIO(payload))

        with patch.object(validate, "build_opener", return_value=Opener()):
            result = validate.request_answer(URL, "m", {"text": "hi", "max_tokens": 16}, "", None, 5.0)
        self.assertEqual((result["answer"], result["reasoning_only"]), ("", True))

    def test_control_characters_and_lone_surrogates_are_replaced(self):
        cleaned = validate._safe("ok\x9b2J\ud800end")
        self.assertEqual(cleaned, "ok?2J?end")

    def test_port_zero_and_empty_credentials_are_refused(self):
        for server in ("http://127.0.0.1:0", "http://:@127.0.0.1:18099"):
            with self.subTest(server=server), self.assertRaises(ValueError):
                validate.completion_url(server)


class Recovery(unittest.TestCase):
    def test_a_socket_timeout_during_preflight_can_be_retried(self):
        class Connection:
            def __init__(self, *_args, **_kwargs):
                self.sock = None

            def connect(self):
                self.sock = type("Sock", (), {"settimeout": lambda *_: None, "shutdown": lambda *_: None,
                                              "close": lambda *_: None})()

            def request(self, *_args, **_kwargs):
                pass

            def getresponse(self):
                raise TimeoutError("read timed out")

            def close(self):
                pass

        with patch.object(http.client, "HTTPConnection", Connection):
            ready = link.model_server_preflight(URL, "m", first_event_timeout=10, retry_on_timeout=True)
        self.assertIsNone(ready)

    def runtime(self, on_failure):
        class Plan:
            state = "down"

            def status(self, _lane, _question=None):
                return self.state

            def refuses(self, _lane, _question):
                return False

        class Runtime:
            stopping = threading.Event()
            pending = set()
            crashes = {}
            servers = ()
            model_backend = link.LLAMACPP
            fallback_plan = Plan()
            reasons = []

            def resolve_start_failure(self, _lane):
                pass

            def record_failure(self, _lane, _job, reason):
                self.reasons.append(reason)
                return on_failure(self)

        return Runtime()

    @staticmethod
    def failing_source():
        return type("Failing", (), {"error_code": "server", "close": lambda self: None,
                                    "snapshot": lambda self: (b"", True, "stop", None, True)})()

    def test_a_failed_server_ends_with_a_model_start_error(self):
        source = link.RuntimeSource(self.failing_source, self.runtime(lambda _: "server_failed"), "m", dict(JOB))
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(source.error_code, "model_start")

    def test_the_attempt_after_a_model_swap_records_its_own_failure(self):
        def swap_once(runtime):
            if len(runtime.reasons) > 1:
                return "server_failed"
            runtime.fallback_plan.state = "ready"
            return "swapping"

        runtime = self.runtime(swap_once)
        source = link.RuntimeSource(self.failing_source, runtime, "m", dict(JOB))
        self.assertFalse(source.snapshot()[-1])
        self.assertTrue(source.snapshot()[-1])
        self.assertEqual(runtime.reasons, ["model_start", "stream_error"])

    def test_a_new_pairing_wait_forgets_the_previous_final_check(self):
        companion = object.__new__(link.Companion)
        companion.headless, companion.running = True, False
        companion.detached_polls, companion.detached_polls_at_final_check = 2, 1
        companion.status = link.ConsoleStatus()
        computer = link.PC("127.0.0.1:18099", b"\x01" * 32, "computer")
        self.assertFalse(companion.wait_for_phone_allow(computer, deadline=10.0))
        self.assertIsNone(companion.detached_polls_at_final_check)


if __name__ == "__main__":
    unittest.main()
