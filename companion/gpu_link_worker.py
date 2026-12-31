#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Run GPU Link answer workers over a signed loopback connection."""

from __future__ import annotations

import http.client
import io
import ipaddress
import json
import math
import os
import re
import secrets
import socket
import sys
import threading
import time
import unicodedata
from collections import deque
from pathlib import Path
from urllib.parse import urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "src"))
import gpu_link_salad
from gpu_link_backend import LLAMACPP, StreamError
from gpu_link_guard import GuardState
from opos import gpu_link_proto as proto

GUARD_RETRY_TEMPERATURE = 0.4
GUARD_RETRY_REPEAT_PENALTY = 1.1
GUARD_RETRY_TOP_P = 0.9
MULTI_TURN_TOKENS = 64
MULTI_MAX_TURNS = 192
MULTI_EMPTY_TURNS = 4
SYSTEM_PROMPT_ENV = "OPOS_GPU_LINK_SYSTEM_PROMPT"
SYSTEM_PROMPT_PATH = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent)) / "demo_system_prompt.txt"


def default_system_message(messages: list[dict[str, str]]) -> list[dict[str, str]]:
    """Add the local demo instruction without changing phone work messages."""
    if os.environ.get(SYSTEM_PROMPT_ENV, "1") == "0" or any(
        message.get("role") == "system" for message in messages
    ):
        return messages
    try:
        prompt = SYSTEM_PROMPT_PATH.read_text(encoding="utf-8").strip()
    except OSError:
        raise ToolError("demo system prompt is unavailable") from None
    if not prompt:
        raise ToolError("demo system prompt is empty")
    return [{"role": "system", "content": prompt}, *messages]


class GuardRetryBudget:
    """One retry for the current lane lease, retained across transport resumes."""

    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.key = None
        self.used = False
        self.seed = None

    def begin(self, job: dict) -> tuple[int, bool]:
        with self.lock:
            key = (job.get("lease"), job["question"])
            if key != self.key:
                self.key, self.used = key, False
            return self._seed(), self.used

    def _seed(self) -> int:
        previous = self.seed
        self.seed = secrets.randbelow(2**31)
        if self.seed == previous:
            self.seed = (self.seed + 1) % (2**31)
        return self.seed

    def retry(self) -> int | None:
        with self.lock:
            if self.used:
                return None
            self.used = True
            return self._seed()


class ToolError(ValueError):
    """A safe diagnostic that contains no wire text or secret values."""


class GiveUpError(ToolError):
    """The consecutive failure window exceeded the configured limit."""


class RetryError(OSError):
    """A retryable reply; retain the current lease and exact pending post."""


class RejectedError(ToolError):
    """An unsigned, empty 401; only enrolment and epoch renewal may handle it."""


class StopRequested(Exception):
    """The owner stopped this generation before its next phone exchange."""


def loopback(host):
    """Accept literals only, mapping localhost without a DNS lookup."""
    if host == "localhost":
        return "127.0.0.1"
    try:
        if ipaddress.ip_address(host).is_loopback:
            return host
    except ValueError:
        pass
    raise ToolError("host must be loopback; forward the port first")


def endpoint(value, phone=False):
    """Validate an endpoint before any socket, DNS request or key creation."""
    try:
        url = urlsplit("//" + value if phone else value)
        if (
            url.username is not None
            or url.password is not None
            or url.fragment
            or (phone and (url.path or url.query or url.port is None))
            or (not phone and (url.scheme not in ("http", "https") or not url.path.startswith("/")))
        ):
            raise ValueError
        host = loopback(url.hostname)
        port = url.port if url.port is not None else (443 if url.scheme == "https" else 80)
        if not 1 <= port <= 65535:
            raise ValueError
        return host, port, url
    except (ValueError, TypeError) as err:
        raise ToolError("endpoint must name a loopback host and a valid port") from err


def server_auth_headers():
    """Bearer header for the local model server, from the environment only.

    The plug-and-play launcher keeps a random per-run key in memory and in this
    variable; it is never put on a command line, in a file or in a log.
    """
    key = os.environ.get("OPOS_GPU_LINK_SERVER_KEY", "")
    if key and all(32 < ord(c) < 127 for c in key):
        return {"Authorization": "Bearer " + key}
    return {}


def clean(text):
    """Drop controls except LF/TAB and drop lone surrogate code points."""
    return "".join(
        c for c in text if (unicodedata.category(c) != "Cc" or c in "\n\t") and not 0xD800 <= ord(c) <= 0xDFFF
    )


def cut(data, limit):
    """Keep a UTF-8 prefix ending at a whole character."""
    return data[:limit].decode("utf-8", errors="ignore").encode("utf-8")


APP_CONTROL_KEY = re.compile(r"[0-9a-f]{64}")


def valid_app_control_key(value):
    """The launcher's pairing control key: exactly 64 lowercase hex characters."""
    return type(value) is str and APP_CONTROL_KEY.fullmatch(value) is not None


def checked_reply(target, status, raw):
    """Validate the complete reply body before a caller changes state."""
    try:
        if status == 204 and (target.startswith("/v1/work?") or
                              re.fullmatch(r"/v1/lanes/g[1-3]/work\?wait=(0|[1-9]|1[0-9]|20)", target)):
            if raw:
                raise ValueError
            return {}
        value = proto.loads(raw, proto.WORK_REPLY_LIMIT)
        if status == 200 and target == "/v1/hello":
            keys = {"proto", "label", "epoch"}
            if (
                type(value.get("proto")) is not int
                or value["proto"] not in (1, proto.PROTO)
                or not proto.valid_label(value.get("label"))
                or proto.unhex(value.get("epoch"), proto.EPOCH_BYTES) is None
            ):
                raise ValueError
        elif status == 200 and (target == "/v1/status" or
                                re.fullmatch(r"/v1/lanes/g[1-3]/status", target)):
            keys = {"cancel"}
            if "proto" in value:
                if type(value["proto"]) is not int or value["proto"] != proto.PROTO:
                    raise ValueError
                keys.add("proto")
            cancel = value.get("cancel")
            if cancel is not None and proto.unhex(cancel, proto.LEASE_BYTES) is None:
                raise ValueError
        elif status == 200 and (target.startswith("/v1/work?") or
                                re.fullmatch(r"/v1/lanes/g[1-3]/work\?wait=(0|[1-9]|1[0-9]|20)", target)):
            lease = proto.unhex(value.get("lease"), proto.LEASE_BYTES)
            if target.startswith("/v1/work?"):
                keys = {"lease", "model_sha256", "question", "partial"}
                proto.work_reply(lease, value.get("model_sha256"), value.get("question"), value.get("partial"))
            else:
                keys = {"lease", "model_id", "question", "partial"}
                proto.extra_work_reply(lease, value.get("model_id"), value.get("question"), value.get("partial"))
            if any(clean(value[field]) != value[field] for field in ("question", "partial")):
                raise ValueError
            if "notebook_context" in value:
                proto.check_notebook_context(value["notebook_context"])
                keys.add("notebook_context")
            return {field: value[field] for field in keys}
        elif status == 200 and target == "/v1/app-control":
            keys = {"key"}
            if not valid_app_control_key(value.get("key")):
                raise ValueError
        elif status == 200 and target == "/v1/advertise":
            keys = {"accepted"}
            if type(value.get("accepted")) is not int or not 0 <= value["accepted"] <= 3:
                raise ValueError
        elif target.endswith("/text") and (status == 200 or status in (409, 413) and "stored" in value):
            field = "acked" if status == 200 else "stored"
            keys = {field}
            count = value.get(field)
            if type(count) is not int or not 0 <= count <= proto.MAX_ANSWER_BYTES:
                raise ValueError
        else:
            keys = {"error"}
            proto.error_reply(value.get("error"))
        if set(value) != keys:
            raise ValueError
        return value
    except (ValueError, TypeError, KeyError):
        raise RetryError("Invalid phone reply; waiting to retry") from None


class DeadlineReader(io.RawIOBase):
    """Apply one monotonic deadline to every socket read."""

    def __init__(self, sock, deadline):
        self.sock, self.deadline = sock, deadline
        self.stream = sock.makefile("rb", buffering=0)

    def readable(self):
        return True

    def readinto(self, buffer):
        remaining = self.deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError
        self.sock.settimeout(remaining)
        count = self.stream.readinto(buffer)
        if time.monotonic() >= self.deadline:
            raise TimeoutError
        return count

    def close(self):
        self.stream.close()
        super().close()


class ReplyReader(io.BufferedReader):
    """Bound status and header lines before the HTTP parser retains them."""

    def __init__(self, sock, deadline):
        super().__init__(DeadlineReader(sock, deadline))
        self.headers_done, self.used, self.lines = False, 0, 0
        self.terminated = False

    def readline(self, size=-1):
        if self.headers_done:
            return super().readline(size)
        bound = 8001 - self.used
        line = super().readline(bound if size < 0 else min(size, bound))
        self.used += len(line)
        self.lines += 1
        # Include the status line and final blank line in these bounds.
        if self.used > 8000 or self.lines > 42 or (self.lines > 41 and line != b"\r\n"):
            raise ToolError("reply headers too large")
        self.terminated = line == b"\r\n"
        return line


class BoundedResponse(http.client.HTTPResponse):
    """Use the standard HTTP parser with bounded, deadline-aware input."""

    def __init__(self, sock, deadline, **kwargs):
        class ReaderSocket:
            def makefile(self, *args):
                return ReplyReader(sock, deadline)

        super().__init__(ReaderSocket(), **kwargs)

    def begin(self):
        super().begin()
        if not self.fp.terminated:
            raise RetryError("Phone incomplete reply; waiting to retry")
        self.fp.headers_done = True


class PC:
    """One bounded connection per request, with fresh nonces and reply checks."""

    # The phone's signing epoch changes whenever its backend restarts. known_epoch survives the
    # epoch being cleared after a transport error, so a restart is noticed even then.
    known_epoch = None
    on_new_epoch = None

    def __init__(self, phone, key, label, request_limit=1):
        self.host, self.port, _ = endpoint(phone, phone=True)
        if not proto.valid_label(label):
            raise ToolError("label must match the wire label rule (1 to 24 characters)")
        self.key, self.label, self.epoch = key, label, None
        self.request_limit = request_limit
        self.lead_label = None
        self.lead_label_source = None
        self.label_epoch = None

    def send(self, method, target, body=b"", signed=True):
        headers = {"Host": "localhost", "Accept-Encoding": "identity", "Connection": "close",
                   "X-Link-Proto": str(proto.PROTO)}
        if method == "GET" and "/work?" in target:
            headers[proto.NOTEBOOK_CONTEXT_HEADER] = "1"
        if method == "POST":
            headers["Content-Type"] = "application/json"
        nonce = os.urandom(proto.NONCE_BYTES)
        if signed:
            headers.update(
                {
                    "X-Link-Pc": proto.pc_id(self.key),
                    "X-Link-Nonce": nonce.hex(),
                    "X-Link-Mac": proto.request_mac(self.key, self.epoch, method, target, "", nonce, body),
                }
            )
        deadline = time.monotonic() + self.request_limit
        connection = http.client.HTTPConnection(self.host, self.port, timeout=self.request_limit)
        connection.response_class = lambda sock, **kw: BoundedResponse(sock, deadline=deadline, **kw)
        try:
            connection.request(method, target, body=body, headers=headers)
            with connection.getresponse() as response:
                fields = response.getheaders()
                if len(fields) > 40 or sum(len(k) + len(v) for k, v in fields) > 8000:
                    raise ToolError("reply headers too large")
                if response.getheader("Content-Encoding") not in (None, "identity"):
                    raise ToolError("compressed reply refused")
                if response.status == 204 and response.getheader("Content-Length", "0") != "0":
                    raise RetryError("Invalid phone reply; waiting to retry")
                raw = response.read(proto.WORK_REPLY_LIMIT + 1)
                if time.monotonic() >= deadline:
                    raise TimeoutError
                if len(raw) > proto.WORK_REPLY_LIMIT:
                    raise ToolError("reply body too large")
                if response.length:
                    raise OSError("incomplete reply")
                if signed:
                    macs = [v for k, v in fields if k.lower() == "x-link-mac"]
                    if response.status == 401 and not raw and not macs:
                        raise RejectedError("signed request refused")
                    expected = proto.reply_mac(
                        self.key, nonce, response.status, response.getheader("Content-Range", ""), raw
                    )
                    if len(macs) != 1 or not proto.same_mac(macs[0], expected):
                        raise ToolError("reply signature missing or wrong; stopped")
                return response.status, checked_reply(target, response.status, raw)
        finally:
            connection.close()

    def hello(self):
        """Read the unsigned protocol greeting and current signing epoch."""
        self.label_epoch = None  # Reconfirm with a signed reply, even for the same epoch.
        status, value = self.send("GET", "/v1/hello", signed=False)
        if status == 429 or status >= 500:
            raise RetryError("Phone hello unavailable; waiting to retry")
        if status != 200:
            raise ToolError("hello refused")
        epoch = proto.unhex(value.get("epoch"), proto.EPOCH_BYTES)
        if (
            set(value) != {"proto", "label", "epoch"}
            or type(value.get("proto")) is not int
            or value.get("proto") not in (1, proto.PROTO)
            or epoch is None
            or not proto.valid_label(value.get("label"))
        ):
            raise RetryError("Invalid phone reply; waiting to retry")
        previous = self.known_epoch
        self.epoch = self.known_epoch = epoch
        if previous is not None and previous != epoch and self.on_new_epoch is not None:
            try:
                self.on_new_epoch(epoch)
            except BaseException:
                self.epoch = None
                self.known_epoch = previous  # the restart was not handled: report it again next time
                raise

    def status(self, lease=None, tokens=None, tps=None, error=None, state=None):
        """Publish liveness and optional speed without claiming GPU hardware."""
        payload = dict(
            state=state or ("error" if error else "busy" if lease else "ready"),
            lease=lease,
            copied=None,
            total=None,
            gpu=None,
            tokens=tokens,
            tps=tps,
            error=error,
        )
        confirmed = self.epoch is not None and self.label_epoch == self.epoch
        if confirmed:
            label = self.lead_label_source() if self.lead_label_source is not None else self.lead_label
            if label is not None and not proto.valid_model_label(label):
                raise ToolError("invalid lead model label")
            payload["lead_label"] = label
        # send() authenticates the reply before capability state can change.
        status, value = self.send("POST", "/v1/status", proto.dumps(payload))
        if status == 200:
            if value.get("proto") == proto.PROTO:
                self.label_epoch = self.epoch
            elif confirmed:
                self.label_epoch = None
                raise ToolError("phone protocol confirmation disappeared; stopped")
        return status, value

    def app_control(self):
        """Fetch the launcher's pairing control key over the signed link.

        send() verifies the reply MAC before the body is trusted. An old phone host
        without this route, or any refusal, raises ToolError; the key is never logged.
        """
        status, value = self.send("GET", "/v1/app-control")
        if status != 200:
            raise ToolError("phone app pairing key unavailable")
        return value["key"]

    def enrol_request(self):
        """Build one complete request for the owner's developer command stdin."""
        body = proto.dumps({"pc_label": self.label, "key": self.key.hex()})
        return (
            b"POST /v1/enrol HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
            + f"Content-Length: {len(body)}\r\nConnection: close\r\n\r\n".encode("ascii")
            + body
        )


class LanePC(PC):
    """Independent signed connection state for one additional computer answer lane."""

    def __init__(self, phone, key, label, pane, request_limit=1):
        if pane not in ("g1", "g2", "g3"):
            raise ToolError("invalid computer pane")
        super().__init__(phone, key, label, request_limit)
        self.pane = pane

    def send(self, method, target, body=b"", signed=True):
        if method == "GET" and target.startswith("/v1/work?"):
            target = f"/v1/lanes/{self.pane}/work?" + target.split("?", 1)[1]
        return super().send(method, target, body, signed)

    def status(self, lease=None, tokens=None, tps=None, error=None, state=None):
        payload = {
            "state": state or ("error" if error else "busy" if lease else "ready"),
            "lease": lease, "copied": None, "total": None, "gpu": None,
            "tokens": tokens, "tps": tps, "error": error,
        }
        return self.send("POST", f"/v1/lanes/{self.pane}/status", proto.dumps(payload))


def _stall_seconds():
    """Seconds with no new stream bytes, after the first event, before the server counts as stalled.

    Clamped to 1..30 s (30 s is the wait for the first data: event); an unreadable value uses the 12 s default.
    """
    try:
        value = float(os.environ.get("OPOS_GPU_LINK_STALL_SECONDS", "12"))
    except ValueError:
        return 12.0
    if value != value:  # NaN
        return 12.0
    return min(max(value, 1.0), 30.0)


class ModelTurnQueue:
    """Admit one bounded generation request at a time in arrival order."""

    def __init__(self):
        self.condition = threading.Condition()
        self.waiting = deque()
        self.active = None

    def acquire(self, phone, stop):
        ticket = object()
        with self.condition:
            self.waiting.append((ticket, phone))
            while not stop.is_set():
                if self.active is None and self.waiting[0][0] is ticket:
                    self.waiting.popleft()
                    self.active = ticket
                    return ticket
                self.condition.wait(0.1)
            self.waiting = deque(entry for entry in self.waiting if entry[0] is not ticket)
            self.condition.notify_all()
            return None

    def release(self, ticket):
        with self.condition:
            if self.active is ticket:
                self.active = None
                self.condition.notify_all()

    def waiting_phones(self):
        with self.condition:
            return tuple(phone for _, phone in self.waiting)


class ServerSource:
    """Read bounded SSE in a worker so phone status continues during server waits."""

    # Before the first data: event the server may still be reading a long resume prefix, so it gets
    # the full 30 s. Once events are flowing, a quiet stream is a stall: STALL_SECONDS ends the read and
    # the answer pauses and resumes like a crash (error code "server"), instead of waiting 30 s.
    FIRST_BYTE_SECONDS = 30

    def __init__(self, job, url, model, retry_budget=None, *, scheduler=None, phone=None, backend=LLAMACPP):
        self.backend = backend
        self.host, self.port, self.url = endpoint(url)
        self.model, self.job = model, job
        self.scheduler, self.phone = scheduler, phone
        self.lock, self.stop = threading.Lock(), threading.Event()
        self.data = job["partial"].encode()
        self.partial_bytes = len(self.data)
        self.done, self.finish, self.tokens, self.error = False, "stop", None, False
        self.prior_tokens, self.turn_tokens = 0, None
        self.error_code = "server"
        self.guard_enabled = os.environ.get("OPOS_GPU_LINK_GUARD", "1") != "0"
        self.retry_budget = retry_budget if retry_budget is not None else GuardRetryBudget()
        self.seed, self.safer_sampling = self.retry_budget.begin(job)
        self.guard_reason = self.attempt_reason = None
        self.guard = None
        self.sock = None
        self.worker = threading.Thread(target=self._run, name="model-stream", daemon=True)
        self.worker.start()

    def snapshot(self):
        """Take a consistent copy of the reader state."""
        with self.lock:
            return (
                self.data,
                self.done,
                self.finish,
                self.tokens if self.tokens is not None else len(self.data[self.partial_bytes :].decode().split()),
                self.error,
            )

    def _event(self, value):
        if "model" in value and value["model"] != self.model:
            raise ToolError("wrong model in server stream")
        choices = value.get("choices") or []
        if choices:
            choice = choices[0]
            piece = (choice.get("delta") or {}).get("content") or ""
            if not isinstance(piece, str):
                raise ToolError("invalid server stream")
            with self.lock:
                if self.guard is not None:
                    self.attempt_reason = self.guard.feed(piece)
                    self.generated_bytes += len(clean(piece).encode())
                    self.data = cut(clean(self.guard.safe_text).encode(), proto.MAX_ANSWER_BYTES)
                    if self.attempt_reason is None and self.generated_bytes > proto.MAX_ANSWER_BYTES:
                        self.attempt_reason = "runaway_length"
                    if self.attempt_reason:
                        self.guard_reason = self.attempt_reason
                        return True
                    if choice.get("finish_reason"):
                        self.finish = "length" if choice["finish_reason"] == "length" else "stop"
                else:
                    cleaned = clean(piece).encode()
                    room = proto.MAX_ANSWER_BYTES - len(self.data)
                    self.data += cut(cleaned, room)
                    if len(cleaned) >= room:
                        self.finish = "length"
                        return True
                    if choice.get("finish_reason"):
                        self.finish = "length" if choice["finish_reason"] == "length" else "stop"
        usage = value.get("usage") or {}
        tokens = usage.get("completion_tokens")
        if type(tokens) is int and 0 <= tokens <= proto.MAX_WHOLE:
            with self.lock:
                self.turn_tokens = tokens
                if self.prior_tokens is not None:
                    self.tokens = min(proto.MAX_WHOLE, self.prior_tokens + tokens)
        return False

    def _read(self, response):
        total, ended, flowing = 0, False, False
        turn_started, streamed_chars = None, 0
        while not self.stop.is_set():
            line = response.readline(65537)
            if self.stop.is_set():
                return  # closed while blocked: ignore late bytes
            if not flowing and line.startswith(b"data:"):
                # The first data event (text or hidden thinking): the model is generating, so a
                # quiet stream from here on is a stall. Comments and blank lines do not count.
                flowing = True
                with self.lock:
                    if self.sock is not None:
                        self.sock.settimeout(_stall_seconds())
            total += len(line)
            if len(line) > 65536 or total > 2 * 1024 * 1024:
                raise ToolError("server stream too large")
            if not line:
                if not ended:
                    raise ToolError("server stream ended early")
                return
            if not line.startswith(b"data:"):
                continue
            data = line[5:].strip()
            if data == b"[DONE]":
                if not ended:
                    raise ToolError("server stream ended early")
                return
            value = json.loads(data)
            if self._event(value):
                return
            ended = ended or any(c.get("finish_reason") for c in (value.get("choices") or []))
            if self.scheduler is not None and not ended:
                streamed_chars += sum(len((c.get("delta") or {}).get("content") or "")
                                      for c in (value.get("choices") or []))
                if not streamed_chars:
                    continue
                now = time.monotonic()
                if turn_started is None:
                    turn_started = now
                if self.scheduler.waiting_phones() and (streamed_chars >= 256 or now - turn_started >= 2):
                    with self.lock:
                        self.finish = "length"
                    return

    def _stream_once(self, prefix):
        """Own exactly one request; a guard return closes it before any retry."""
        def attach_socket(wire):
            with self.lock:
                self.sock = wire
                stopped = self.stop.is_set()
            if stopped and wire is not None:
                try:
                    wire.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass

        prompt = self.job.get("notebook_context") or self.job["question"]
        messages = default_system_message([{"role": "user", "content": prompt}])
        if prefix:
            messages.append({"role": "assistant", "content": prefix})
        body = {"model": self.model, "messages": messages, "stream": True, "stream_options": {"include_usage": True}}
        if self.scheduler is not None:
            body["max_tokens"] = MULTI_TURN_TOKENS
        sampling = self.job.get("sampling", {})
        for name in ("temperature", "top_p", "repeat_penalty"):
            if name in sampling:
                body[name] = sampling[name]
        if self.guard_enabled:
            body["seed"] = self.seed
            if self.safer_sampling:
                body.update(temperature=min(sampling.get("temperature", 1.0), GUARD_RETRY_TEMPERATURE),
                            top_p=GUARD_RETRY_TOP_P,
                            repeat_penalty=max(sampling.get("repeat_penalty", 1.0), GUARD_RETRY_REPEAT_PENALTY))
        effort = os.environ.get("OPOS_GPU_LINK_REASONING_EFFORT", "none").strip()
        if effort and effort != "default":
            body["reasoning_effort"] = effort  # "none": skip hidden thinking so text starts in about a second
        try:
            with self.backend.stream(self.host, self.port, self.url, body, server_auth_headers(),
                                     self.stop.is_set, attach_socket, self.FIRST_BYTE_SECONDS) as response:
                if response is not None:
                    self._read(response)
        except StreamError as error:
            raise ToolError(str(error)) from error

    @staticmethod
    def _new_salad():
        """A fresh background word-salad judge, or None when unconfigured/disabled."""
        judge = gpu_link_salad.default_judge()
        return gpu_link_salad.BackgroundSalad(judge) if judge is not None else None

    def _run(self):
        try:
            turns, empty_turns = 0, 0
            with self.lock:
                self.guard = GuardState(initial_text=self.data.decode(), max_bytes=proto.MAX_ANSWER_BYTES,
                                        salad=self._new_salad()) if self.guard_enabled else None
                self.generated_bytes = len(self.data)
                self.prior_tokens, self.turn_tokens = 0, None
            while not self.stop.is_set():
                with self.lock:
                    prefix = self.guard.text if self.guard is not None else self.data.decode()
                    self.attempt_reason = None
                    self.tokens, self.turn_tokens, self.finish = None, None, "stop"
                ticket = self.scheduler.acquire(self.phone, self.stop) if self.scheduler is not None else None
                if self.scheduler is not None and ticket is None:
                    return
                try:
                    self._stream_once(prefix)
                finally:
                    if ticket is not None:
                        self.scheduler.release(ticket)
                if self.stop.is_set():
                    return
                with self.lock:
                    reason = self.attempt_reason
                    answer = self.guard.text if self.guard is not None else self.data.decode()
                    grew = len(answer.encode()) > len(prefix.encode())
                    at_cap = (self.generated_bytes >= proto.MAX_ANSWER_BYTES if self.guard is not None
                              else len(self.data) >= proto.MAX_ANSWER_BYTES)
                    more = self.scheduler is not None and self.finish == "length" and not at_cap
                if self.guard is not None and reason is None and not more:
                    reason = self.guard.feed("", final=True)
                    if self.stop.is_set():
                        return
                    with self.lock:
                        self.data = cut(clean(self.guard.safe_text).encode(), proto.MAX_ANSWER_BYTES)
                if reason:
                    with self.lock:
                        self.guard_reason = reason
                if reason is None:
                    if more:
                        empty_turns = 0 if grew else empty_turns + 1
                        if turns >= MULTI_MAX_TURNS or empty_turns >= MULTI_EMPTY_TURNS:
                            with self.lock:
                                self.error = True
                            return
                        with self.lock:
                            if self.prior_tokens is not None and self.turn_tokens is not None:
                                self.prior_tokens = min(proto.MAX_WHOLE, self.prior_tokens + self.turn_tokens)
                            else:
                                self.prior_tokens = None
                        turns += 1
                        continue
                    return
                seed = self.retry_budget.retry()
                if seed is None:
                    with self.lock:
                        self.error, self.error_code = True, "garbled"
                    return
                self.seed, self.safer_sampling = seed, True
                turns, empty_turns = 0, 0
                with self.lock:
                    # Kept text has no token count of its own; None makes snapshot() estimate from words.
                    self.prior_tokens = None if len(self.data) > self.partial_bytes else 0
                    self.turn_tokens, self.tokens = None, None
                    self.guard = GuardState(initial_text=self.data.decode(), max_bytes=proto.MAX_ANSWER_BYTES,
                                            salad=self._new_salad()) if self.guard_enabled else None
                    self.generated_bytes = len(self.data)
        except (OSError, ValueError, ToolError, http.client.HTTPException, KeyError, TypeError, AttributeError):
            with self.lock:
                self.error = not self.stop.is_set()
        finally:
            with self.lock:
                self.done = True

    def close(self):
        """Interrupt the read and join the worker before returning."""
        self.stop.set()
        with self.lock:
            sock = self.sock
        if sock is not None:
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass  # The reader may already have closed its connection.
        self.worker.join(4)
        # A normal Stop must not become a server failure or tear down the phone session just
        # because this reader has not observed the socket shutdown yet. The shutdown above
        # ends generation at the server; late bytes are ignored because stop is set.


# Transport stalls can resume from acknowledged text; owned MLX process exits are terminal.
RECOVERABLE_ERRORS = frozenset({"server"})
RECOVERY_MIN_HOLD = 3.0       # long enough for the phone to see two lease-less statuses and pause
RECOVERY_MAX_HOLD = 180.0     # then ask for the work again even if no readiness probe said so
RECOVERY_TRIES = 3            # recoveries in a row with no new acknowledged text before failing


class AnswerWorker:
    """Poll phone work and relay model output one step at a time."""

    def __init__(
        self, pc, source, rate=4, emit=print, show_text=False, clock=time.monotonic, give_up_after=300,
        server_ready=None, gate_idle_work=False,
    ):
        if not math.isfinite(rate) or not 0 < rate <= 4:
            raise ToolError("rate must be greater than zero and at most 4")
        self.pc, self.source_factory, self.rate = pc, source, rate
        self.emit, self.show_text, self.clock = emit, show_text, clock
        self.job, self.source = None, None
        self.offset, self.next_post, self.next_status, self.next_poll = 0, 0, 0, 0
        if not math.isfinite(give_up_after) or give_up_after < 0:
            raise ToolError("give-up-after must be finite and nonnegative")
        self.give_up_after = give_up_after
        self.failed_since, self.last_failure_line = None, None
        self.post_failed_since = None
        self.retry_at, self.pending = 0, None
        self.started = clock()
        self.stop_event = None
        self.server_ready = server_ready
        self.gate_idle_work, self.idle_ready = gate_idle_work, False
        self.before_step = None
        self.last_status_message = None
        self.holding_since, self.next_ready_check = None, 0
        self.recovery = None  # (question, tries, acknowledged bytes) of the answer last held

    def _check_stop(self):
        if self.stop_event is not None and self.stop_event.is_set():
            raise StopRequested

    def close(self):
        """Drop generation; the phone keeps its acknowledged partial text."""
        if self.source is not None:
            self.source.close()
        self.source, self.job, self.pending = None, None, None
        self.post_failed_since = None
        if self.gate_idle_work:
            self.idle_ready = False
            self.next_status = 0

    def _request(self, send):
        """Repeat the same operation once after an epoch change, with a fresh nonce."""
        try:
            self._check_stop()
            return send()
        except RejectedError:
            previous = self.pc.epoch
            self._check_stop()
            self.pc.hello()
            if previous == self.pc.epoch:
                raise ToolError("saved key not accepted; use owner recovery on the phone") from None
            try:
                self._check_stop()
                return send()
            except RejectedError:
                raise RetryError("Phone epoch renewed; waiting to retry") from None

    def _exchange(self, method, target, body=b""):
        return self._accepted(self._request(lambda: self.pc.send(method, target, body)))

    def _accepted(self, reply):
        status, value = reply
        if status >= 500:
            raise RetryError("Phone server error; waiting to retry")
        if status == 429 or status == 400 and value.get("error") == "state":
            raise RetryError("Phone service unavailable; waiting to retry")
        self.failed_since = None
        if self.post_failed_since is None:
            self.last_failure_line = None
        return status, value

    def _send_status(self, lease=None, tokens=None, tps=None, error=None, state=None):
        self._check_stop()
        return self._accepted(self._request(lambda: self.pc.status(lease, tokens, tps, error, state)))

    def _failure(self, line):
        now = self.clock()
        if self.failed_since is None:
            self.failed_since = now
        start = min(value for value in (self.failed_since, self.post_failed_since) if value is not None)
        if self.give_up_after and now - start >= self.give_up_after:
            raise GiveUpError("Phone exchanges failed too long; stopped")
        if self.last_failure_line is None or now - self.last_failure_line >= 30:
            self.emit(line)
            self.last_failure_line = now
        self.retry_at = now + 1

    def _status(self):
        tokens, tps = None, None
        if self.source:
            data, _, _, tokens, error = self.source.snapshot()
            code = getattr(self.source, "error_code", "server")
            garbled = code == "garbled" or getattr(self.source, "drain_garbled", False)
            draining = error and garbled and (self.offset < len(data) or self.pending is not None)
            if (error and not draining and code in RECOVERABLE_ERRORS
                    and not getattr(self.source, "terminal_crash", False) and self._hold_for_recovery()):
                return
            if error and not draining:
                self._send_status(self.job["lease"], error=code)
                self.emit("Answer stopped: chat-completions server error")
                self.recovery = None  # the answer has ended; a new run gets a fresh budget
                self.close()
                return
            if tokens is not None:
                tps = min(100000, round(tokens / max(0.001, self.clock() - self.started), 3))
        warming = self.source is not None and getattr(self.source, "warming", False)
        if self.job is None and self.gate_idle_work:
            self.idle_ready = self.holding_since is None and self._server_available()
        state = "loading" if warming or self.job is None and (
            self.holding_since is not None or self.gate_idle_work and not self.idle_ready
        ) else None
        status, value = self._send_status(self.job["lease"] if self.job else None, tokens, tps, state=state)
        if status == 404 and self.job and value.get("error") == "lease":
            self.recovery = None
            self.close()
            self.emit("Lease ended; polling again")
            self._status()
            return
        if status != 200:
            raise ToolError("status refused")
        self.next_status = self.clock() + 1
        if self.job and value.get("cancel") == self.job["lease"]:
            self.recovery = None
            self.close()
            self.emit("Answer cancelled by phone")
        else:
            if state == "loading":
                message = "Status warming"
            elif self.job:
                message = "Status busy"
            else:
                available = self.idle_ready if self.gate_idle_work else self._server_available()
                message = "Status ready" if available else "Status unavailable"
            if message != self.last_status_message:
                self.emit(message)
                self.last_status_message = message

    def _server_available(self):
        try:
            return self.server_ready is None or bool(self.server_ready())
        except Exception:
            return False

    def _hold_for_recovery(self):
        """Give the lease back without an error so the phone pauses the answer and keeps its text."""
        question, offset = self.job["question"], self.offset
        tries = 1
        if self.recovery is not None and self.recovery[0] == question and offset == self.recovery[2]:
            tries = self.recovery[1] + 1
        if tries > RECOVERY_TRIES:
            self.recovery = None
            return False
        self.recovery = (question, tries, offset)
        self.close()
        self.holding_since, self.next_ready_check = self.clock(), 0
        self.next_status = 0
        self.emit("Answer held: model server recovering")
        return True

    def _recovered(self):
        """True once a held answer may be asked for again."""
        if self.holding_since is None:
            return True
        now = self.clock()
        held = now - self.holding_since
        if held < RECOVERY_MIN_HOLD or now < self.next_ready_check:
            return False
        ready = held >= RECOVERY_MAX_HOLD
        if not ready:
            try:
                ready = self._server_available()
            finally:
                # Counted from the end of the probe: a hung server makes the probe itself slow.
                self.next_ready_check = self.clock() + 1
        if ready:
            self.holding_since = None
            self.emit("Checking held answer again")
        return ready

    def _work(self):
        self._check_stop()
        status, job = self._exchange("GET", "/v1/work?wait=0")
        self._check_stop()
        self.next_poll = self.clock() + 0.25
        if status == 204:
            return
        if status != 200:
            raise ToolError("work poll refused")
        self.job, self.offset = job, len(job["partial"].encode())
        if self.recovery is not None and (self.recovery[0] != job["question"] or self.offset < self.recovery[2]):
            self.recovery = None  # a different or restarted answer starts with a fresh budget
        self.source = self.source_factory(job)
        self.started, self.next_status = self.clock(), 0
        self.emit(f"Work received; partial {self.offset} bytes")
        if self.show_text:
            self.emit("Question: " + json.dumps(clean(job["question"]), ensure_ascii=False))

    def _post_reply(self, raw, piece, data):
        """Keep the pending post and its failure window until its reply is accepted."""
        try:
            self._check_stop()
            status, value = self._exchange("POST", f"/v1/runs/{self.job['lease']}/text", raw)
            if status in (409, 413) and "stored" in value:
                stored = value["stored"]
                if stored > len(data) or cut(data, stored) != data[:stored]:
                    raise RetryError("Invalid stored byte offset; waiting to retry")
            if status == 200 and value["acked"] != self.offset + len(piece):
                raise RetryError("Invalid text acknowledgement; waiting to retry")
            return status, value
        except (OSError, http.client.HTTPException):
            if self.post_failed_since is None:
                self.post_failed_since = self.clock()
            raise

    def _post(self):
        self._check_stop()
        data, done, finish, _, error = self.source.snapshot()
        self._check_stop()
        garbled = error and (getattr(self.source, "error_code", "server") == "garbled"
                             or getattr(self.source, "drain_garbled", False))
        if error and self.pending is None and (not garbled or self.offset >= len(data)):
            self.next_status = 0
            return
        if self.offset > len(data):
            raise ToolError("stored offset exceeds buffered answer")
        if self.pending is None:
            piece = cut(data[self.offset :], 1024)
            final = done and not error and self.offset + len(piece) == len(data)
            if not piece and not final:
                return
            if final:
                self._status()  # Store the last speed before the final post.
                if self.job is None:
                    return
            raw = proto.dumps(
                dict(offset=self.offset, text=piece.decode(), done=final, finish=finish if final else None)
            )
            self.pending = raw, piece, final
        raw, piece, final = self.pending
        status, value = self._post_reply(raw, piece, data)
        self.pending = None
        if status == 200:
            self.post_failed_since = None
            self.last_failure_line = None
        self.next_post = self.clock() + 1 / self.rate
        if status in (409, 413) and "stored" in value:
            self.offset = value["stored"]
            self.emit(f"Offset recovered; stored {self.offset} bytes")
        elif status == 404:
            self.close()
            self.emit("Lease ended; polling again")
        elif status == 200:
            self.offset += len(piece)
            self.emit(f"Text acknowledged; {self.offset} bytes" + ("; final" if final else ""))
            if self.show_text:
                self.emit("Text: " + json.dumps(piece.decode(), ensure_ascii=False))
            if final:
                self.recovery = None
                self.close()
        else:
            raise ToolError("text post refused")

    def step(self):
        """Perform bounded work; callers close this object even after a failure."""
        self._check_stop()
        try:
            if self.clock() < self.retry_at:
                if self.job is not None and self.pc.epoch is not None and self.clock() >= self.next_status:
                    self.next_status = self.clock() + 1
                    self._status()
                return
            if self.pc.epoch is None:
                self.pc.hello()
                if self.failed_since is None:
                    self.emit("Hello accepted")
            if self.clock() >= self.next_status:
                self._status()
            held = self.holding_since is not None
            if (self.job is None and self.clock() >= self.next_poll
                    and (held or not self.gate_idle_work or self.idle_ready) and self._recovered()):
                self._check_stop()
                self._work()
            if self.job is not None and self.clock() >= self.next_post:
                self._check_stop()
                self._post()
        except RetryError as err:
            self._failure(str(err))
        except (OSError, http.client.HTTPException):
            garbled = (self.source is not None and
                       (getattr(self.source, "error_code", None) == "garbled"
                        or getattr(self.source, "drain_garbled", False)))
            if not garbled:
                self.close()
            self.pc.epoch = None
            self.next_status = 0
            self._failure("Phone unreachable; waiting to retry")

    def run(self, stop):
        """Retry bounded failures until stopped or the consecutive window expires."""
        self.stop_event = stop
        try:
            while not stop.is_set():
                if self.before_step is not None:
                    self.before_step()
                    self._check_stop()
                self.step()
                wake_at = self.retry_at
                if self.job is not None and self.pc.epoch is not None:
                    wake_at = min(wake_at, self.next_status)
                stop.wait(max(0.05, wake_at - self.clock()))
        except StopRequested:
            pass
        finally:
            self.close()


if __name__ == "__main__":
    raise SystemExit("Start opos_gpu_link.py so the computer's permission and protected key storage are enforced.")
