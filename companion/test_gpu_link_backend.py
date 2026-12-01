"""Behavior shared by local model-server adapters."""
import importlib
import os
import plistlib
import socket
import subprocess
import sys
import tempfile
import threading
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
from gpu_link_worker import ServerSource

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
    def do_GET(self):
        if self.path == "/v1/models":
            body = {"data": [{"id": listed_model}]}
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

    def launch(self, port):
        model_dir = self.root / "model"
        model_dir.mkdir()
        self.listed_model = str(model_dir.resolve())
        package = self.root / "mlx_lm"
        package.mkdir()
        (package / "__init__.py").touch()
        self.script.rename(package / "server.py")
        self.child_env = dict(os.environ, PYTHONPATH=str(self.root))
        return self.backend.start(sys.executable, model_dir, port, self.child_env,
                                  self.root, "mlx", None)

    def test_managed_runtime_and_login_agent_use_selected_backend(self):
        self.backend.stop(self.server, quiet=True)
        args = setup.arguments(["--backend", "mlx", "--mlx-python", sys.executable,
                                "--mlx-model", self.listed_model, "--log-dir", str(self.root),
                                "--port", str(self.port), "--no-download"])
        with patch.dict(os.environ, self.child_env), patch.object(setup, "watchdog_enabled", return_value=False):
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
        self.assertFalse(self.backend.capabilities.prompt_cache)
        self.assertFalse(self.backend.capabilities.slots)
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
    def test_real_mlx_server(self):
        try:
            importlib.import_module("mlx_lm.server")
        except ImportError as error:
            self.skipTest(str(error))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            port = setup.choose_port()
            model_dir = os.environ.get("OPOS_GPU_LINK_MLX_SMOKE_MODEL")
            if model_dir:
                server = MLX.start(sys.executable, model_dir, port, os.environ, root, "mlx", None)
            else:
                cache = root / "hub"
                cache.mkdir()
                command = [sys.executable, "-m", "mlx_lm.server", "--host", "127.0.0.1", "--port", str(port)]
                server, _ = MLX.spawn(command, port, dict(os.environ, HF_HUB_OFFLINE="1", HF_HUB_CACHE=str(cache)),
                                      root, MLX.default_model, "mlx-server")
            try:
                self.assertTrue(MLX.ready(server, timeout=60))
                if model_dir:
                    url = MLX.chat_url(server)
                    self.assertTrue(link.model_server_identified(url, str(Path(model_dir).resolve()), backend=MLX))
                    self.assertTrue(link.model_server_preflight(url, MLX.model_identity(server), backend=MLX))
            finally:
                MLX.stop(server, quiet=True)
