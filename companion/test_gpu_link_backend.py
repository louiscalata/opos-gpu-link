"""Behavior shared by local model-server adapters."""
import os
import socket
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.parse import urlsplit

from gpu_link_backend import LLAMACPP
from gpu_link_worker import ServerSource

FAKE_SERVER = r'''
import argparse
import http.server
import json
from pathlib import Path
import time

parser = argparse.ArgumentParser()
parser.add_argument("--host")
parser.add_argument("--port", type=int)
parser.add_argument("--alias")
parser.add_argument("-m")
parser.add_argument("--api-key-file")
args, _ = parser.parse_known_args()
key = Path(args.api_key_file).read_text().strip() if args.api_key_file else None

class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/health":
            self.send_error(404)
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b'{"status":"ok"}')

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if (self.path != "/v1/chat/completions" or body["model"] != args.alias
                or not body["stream"] or (key and self.headers.get("Authorization") != "Bearer " + key)):
            self.send_error(400)
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()
        self.wfile.write(b'data: {"choices":[{"delta":{"content":"Hello"},"finish_reason":null}]}\n\n')
        if body["messages"][-1]["content"] == "stall":
            time.sleep(30)
        self.wfile.write(b'data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n')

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
