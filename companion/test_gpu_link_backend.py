"""Behavior shared by local model-server adapters."""
import http.client
import importlib
import json
import os
import plistlib
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest.mock import patch
from urllib.parse import urlsplit

import gpu_link_autosetup as setup
import gpu_link_login_agent as login
import opos_gpu_link as link
from gpu_link_backend import LLAMACPP, MLX
from gpu_link_worker import AnswerWorker, ServerSource
from test_gpu_link_server_stall import Phone

FAKE_SERVER = r'''
import argparse
import http.server
import json
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import time

parser = argparse.ArgumentParser()
parser.add_argument("--host")
parser.add_argument("--port", type=int)
parser.add_argument("--alias")
parser.add_argument("-m")
parser.add_argument("--model")
parser.add_argument("--api-key-file")
args, _ = parser.parse_known_args()
key = Path(args.api_key_file).read_text().strip() if args.api_key_file else None

model = args.alias if args.model is None else "default_model"
listed_model = args.alias if args.model is None else args.model

class Handler(http.server.BaseHTTPRequestHandler):
    warmups = 0

    def do_GET(self):
        if self.path == "/v1/models":
            body = {"data": [{"id": listed_model}]}
        elif self.path == "/warmups":
            body = {"count": Handler.warmups}
        elif self.path == "/health" and args.model is None:
            body = {"status": "ok"}
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps(body).encode())

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if (self.path != "/v1/chat/completions" or body["model"] != model
                or not body["stream"] or (key and self.headers.get("Authorization") != "Bearer " + key)):
            self.send_error(400)
            return
        if args.model is not None and {"cache_prompt", "id_slot", "reasoning_effort", "repeat_penalty"} & body.keys():
            self.send_error(400)
            return
        if args.model is not None and body["messages"][-1]["content"] == "Warm up.":
            if body.get("max_tokens") != 2:
                self.send_error(400)
                return
            Handler.warmups += 1
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        def event(delta, reason):
            value = {"model": model, "choices": [{"index": 0, "delta": delta, "finish_reason": reason}]}
            self.wfile.write(b"data: " + json.dumps(value).encode() + b"\n\n")

        event({"content": "Hello"}, None)
        if body["messages"][-1]["content"] == "stall":
            time.sleep(30)
        event({}, "stop")
        self.wfile.write(b"data: [DONE]\n\n")


http.server.ThreadingHTTPServer((args.host, args.port), Handler).serve_forever()
'''


class BackendContract:
    def launch(self, port):
        raise NotImplementedError

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        script = self.root / "server.py"
        script.write_text(FAKE_SERVER)
        self.script = script
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            self.port = listener.getsockname()[1]
        self.server = self.launch(self.port)
        self.addCleanup(self.backend.stop, self.server, quiet=True)

    def test_start_health_identity_and_stop(self):
        self.assertTrue(self.backend.ready(self.server, timeout=8))
        self.assertTrue(self.backend.health(self.port))
        url = self.backend.chat_url(self.server)
        listed = getattr(self, "listed_model", self.model)
        self.assertTrue(link.model_server_answers(url, backend=self.backend))
        self.assertTrue(link.model_server_identified(url, listed, backend=self.backend))
        self.assertFalse(link.model_server_identified(url, "different-model", backend=self.backend))
        with patch.dict(os.environ, self.environment):
            self.assertTrue(link.model_server_preflight(url, self.model, backend=self.backend))
        self.assertFalse(self.backend.ready(self.server, timeout=8, cancelled=lambda: True))
        self.assertEqual(self.backend.model_identity(self.server), self.model)
        self.assertTrue(self.backend.packaging_manifest(sys.platform, "").runtime)
        self.backend.stop(self.server, quiet=True)
        self.assertIsNotNone(self.server.process.poll())
        self.assertFalse(self.backend.health(self.port))
        self.assertFalse(self.backend.ready(self.server, timeout=8))

    def test_stream_cancel_and_stream_again(self):
        self.assertTrue(self.backend.ready(self.server, timeout=8))
        url = urlsplit(self.backend.chat_url(self.server))
        cancelled = threading.Event()
        sockets = []
        payload = {"model": self.model, "stream": True,
                   "messages": [{"role": "user", "content": "stall"}]}
        with self.backend.stream(url.hostname, url.port, url, payload, self.headers,
                                 cancelled.is_set, sockets.append, 2) as response:
            self.assertIn(b"Hello", response.readline())
            cancelled.set()
            sockets[-1].shutdown(socket.SHUT_RDWR)
            self.assertEqual(response.readline(), b"\n")
            self.assertEqual(response.readline(), b"")
        self.assertIsNone(sockets[-1])
        cancelled.clear()
        payload["messages"][-1]["content"] = "again"
        with self.backend.stream(url.hostname, url.port, url, payload, self.headers,
                                 cancelled.is_set, sockets.append, 2) as response:
            self.assertIn(b"data: [DONE]", response.read())

    def test_companion_reads_stream(self):
        self.assertTrue(self.backend.ready(self.server, timeout=8))
        with patch.dict(os.environ, self.environment):
            source = ServerSource({"question": "hello", "partial": ""}, self.backend.chat_url(self.server),
                                  self.model, backend=self.backend)
            self.addCleanup(source.close)
            source.worker.join(4)
            self.assertFalse(source.worker.is_alive())
            self.assertFalse(source.error)
            self.assertEqual(source.data, b"Hello")


class LlamaCppContract(BackendContract, unittest.TestCase):
    backend = LLAMACPP
    model = "contract-model"
    headers = {"Authorization": "Bearer contract-key"}
    environment = {"OPOS_GPU_LINK_SERVER_KEY": "contract-key"}

    def launch(self, port):
        model_file = self.root / "model.gguf"
        model_file.touch()
        key_file = self.root / "key"
        key_file.write_text("contract-key\n")
        spawn = subprocess.Popen
        with patch("gpu_link_backend.subprocess.Popen",
                   side_effect=lambda command, **kwargs: spawn([sys.executable, str(self.script),
                                                                 *command[1:]], **kwargs)):
            return self.backend.start("llama-server", model_file, port, os.environ.copy(),
                                      self.root, "cpu", key_file, alias=self.model)


class MlxContract(BackendContract, unittest.TestCase):
    backend = MLX
    model = "default_model"
    headers = {}
    environment = {"OPOS_GPU_LINK_SERVER_KEY": ""}

    def test_empty_model_listing_is_not_ready(self):
        self.assertIsNone(self.backend.models_reply(200, b'{"data": []}'))

    def test_missing_wrapper_refuses_launch(self):
        with patch.object(self.backend, "wrapper_path", self.root / "missing-wrapper.py"):
            with self.assertRaisesRegex(ValueError, "wrapper is missing"):
                self.backend.start(sys.executable, self.root / "model", self.port + 1,
                                   self.child_env, self.root, "mlx", None)

    def test_warmup_obeys_stop(self):
        self.assertTrue(self.backend.ready(self.server, timeout=8))
        stop = threading.Event()
        stop.set()
        with self.assertRaises(OSError):
            self.backend.warmup(self.server, stop)

    def test_mlx_restart_pending_is_an_error_line(self):
        line = link.runtime_event_line({"backend": "mlx", "status": "restart_pending", "model": "Bolt"})
        self.assertEqual(line, "Error: Model server for Bolt stopped. Restarting it.")

    def launch(self, port):
        model_dir = self.root / "model"
        model_dir.mkdir()
        self.listed_model = str(model_dir.resolve())
        package = self.root / "mlx_lm"
        package.mkdir()
        (package / "__init__.py").touch()
        self.script.rename(package / "server.py")
        self.fake_wrapper = package / "server.py"
        self.child_env = dict(os.environ, PYTHONPATH=str(self.root))
        with patch.object(self.backend, "wrapper_path", self.fake_wrapper):
            return self.backend.start(sys.executable, model_dir, port, self.child_env,
                                      self.root, "mlx", None)

    def test_managed_runtime_and_login_agent_use_selected_backend(self):
        self.backend.stop(self.server, quiet=True)
        args = setup.arguments(["--backend", "mlx", "--mlx-python", sys.executable,
                                "--mlx-model", self.listed_model, "--log-dir", str(self.root),
                                "--port", str(self.port), "--no-download"])
        with (patch.dict(os.environ, self.child_env),
              patch.object(setup, "watchdog_enabled", return_value=False),
              patch.object(self.backend, "wrapper_path", self.fake_wrapper)):
            info = setup.plan(args)
            runtime = setup.start_runtime(args, info)
        self.addCleanup(runtime.stop)
        lane = runtime.lanes[0]
        companion = link.arguments(setup.companion_args(args, runtime, info, "adb", "phone123"))
        self.assertEqual(companion.backend, "mlx")
        self.assertEqual(companion.model, self.model)
        self.assertEqual(lane["listed_model"], self.listed_model)
        self.assertEqual(len(runtime.lanes), 1)
        self.assertIsNone(runtime.key)
        self.assertTrue(self.backend.capabilities.prompt_cache)
        self.assertFalse(self.backend.capabilities.slots)
        command = runtime.servers[0].launch["argv"]
        self.assertEqual(command[command.index("--prompt-cache-size") + 1], "2")
        def warmups():
            connection = http.client.HTTPConnection("127.0.0.1", runtime.servers[0].port, timeout=2)
            try:
                connection.request("GET", "/warmups")
                return json.loads(connection.getresponse().read())["count"]
            finally:
                connection.close()
        self.assertEqual(warmups(), 1)
        server = runtime.servers[0]
        self.backend.stop(server, quiet=True)
        server.process = runtime._restart_owned(server.launch["argv"])
        self.assertEqual(warmups(), 1)
        out = StringIO()
        with redirect_stdout(out):
            login.main(["print", "--backend", "mlx", "--mlx-python", sys.executable,
                        "--mlx-model", self.listed_model])
        program = plistlib.loads(out.getvalue().encode())["ProgramArguments"]
        self.assertEqual(program[program.index("--backend") + 1], "mlx")
        self.assertEqual(program[program.index("--mlx-model") + 1], self.listed_model)
        self.assertEqual(program[program.index("--mlx-python") + 1], os.path.abspath(sys.executable))

    def test_unsupported_cache_controls_are_omitted(self):
        self.assertTrue(self.backend.ready(self.server, timeout=8))
        url = urlsplit(self.backend.chat_url(self.server))
        payload = {"model": self.model, "stream": True, "cache_prompt": True, "id_slot": 1,
                   "messages": [{"role": "user", "content": "hello"}]}
        with self.backend.stream(url.hostname, url.port, url, payload, self.headers,
                                 lambda: False, lambda _: None, 2) as response:
            self.assertIn(b"data: [DONE]", response.read())
        self.assertTrue(payload["cache_prompt"])


@unittest.skipUnless(sys.platform == "darwin", "requires macOS and MLX")
class MlxSmoke(unittest.TestCase):
    def test_real_mid_answer_crash_marks_error_and_recovers(self):
        model_dir = os.environ.get("OPOS_GPU_LINK_MLX_SMOKE_MODEL")
        if not model_dir:
            self.skipTest("set OPOS_GPU_LINK_MLX_SMOKE_MODEL to a local MLX model directory")
        try:
            importlib.import_module("mlx_lm.server")
        except ImportError as error:
            self.skipTest(str(error))
        with tempfile.TemporaryDirectory() as tmp:
            port = setup.choose_port()
            args = setup.arguments(["--backend", "mlx", "--mlx-python", sys.executable,
                                    "--mlx-model", model_dir, "--port", str(port), "--log-dir", tmp,
                                    "--no-phone", "--no-download"])
            with patch.object(setup, "watchdog_enabled", return_value=True):
                runtime = setup.start_runtime(args, setup.plan(args))
            events = []
            runtime.listen(events.append)
            lane = runtime.lanes[0]
            server = runtime.servers[0]
            old_pid = server.process.pid
            job = {"lease": "mlx-crash-test", "question": "Count from 1 to 5000, separated by spaces.",
                   "partial": ""}
            source = next_answer = None
            try:
                with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0", "OPOS_GPU_LINK_SYSTEM_PROMPT": "0"}):
                    source = link.RuntimeSource(lambda: ServerSource(job, lane["url"], lane["id"], backend=MLX),
                                                runtime, lane["id"], job)
                    source.snapshot()
                    deadline = time.monotonic() + 15
                    while time.monotonic() < deadline:
                        data, done, *_ = source.snapshot()
                        if data and not done:
                            break
                        time.sleep(0.005)
                    self.assertTrue(data and not done, "MLX stream did not reach a mid-answer state")
                    server.process.kill()
                    server.process.wait(5)
                    phone = Phone()
                    phone.state, phone.lease = "answering", job["lease"]
                    answer = AnswerWorker(phone, lambda _job: source, emit=lambda _line: None)
                    answer.job, answer.source = job, source
                    answer._status()
                    self.assertEqual(phone.state, "failed")
                    self.assertEqual(phone.errors, ["server"])
                    self.assertTrue(source.terminal_crash)
                deadline = time.monotonic() + 30
                while time.monotonic() < deadline and not any(event["status"] == "restarted" for event in events):
                    time.sleep(0.1)
                statuses = [event["status"] for event in events]
                self.assertIn("restart_pending", statuses)
                self.assertIn("restarted", statuses)
                self.assertNotEqual(server.process.pid, old_pid)
                self.assertTrue(MLX.health(server.port))
                pending = next(event for event in events if event["status"] == "restart_pending")
                self.assertTrue(link.runtime_event_line(pending).startswith("Error:"))
                class ShortPhone(Phone):
                    def send(self, method, target, raw=b""):
                        status, value = super().send(method, target, raw)
                        if method == "GET" and status == 200:
                            value["question"] = "Say hello."
                        return status, value

                next_phone = ShortPhone()
                next_sources = []

                def make_source(next_job):
                    wrapper = link.RuntimeSource(
                        lambda: ServerSource(next_job, lane["url"], lane["id"], backend=MLX),
                        runtime, lane["id"], next_job)
                    next_sources.append(wrapper)
                    return wrapper

                next_answer = AnswerWorker(next_phone, make_source, emit=lambda _line: None)
                with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0", "OPOS_GPU_LINK_SYSTEM_PROMPT": "0"}):
                    deadline = time.monotonic() + 20
                    while time.monotonic() < deadline and next_phone.state != "done":
                        next_answer.step()
                        time.sleep(0.02)
                self.assertEqual(next_phone.state, "done")
                self.assertEqual(next_phone.errors, [])
                self.assertTrue(next_phone.text)
                self.assertTrue(next_sources)
                self.assertFalse(next_sources[0].terminal_crash)
                print("MLX_CRASH_RESULT=" + json.dumps({"mid_answer_error": phone.errors[0],
                                                       "restart_pending": True, "restarted": True,
                                                       "next_answer": True}))
            finally:
                if source is not None:
                    source.close()
                if next_answer is not None:
                    next_answer.close()
                runtime.stop()

    def test_real_allocator_limits_are_applied(self):
        if not os.environ.get("OPOS_GPU_LINK_MLX_SMOKE_MODEL"):
            self.skipTest("set OPOS_GPU_LINK_MLX_SMOKE_MODEL to enable real MLX checks")
        try:
            import mlx.core as mx
            from gpu_link_mlx_server import configure_allocator
        except ImportError as error:
            self.skipTest(str(error))
        server = configure_allocator()
        info = mx.device_info()
        budget = min(12 * 1024**3, info["memory_size"] // 4, info["max_recommended_working_set_size"])
        cache = min(512 * 1024**2, budget // 16)
        self.assertEqual(mx.get_memory_limit(), budget)
        self.assertEqual(mx.set_cache_limit(cache), cache)
        self.assertEqual(mx.set_wired_limit(budget), budget)
        self.assertEqual(server.maybe_set_recommended_wired_limit(), budget)
        print("MLX_MEMORY_GUARD=" + json.dumps({"memory_limit_bytes": budget,
                                              "wired_limit_bytes": budget,
                                              "cache_limit_bytes": cache}))

    def test_invalid_real_model_stops_owned_server(self):
        if not os.environ.get("OPOS_GPU_LINK_MLX_SMOKE_MODEL"):
            self.skipTest("set OPOS_GPU_LINK_MLX_SMOKE_MODEL to enable real MLX checks")
        try:
            importlib.import_module("mlx_lm.server")
        except ImportError as error:
            self.skipTest(str(error))
        with tempfile.TemporaryDirectory() as tmp:
            model = Path(tmp) / "invalid-model"
            model.mkdir()
            (model / "config.json").write_text("{}")
            port = setup.choose_port()
            args = setup.arguments(["--backend", "mlx", "--mlx-python", sys.executable,
                                    "--mlx-model", str(model), "--port", str(port), "--log-dir", tmp,
                                    "--no-phone", "--no-download"])
            launched = []
            real_start, real_ready, real_warmup = MLX.start, MLX.ready, MLX.warmup

            def capture_start(*positional, **keywords):
                server = real_start(*positional, **keywords)
                launched.append(server)
                return server

            with (patch.object(MLX, "start", side_effect=capture_start),
                  patch.object(MLX, "ready", side_effect=lambda server: real_ready(server, timeout=10)),
                  patch.object(MLX, "warmup", side_effect=lambda server, stop: real_warmup(server, stop, 5))):
                with self.assertRaises((OSError, RuntimeError, ValueError)):
                    setup.start_runtime(args, setup.plan(args))
            self.assertEqual(len(launched), 1)
            self.assertIsNotNone(launched[0].process.poll())
            self.assertFalse(MLX.health(port))

    def test_real_prompt_cache_reuses_system_prefix(self):
        model_dir = os.environ.get("OPOS_GPU_LINK_MLX_SMOKE_MODEL")
        if not model_dir:
            self.skipTest("set OPOS_GPU_LINK_MLX_SMOKE_MODEL to a local MLX model directory")
        try:
            importlib.import_module("mlx_lm.server")
        except ImportError as error:
            self.skipTest(str(error))
        with tempfile.TemporaryDirectory() as tmp:
            port = setup.choose_port()
            args = setup.arguments(["--backend", "mlx", "--mlx-python", sys.executable,
                                    "--mlx-model", model_dir, "--port", str(port), "--log-dir", tmp,
                                    "--no-phone", "--no-download"])
            runtime = setup.start_runtime(args, setup.plan(args))
            try:
                server = runtime.servers[0]
                url = urlsplit(MLX.chat_url(server))
                system = "Answer clearly in short sentences. " * 240

                def measure(question):
                    body = {"model": MLX.model_identity(server), "stream": True,
                            "stream_options": {"include_usage": True}, "max_tokens": 12,
                            "reasoning_effort": "none", "messages": [
                                {"role": "system", "content": system},
                                {"role": "user", "content": question}]}
                    started = time.monotonic()
                    first, usage, done = None, None, False
                    with MLX.stream(url.hostname, url.port, url, body, {}, lambda: False,
                                    lambda _: None, 90) as response:
                        for line in response:
                            if not line.startswith(b"data:"):
                                continue
                            data = line[5:].strip()
                            if data == b"[DONE]":
                                done = True
                                break
                            event = json.loads(data)
                            if first is None and any(choice.get("delta", {}).get("content")
                                                     for choice in event.get("choices", [])):
                                first = time.monotonic() - started
                            usage = event.get("usage") or usage
                    self.assertTrue(done)
                    self.assertIsNotNone(first)
                    self.assertIsNotNone(usage)
                    return first, (usage.get("prompt_tokens_details") or {}).get("cached_tokens", 0)

                first, first_cached = measure("Define a byte.")
                repeat, repeat_cached = measure("Define a bit.")
                self.assertGreater(repeat_cached, first_cached)
                print("MLX_CACHE_RESULT=" + json.dumps({"first_token_s": round(first, 3),
                                                       "repeat_first_token_s": round(repeat, 3),
                                                       "first_cached_tokens": first_cached,
                                                       "repeat_cached_tokens": repeat_cached}))
            finally:
                runtime.stop()

    def test_real_mlx_server(self):
        model_dir = os.environ.get("OPOS_GPU_LINK_MLX_SMOKE_MODEL")
        if not model_dir:
            self.skipTest("set OPOS_GPU_LINK_MLX_SMOKE_MODEL to a local MLX model directory")
        try:
            importlib.import_module("mlx_lm.server")
        except ImportError as error:
            self.skipTest(str(error))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            port = setup.choose_port()
            args = setup.arguments(["--backend", "mlx", "--mlx-python", sys.executable,
                                    "--mlx-model", model_dir, "--port", str(port), "--log-dir", str(root),
                                    "--no-phone", "--no-download"])
            with patch.object(setup, "watchdog_enabled", return_value=False):
                runtime = setup.start_runtime(args, setup.plan(args))
            try:
                server = runtime.servers[0]
                lane = runtime.lanes[0]
                url = urlsplit(lane["url"])
                self.assertTrue(link.model_server_identified(lane["url"], str(Path(model_dir).resolve()),
                                                             backend=MLX))
                body = {"model": lane["id"], "messages": [{"role": "user", "content":
                         "List the numbers from 1 to 80, separated by spaces."}], "stream": True,
                        "stream_options": {"include_usage": True}, "max_tokens": 128,
                        "reasoning_effort": "none"}
                started = time.monotonic()
                first = tokens = finished = None
                done = False
                with MLX.stream(url.hostname, url.port, url, body, {}, lambda: False,
                                lambda _: None, 30) as response:
                    for line in response:
                        if not line.startswith(b"data:"):
                            continue
                        payload = line[5:].strip()
                        if payload == b"[DONE]":
                            done = True
                            finished = time.monotonic()
                            break
                        event = json.loads(payload)
                        if first is None and any(choice.get("delta", {}).get("content")
                                                 for choice in event.get("choices", [])):
                            first = time.monotonic()
                        usage = event.get("usage") or {}
                        if type(usage.get("completion_tokens")) is int:
                            tokens = usage["completion_tokens"]
                self.assertTrue(done)
                self.assertIsNotNone(first)
                self.assertIsNotNone(tokens)
                self.assertGreater(tokens, 1)
                self.assertGreater(finished, first)

                cancelled = threading.Event()
                sockets = []
                cancel_body = dict(body, messages=[{"role": "user", "content":
                                                   "Count from 1 to 5000, separated by spaces."}], max_tokens=1024)
                with MLX.stream(url.hostname, url.port, url, cancel_body, {}, cancelled.is_set,
                                sockets.append, 30) as response:
                    for line in response:
                        if line.startswith(b"data:") and line[5:].strip() != b"[DONE]":
                            event = json.loads(line[5:])
                            if any(choice.get("delta", {}).get("content") for choice in event.get("choices", [])):
                                cancelled.set()
                                sockets[-1].shutdown(socket.SHUT_RDWR)
                                break
                self.assertTrue(cancelled.is_set())
                self.assertIsNone(sockets[-1])
                self.assertTrue(MLX.health(server.port))

                MLX.stop(server, quiet=True)
                replacement = runtime._restart_owned(server.launch["argv"])
                server.process = replacement
                server.launch = runtime.launches[server.port]
                self.assertTrue(MLX.ready(server, timeout=60))
                self.assertTrue(link.model_server_identified(lane["url"], str(Path(model_dir).resolve()),
                                                             backend=MLX))
                with patch.dict(os.environ, {"OPOS_GPU_LINK_SYSTEM_PROMPT": "0"}):
                    source = ServerSource({"question": "Say hello.", "partial": ""}, lane["url"],
                                          lane["id"], backend=MLX)
                    source.worker.join(30)
                    source.close()
                self.assertFalse(source.worker.is_alive())
                self.assertFalse(source.error)
                self.assertTrue(source.data)
                print("MLX_SMOKE_RESULT=" + json.dumps({"first_token_s": round(first - started, 3),
                                                       "tokens": tokens,
                                                       "tokens_per_s": round((tokens - 1) / (finished - first), 2),
                                                       "cancelled_mid_stream": True,
                                                       "restart_ready": True}))
            finally:
                runtime.stop()
