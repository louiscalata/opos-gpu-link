# SPDX-License-Identifier: Apache-2.0
"""Process and HTTP contracts for GPU Link model servers."""
from __future__ import annotations

import http.client
import json
import os
import re
import shutil
import socket
import subprocess
import threading
import time
from abc import ABC, abstractmethod
from contextlib import closing, contextmanager
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlsplit

MODEL_REPLY_CAP = 65536

@dataclass(frozen=True)
class BackendCapabilities:
    prompt_cache: bool
    slots: bool


@dataclass(frozen=True)
class PackagingManifest:
    runtime: str
    archives: tuple[str, ...] = ()
    version: str | None = None


class StreamError(ValueError):
    pass


@contextmanager
def chat_response(backend, body, send):
    payload = backend.chat_payload(body)
    added_options = (isinstance(backend, LlamaCppBackend) and "chat_template_kwargs" in payload
                     and "chat_template_kwargs" not in body)
    with send(payload) as response:
        if not added_options or response is None or response.status not in (400, 422):
            yield response
            return
    # Some compatible servers reject llama.cpp's template options before generation.
    with send(body) as response:
        yield response


class ModelBackend(ABC):
    name: str
    capabilities: BackendCapabilities
    health_path: str
    chat_path = "/v1/chat/completions"

    @abstractmethod
    def start(self, binary, model_path, port, env, log_dir, backend, key_file,
              alias="opos-gpu-link", ctx=8192, profile=None, device=None):
        """Start an owned server and return its process handle."""

    uses_gguf_catalog = False

    @staticmethod
    def spawn(command, port, env, log_dir, alias, log_prefix):
        from gpu_link_autosetup import LAUNCH_FORBIDDEN, LaunchedServer, server_session_options

        if port in LAUNCH_FORBIDDEN:
            raise ValueError("Refusing a protected launch port")
        log_dir.mkdir(parents=True, exist_ok=True)
        log_path = log_dir / f"{log_prefix}-{port}.log"
        options = {"creationflags": 0x08000000} if os.name == "nt" else server_session_options()
        options["cwd"] = os.getcwd()
        with log_path.open("wb") as log:
            process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT, env=env, **options)
        return LaunchedServer(process, port, log_path, alias), options

    @abstractmethod
    def answers(self, get):
        """Check whether an endpoint replies to a bounded readiness probe."""

    @abstractmethod
    def identifies(self, get, route, model, notes):
        """Check whether an endpoint is serving the expected model."""

    @contextmanager
    def restart_command(self, argv, key):
        yield list(argv)

    @staticmethod
    def stop(server, quiet=False):
        if quiet:
            server.stop(quiet=True)
        else:
            server.stop()

    @abstractmethod
    def packaging_manifest(self, system, machine):
        """Describe deployment artifacts."""

    @staticmethod
    def model_identity(server):
        """Return the request model ID for the owned server."""
        return server.alias

    def chat_url(self, server):
        return f"{server.base_url}{self.chat_path}"

    def health(self, port, timeout=2):
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
        try:
            return self.check_health(connection)
        except (OSError, http.client.HTTPException):
            return False
        finally:
            connection.close()

    def check_health(self, connection, *, read=False):
        connection.request("GET", self.health_path)
        response = connection.getresponse()
        if read:
            response.read(1024)
        return response.status == 200

    def ready(self, server, timeout=240, cancelled=lambda: False):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if cancelled() or server.process.poll() is not None:
                return False
            if self.health(server.port):
                return True
            time.sleep(1)
        return False

    def chat_payload(self, body):
        return body

    @contextmanager
    def stream(self, host, port, url, body, headers, cancelled, attach_socket, first_byte_timeout):
        """Yield an SSE response. The caller can interrupt it via the attached socket."""
        connection_type = http.client.HTTPSConnection if url.scheme == "https" else http.client.HTTPConnection

        @contextmanager
        def send(request):
            connection = connection_type(host, port, timeout=2)
            try:
                payload = json.dumps(request, ensure_ascii=False).encode()
                connection.connect()
                wire = connection.sock
                attach_socket(wire)
                wire.settimeout(first_byte_timeout)
                if cancelled():
                    yield None
                    return
                target = url.path + ("?" + url.query if url.query else "")
                connection.request("POST", target, payload,
                                   {"Content-Type": "application/json", "Accept-Encoding": "identity", **headers})
                with connection.getresponse() as response:
                    yield response
            finally:
                connection.close()
                attach_socket(None)

        with chat_response(self, body, send) as response:
            if response is not None:
                if response.status != 200 or response.getheader("Content-Encoding") not in (None, "identity"):
                    raise StreamError("chat-completions server refused stream")
                if response.getheader("Content-Type", "").split(";")[0] != "text/event-stream":
                    raise StreamError("chat-completions server must stream events")
            yield response


def _model_file_names(name: str) -> set[str]:
    """The lowercase basename and stem (without .gguf) of a model id or file path."""
    base = re.split(r"[\\/]", name.strip())[-1].lower()
    return {base, base[:-len(".gguf")] if base.endswith(".gguf") else base} - {""}


def llama_model_listed_as(listed, model: str) -> bool:
    """True when a models-route id/name/model names the configured model.

    The companion's own llama-server runs with --alias set to the lane id, so its id
    equals model exactly. llama-server started without --alias lists the model file
    path instead, so a listed path also counts when its basename or stem matches model
    (or model's own basename or stem when model is a path), case-insensitively.
    """
    if not isinstance(listed, str) or not listed.strip():
        return False
    if listed == model:
        return True
    wanted = _model_file_names(model) | ({model.strip().lower()} if model.strip() else set())
    return bool(_model_file_names(listed) & wanted)


class LlamaCppBackend(ModelBackend):
    name = "llamacpp"
    executable_name = "llama-server"
    key_file_flag = "--api-key-file"
    health_path = "/health"
    capabilities = BackendCapabilities(prompt_cache=True, slots=False)
    uses_gguf_catalog = True

    def chat_payload(self, body):
        # Gemma can spend the entire token budget on hidden reasoning.
        if body.get("reasoning_effort") == "none":
            options = {**(body.get("chat_template_kwargs") or {}), "enable_thinking": False}
            return {**body, "chat_template_kwargs": options}
        return body

    def answers(self, get):
        return any(200 <= status < 300 for status, _ in get((self.health_path,), 1024))

    def identifies(self, get, route, model, notes):
        replies = get((self.health_path, route), MODEL_REPLY_CAP)

        def decoded(reply, path):
            status, body = reply
            if not 200 <= status < 300:
                return None
            if len(body) > MODEL_REPLY_CAP:
                if isinstance(notes, list):
                    notes.append(f"Model server identity not checked: its {path} reply is over "
                                 f"{MODEL_REPLY_CAP // 1024} KiB.")
                return None
            try:
                return json.loads(body)
            except Exception:  # bad JSON or bytes, or nesting deep enough to raise RecursionError
                return None

        health = decoded(next(replies, (0, b"")), self.health_path)
        if not isinstance(health, dict) or health.get("status") != "ok":
            replies.close()
            return False
        listing = decoded(next(replies, (0, b"")), route)
        replies.close()
        if not isinstance(listing, dict):
            return False
        for key, fields in (("data", ("id",)), ("models", ("model", "name"))):
            entries = listing.get(key)
            if isinstance(entries, list) and any(
                    isinstance(entry, dict) and any(llama_model_listed_as(entry.get(field), model)
                                                    for field in fields)
                    for entry in entries):
                return True
        return False

    @contextmanager
    def restart_command(self, argv, key):
        from gpu_link_autosetup import write_key_file

        key_file = write_key_file(key)
        try:
            command = list(argv)
            command[command.index(self.key_file_flag) + 1] = str(key_file)
            yield command
        finally:
            shutil.rmtree(key_file.parent, ignore_errors=True)

    @staticmethod
    def packaging_manifest(system, machine):
        from gpu_link_autosetup import official_bundle_llama_archives
        from gpu_link_pins import LLAMA_TAG

        archives = tuple(official_bundle_llama_archives(system, machine))
        return PackagingManifest("llama", archives, LLAMA_TAG)

    @staticmethod
    def command(binary, model_path, port, key_file, alias, backend, ctx=8192, profile=None, device=None,
                       generation_overrides=None, environ=None):
        from gpu_link_gen import generation_flags

        ngl = "0" if backend == "cpu" else "999"
        # rx580-old-mac: "-fa off" (flash attention breaks Q8_0 lanes there) and "--no-kv-offload": with the KV cache on
        # the RX 580 both lanes turn to garbage ("@@@@", "8888", looped fragments) after about 540 generated tokens
        # (Mac Pro lab, receipts/macpro-rx580-long/); keeping the KV cache in system RAM stays correct (about 15 tok/s).
        quirks = ["-fa", "off", "--no-kv-offload"] if profile == "rx580-old-mac" else []
        if device and backend != "cpu" and re.fullmatch(r"[A-Za-z]+\d+", device):
            quirks += ["--device", device]
        # The pinned llama.cpp cannot parse the Jinja template inside Llama-3.1-Nemotron-Nano GGUFs ("Unable to
        # generate parser for this template"), so those use llama.cpp's built-in Llama 3 template instead.
        template = (["--chat-template", "llama3"] if re.search(r"(?i)llama-3[._]1-nemotron", Path(model_path).name)
                    else ["--jinja"])
        return [str(binary), "-m", str(model_path), "--host", "127.0.0.1", "--port", str(port),
                "-ngl", ngl, "-c", str(ctx), "--alias", alias, "-np", "2", *template,
                LlamaCppBackend.key_file_flag, str(key_file), "--cors-origins", "localhost",
                "--no-webui", "--no-slots", "-lv", "4", *quirks,
                *generation_flags(model_path, profile, generation_overrides, environ)]  # -lv 4 does not log prompts

    def start(self, binary, model_path, port, env, log_dir: Path, backend, key_file, alias="opos-gpu-link", ctx=8192,
                            profile=None, device=None):
        from gpu_link_autosetup import LAUNCH_FORBIDDEN

        if port in LAUNCH_FORBIDDEN:
            raise ValueError("Refusing a protected launch port")
        command = self.command(binary, model_path, port, key_file, alias, backend, ctx, profile, device)
        model_size = Path(model_path).stat().st_size
        server, kwargs = self.spawn(command, port, env, log_dir, alias, self.executable_name)
        process, log_path = server.process, server.log_path
        server.launch = {"argv": tuple(command), "env": dict(env), "log_path": log_path,
                         "model_path": Path(model_path), "size": model_size,
                         "alias": alias, "port": port, "options": kwargs, "process": process, "pid": process.pid,
                         "backend": backend, "profile": profile, "device": device, "ctx": ctx}
        return server


class MlxBackend(ModelBackend):
    name = "mlx"
    default_model = "default_model"
    wrapper_path = Path(__file__).resolve().with_name("gpu_link_mlx_server.py")
    health_path = "/v1/models"
    capabilities = BackendCapabilities(prompt_cache=True, slots=False)

    @staticmethod
    def packaging_manifest(system, machine):
        return PackagingManifest("mlx-venv", version="0.32.2")

    @staticmethod
    def models_reply(status, data):
        if status != 200 or len(data) > MODEL_REPLY_CAP:
            return None
        try:
            listing = json.loads(data)
        except (ValueError, RecursionError):
            return None
        if isinstance(listing, dict) and isinstance(listing.get("data"), list) and listing["data"]:
            return listing["data"]
        return None

    def answers(self, get):
        with closing(get((self.health_path,), MODEL_REPLY_CAP)) as replies:
            return any(self.models_reply(status, body) is not None for status, body in replies)

    def identifies(self, get, route, model, notes):
        with closing(get((route,), MODEL_REPLY_CAP)) as replies:
            entries = self.models_reply(*next(replies, (0, b"")))
        return entries is not None and any(isinstance(entry, dict) and entry.get("id") == model
                                           for entry in entries)

    def check_health(self, connection, *, read=False):
        connection.request("GET", self.health_path)
        response = connection.getresponse()
        return self.models_reply(response.status, response.read(MODEL_REPLY_CAP + 1)) is not None

    def chat_payload(self, body):
        payload = dict(body)
        if "repeat_penalty" in payload:
            payload["repetition_penalty"] = payload.pop("repeat_penalty")
        if payload.pop("reasoning_effort", None) == "none":
            payload["chat_template_kwargs"] = {**(payload.get("chat_template_kwargs") or {}), "enable_thinking": False}
        for option in ("cache_prompt", "id_slot"):
            payload.pop(option, None)
        if payload.get("messages") and payload["messages"][-1]["role"] == "assistant":
            payload["messages"] = [*payload["messages"], {
                "role": "user", "content": "Continue the previous answer from where it stopped, without repeating it.",
            }]
        return payload

    def warmup(self, server, stop=None, timeout=120):
        url = urlsplit(self.chat_url(server))
        body = {"model": self.model_identity(server), "stream": True, "max_tokens": 2,
                "messages": [{"role": "user", "content": "Warm up."}]}
        finished = threading.Event()
        wire = [None]

        def attach(connected):
            wire[0] = connected
            if connected is not None and stop is not None and stop.is_set():
                try:
                    connected.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass

        def interrupt():
            while not finished.wait(0.1):
                if stop.is_set():
                    if wire[0] is not None:
                        try:
                            wire[0].shutdown(socket.SHUT_RDWR)
                        except OSError:
                            pass
                    return

        watcher = threading.Thread(target=interrupt, name="mlx-warmup-stop", daemon=True) if stop else None
        if watcher is not None:
            watcher.start()
        try:
            with self.stream(url.hostname, url.port, url, body, {},
                             stop.is_set if stop else lambda: False, attach, timeout) as response:
                if response is None:
                    raise OSError("MLX warmup cancelled")
                for _ in range(64):
                    line = response.readline(65537)
                    if not line:
                        break
                    if line.startswith(b"data:") and line[5:].strip() == b"[DONE]":
                        return
        finally:
            finished.set()
            if watcher is not None:
                watcher.join(1)
        raise OSError("MLX warmup did not complete")

    def start(self, binary, model_path, port, env, log_dir, backend, key_file,
              alias=default_model, ctx=8192, profile=None, device=None):
        model_path = Path(model_path).resolve()
        if not model_path.is_dir():
            raise ValueError("--mlx-model must name a local model directory")
        if not Path(binary).is_file() or not os.access(binary, os.X_OK):
            raise ValueError("--mlx-python must name an executable Python interpreter")
        if not self.wrapper_path.is_file():
            raise ValueError("MLX server wrapper is missing")
        command = [str(binary), str(self.wrapper_path), "--model", str(model_path),
                   "--host", "127.0.0.1", "--port", str(port), "--prompt-cache-size", "2"]
        # /v1/models scans the Hugging Face hub cache before listing the local model.
        hub_cache = log_dir.resolve() / "mlx-hub"
        hub_cache.mkdir(parents=True, exist_ok=True)
        env = dict(env, HF_HUB_CACHE=str(hub_cache), HF_HUB_OFFLINE="1", TRANSFORMERS_OFFLINE="1")
        model_size = sum(file.stat().st_size for file in model_path.glob("*.safetensors"))
        server, options = self.spawn(command, port, env, log_dir, alias, "mlx-server")
        process = server.process
        server.launch = {"argv": tuple(command), "env": env, "log_path": server.log_path,
                         "model_path": model_path, "size": model_size, "alias": alias, "port": port,
                         "options": options, "process": process, "pid": process.pid}
        return server


LLAMACPP = LlamaCppBackend()
MLX = MlxBackend()
BACKENDS = {backend.name: backend for backend in (LLAMACPP, MLX)}


def add_backend_argument(parser):
    parser.add_argument("--backend", default=LLAMACPP.name, choices=BACKENDS,
                        help="model backend (default llamacpp)")


def add_mlx_arguments(parser):
    parser.add_argument("--mlx-python", help="Python interpreter in the mlx-lm environment")
    parser.add_argument("--mlx-model", help="local MLX model directory")


def validate_mlx_arguments(parser, args):
    if args.backend == MLX.name:
        if not args.mlx_python or not args.mlx_model:
            parser.error("--backend mlx requires --mlx-python and --mlx-model")
    elif args.mlx_python or args.mlx_model:
        parser.error("--mlx-python and --mlx-model require --backend mlx")
