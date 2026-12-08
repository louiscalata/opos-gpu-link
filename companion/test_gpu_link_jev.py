import io
import json
import logging
import os
import ssl
import threading
import unittest
from contextlib import redirect_stderr, redirect_stdout
from email.message import Message
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from urllib.error import URLError
from urllib.request import HTTPSHandler, build_opener
from urllib.response import addinfourl

from companion import gpu_link_jev as jev

FAKE_KEY = "test-only-fake-jev-key"


def noul(value):
    return {"type": "noul", "noul": value}


def pre_answers(plan="direct", risk=0.5):
    return {
        "p_loop_risk": noul(risk),
        "p_plan": {"type": "choice", "choice": plan, "probabilities": {"direct": 0.8, "reason": 0.2}},
    }


def post_answers(correct=0.8, repetitive=0.1):
    return {"a_correct": noul(correct), "a_repetitive": noul(repetitive)}


def reply(answers, model="jev-1.14.0"):
    return 200, json.dumps({"model": model, "answers": answers}).encode()


class FakeTransport:
    def __init__(self, *replies):
        self.replies = iter(replies)
        self.calls = []

    def __call__(self, request, timeout):
        self.calls.append((request, timeout))
        response = next(self.replies)
        if isinstance(response, Exception):
            raise response
        return response


class ClientTests(unittest.TestCase):
    def setUp(self):
        key = patch.dict(os.environ, {"OPOS_JEV_KEY": FAKE_KEY})
        opener = patch.object(jev, "build_opener", side_effect=AssertionError("unexpected real transport"))
        for patcher in (key, opener):
            patcher.start()
            self.addCleanup(patcher.stop)

    def check_pre(self, transport, **kwargs):
        return jev.call({"question": "What is 2 + 2?", "today": "2026-12-08"}, jev.pre_questions(), transport, **kwargs)

    def test_exact_pre_and_post_requests(self):
        pre_state = {"question": "What is 2 + 2?", "today": "2026-12-08"}
        post_state = {"question": "What is 2 + 2?", "answer": "4", "model": "local-model"}
        transport = FakeTransport(reply(pre_answers()), reply(post_answers()))
        self.assertIsInstance(self.check_pre(transport), jev.Checked)
        self.assertIsInstance(jev.call(post_state, jev.post_questions(), transport), jev.Checked)

        pre_request, timeout = transport.calls[0]
        post_request, _ = transport.calls[1]
        for request, state, questions, keys in (
            (pre_request, pre_state, jev.pre_questions(), {"p_loop_risk", "p_plan"}),
            (post_request, post_state, jev.post_questions(), {"a_correct", "a_repetitive"}),
        ):
            self.assertEqual(request.full_url, "https://api.typesafe.ai/v1/systemone")
            self.assertEqual(request.get_method(), "POST")
            self.assertEqual(request.get_header("Authorization"), f"Bearer {FAKE_KEY}")
            self.assertEqual(request.get_header("Content-type"), "application/json")
            self.assertEqual(json.loads(request.data), {"model": "jev-1.14.0", "state": state, "questions": questions})
            self.assertEqual(json.loads(request.data)["questions"].keys(), keys)
            self.assertNotIn(FAKE_KEY, request.data.decode())
        self.assertGreater(timeout, 0)
        self.assertLessEqual(timeout, 10)

    def test_no_key_never_calls_transport(self):
        transport = FakeTransport()
        with TemporaryDirectory() as directory, patch.object(Path, "home", return_value=Path(directory)):
            del os.environ["OPOS_JEV_KEY"]
            self.assertEqual(self.check_pre(transport), jev.Unchecked("nokey"))
        self.assertEqual(transport.calls, [])

    def test_key_file_permissions_and_value(self):
        with TemporaryDirectory() as directory, patch.object(Path, "home", return_value=Path(directory)):
            del os.environ["OPOS_JEV_KEY"]
            path = Path(directory) / ".config" / "opos-gpu-link" / "jev-key"
            path.parent.mkdir(parents=True)
            path.write_text(FAKE_KEY + "\n", encoding="utf-8")
            path.chmod(0o644)
            self.assertEqual(jev.load_key(), jev.Unchecked("nokey"))
            path.chmod(0o600)
            transport = FakeTransport(reply(pre_answers()))
            self.assertIsInstance(self.check_pre(transport), jev.Checked)
            self.assertEqual(transport.calls[0][0].get_header("Authorization"), f"Bearer {FAKE_KEY}")

    def test_transport_failures(self):
        for error, reason in (
            (TimeoutError(), "slow"),
            (URLError(TimeoutError()), "slow"),
            (URLError(ConnectionError()), "offline"),
            (URLError(ssl.SSLCertVerificationError()), "error"),
        ):
            with self.subTest(error=error, reason=reason):
                transport = FakeTransport(error)
                self.assertEqual(self.check_pre(transport), jev.Unchecked(reason))
                self.assertEqual(len(transport.calls), 1)

    def test_retry_only_once_on_429_or_529(self):
        for status in (429, 529):
            with self.subTest(status=status):
                transport = FakeTransport((status, b"busy"), reply(pre_answers()))
                self.assertIsInstance(self.check_pre(transport), jev.Checked)
                self.assertEqual(len(transport.calls), 2)
                self.assertLessEqual(transport.calls[1][1], transport.calls[0][1])
        transport = FakeTransport((429, b"busy"), (529, b"busy"), reply(pre_answers()))
        self.assertEqual(self.check_pre(transport), jev.Unchecked("error"))
        self.assertEqual(len(transport.calls), 2)

    def test_other_http_failures_are_not_retried(self):
        for status in (302, 500, 503):
            with self.subTest(status=status):
                transport = FakeTransport((status, b"error"), reply(pre_answers()))
                self.assertEqual(self.check_pre(transport), jev.Unchecked("error"))
                self.assertEqual(len(transport.calls), 1)

    def test_default_transport_refuses_redirect(self):
        requests = []

        class FakeHTTPSHandler(HTTPSHandler):
            def https_open(self, request):
                requests.append(request.full_url)
                headers = Message()
                headers["Location"] = "https://example.invalid/redirect"
                response = addinfourl(io.BytesIO(b""), headers, request.full_url, 302)
                response.msg = "Found"
                return response

        with (
            patch.object(jev, "HTTPSHandler", side_effect=FakeHTTPSHandler) as https_handler,
            patch.object(jev, "build_opener", wraps=build_opener),
        ):
            self.assertEqual(jev.call({}, jev.pre_questions()), jev.Unchecked("error"))
        tls = https_handler.call_args.kwargs["context"]
        self.assertTrue(tls.check_hostname)
        self.assertEqual(tls.verify_mode, ssl.CERT_REQUIRED)
        self.assertEqual(requests, [jev.ENDPOINT])

    def test_bad_model_or_answers_are_rejected(self):
        for response in (
            reply(pre_answers(), model="jev-latest"),
            reply({**pre_answers(), "extra": noul(0.4)}),
            reply({"p_loop_risk": noul(0.4)}),
            reply({**pre_answers(), "p_loop_risk": noul(True)}),
            reply({**pre_answers(), "p_loop_risk": noul(1.1)}),
            reply({**pre_answers(), "p_loop_risk": noul(float("nan"))}),
            reply(pre_answers(plan="invalid")),
            (200, b"not JSON"),
        ):
            with self.subTest(response=response):
                transport = FakeTransport(response)
                self.assertEqual(self.check_pre(transport), jev.Unchecked("error"))
                self.assertEqual(len(transport.calls), 1)

    def test_already_stopped_does_not_load_key_or_send_request(self):
        stop = threading.Event()
        stop.set()
        transport = FakeTransport()
        with patch.object(jev, "load_key") as load_key:
            self.assertEqual(self.check_pre(transport, stop=stop), jev.Unchecked("stopped"))
        load_key.assert_not_called()
        self.assertEqual(transport.calls, [])

    def test_stop_drops_late_verdict_and_prevents_retry(self):
        for response in (reply(pre_answers()), (429, b"busy")):
            with self.subTest(response=response):
                stop = threading.Event()
                transport = FakeTransport(response)

                def stop_during_exchange(request, timeout, stop=stop, transport=transport):
                    stop.set()
                    return transport(request, timeout)

                self.assertEqual(self.check_pre(stop_during_exchange, stop=stop), jev.Unchecked("stopped"))
                self.assertEqual(len(transport.calls), 1)

    def test_key_is_absent_from_results_and_logs(self):
        answers = pre_answers()
        answers["p_plan"]["explanation"] = FAKE_KEY
        transport = FakeTransport(reply(answers), RuntimeError(FAKE_KEY), reply(answers, model=FAKE_KEY))
        logs = io.StringIO()
        handler = logging.StreamHandler(logs)
        root = logging.getLogger()
        root.addHandler(handler)
        self.addCleanup(root.removeHandler, handler)
        with redirect_stdout(logs), redirect_stderr(logs):
            results = [jev.load_key(), *(self.check_pre(transport) for _ in range(3))]
        for result in results:
            self.assertNotIn(FAKE_KEY, repr(result))
            self.assertNotIn(FAKE_KEY, str(result))
        self.assertNotIn(FAKE_KEY, logs.getvalue())


class DecisionTests(unittest.TestCase):
    def test_flag_boundaries_and_repetition_score(self):
        self.assertTrue(jev.is_flagged(0.29, 0.0))
        self.assertFalse(jev.is_flagged(0.30, 0.0))
        self.assertTrue(jev.is_flagged(1.0, 0.5))
        self.assertEqual(jev.score_post(0.75, 0.5), -0.25)
        self.assertEqual(jev.score_post(0.75, 0.49), 0.75)

    def test_choose_keeps_ties_and_prefers_higher_score(self):
        original = jev.Checked(post_answers(0.6, 0.1))
        self.assertIs(jev.choose(original, jev.Checked(post_answers(0.6, 0.2))), original)
        better = jev.Checked(post_answers(0.7, 0.1))
        self.assertIs(jev.choose(original, better), better)
        self.assertIs(jev.choose(original, jev.Checked(post_answers(0.9, 0.5))), original)
        self.assertIs(jev.choose(original, jev.Unchecked("slow")), original)

    def test_plan_caps_and_loop_boundary(self):
        self.assertEqual(jev.plan_from_pre(jev.Checked(pre_answers("direct", 0.49))), jev.Plan(1024, False))
        self.assertEqual(jev.plan_from_pre(jev.Checked(pre_answers("reason", 0.5))), jev.Plan(4096, True))

    def test_budget_caps_timeout_and_only_counts_check_time(self):
        transport = FakeTransport(reply(pre_answers()))

        def exchange(request, timeout):
            current[0] += 3
            return transport(request, timeout)

        current = [100.0]
        with (
            patch.dict(os.environ, {"OPOS_JEV_KEY": FAKE_KEY}),
            patch.object(jev.time, "monotonic", side_effect=lambda: current[0]),
        ):
            budget = jev.Budget(seconds=3, clock=jev.time.monotonic)
            self.assertEqual(jev.Budget().remaining, 45)
            current[0] += 60
            self.assertEqual(budget.call({}, jev.pre_questions(), exchange), jev.Unchecked("slow"))
            self.assertEqual(budget.remaining, 0)
            self.assertEqual(budget.call({}, jev.pre_questions(), exchange), jev.Unchecked("slow"))
        self.assertEqual(len(transport.calls), 1)
        self.assertEqual(transport.calls[0][1], 3)

    def test_cli_prints_probabilities_decisions_and_timing(self):
        real_call = jev.call
        for repetitive, decision in ((0.1, "warn that the answer may be wrong"), (0.5, "retry once for repetition")):
            with self.subTest(repetitive=repetitive), TemporaryDirectory() as directory:
                question = Path(directory) / "question.txt"
                answer = Path(directory) / "answer.txt"
                question.write_text("What is 2 + 2?", encoding="utf-8")
                answer.write_text("5", encoding="utf-8")
                output = io.StringIO()
                transport = FakeTransport(reply(pre_answers()), reply(post_answers(0.29, repetitive)))

                def fake_call(state, questions, _, timeout, stop, transport=transport):
                    return real_call(state, questions, transport, timeout, stop)

                with (
                    patch.dict(os.environ, {"OPOS_JEV_KEY": FAKE_KEY}),
                    patch.object(jev, "call", side_effect=fake_call),
                    redirect_stdout(output),
                ):
                    jev.main(["--question", str(question), "--answer", str(answer)])
                report = output.getvalue()
                self.assertRegex(report, r'pre: .*"p_loop_risk".* in \d+\.\d{3} s')
                self.assertRegex(report, r'post: .*"a_correct".* in \d+\.\d{3} s')
                self.assertIn("1024 tokens, safe sampling on", report)
                self.assertIn(decision, report)


if __name__ == "__main__":
    unittest.main()
