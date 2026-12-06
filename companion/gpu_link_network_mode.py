# SPDX-License-Identifier: Apache-2.0
"""Selected Play phone transport; no USB bridge is involved."""
from __future__ import annotations

import http.client
import ipaddress
import os
import re
import ssl
import struct
import threading
import time
from dataclasses import dataclass
from typing import Protocol

import gpu_link_network_discovery as discovery
import gpu_link_network_pin as pinning
import gpu_link_play_enrol as enrolment
import gpu_link_play_pair as pair
import gpu_link_worker as worker
from opos import gpu_link_proto as proto

# Chosen HTTP path and store mapping for gpu_link_play_pair.VERSION.
ENROL_PATH = "/v1/play/enrol"
PAIRING_VERSION = 1
# Match gpu_link_worker.PC's default per-request timeout.
REQUEST_LIMIT = 1


@dataclass(frozen=True)
class NetworkPairing:
    instance_id: str
    address: str
    port: int
    pin: str
    computer_id: str
    key_ref: str


class PairingSaver(Protocol):
    def save(self, pairing: NetworkPairing, key: bytes) -> None: ...
    def load(self, pin: str, address: str, port: int) -> tuple[NetworkPairing, bytes] | None: ...
    def forget(self, pin: str) -> bool: ...


def checked_address(address: str, port: int, subnets: tuple[discovery.LocalSubnet, ...]) -> str:
    if type(port) is not int or not 1 <= port <= 65535 or discovery.eligible_address(address, subnets) is None:
        raise worker.ToolError("phone address must be on an eligible local network")
    return address


def host_header(address: str, port: int) -> str:
    literal = ipaddress.ip_address(address)
    if literal.version == 6:
        return f"[{literal.compressed.split('%', 1)[0]}]:{port}"
    return f"{literal.compressed}:{port}"


class PinStoreSaver:
    """The pin-key store commits the key atomically; address is a fresh hint."""

    def __init__(self, store: pinning.PinKeyStore):
        self.store = store

    def save(self, pairing: NetworkPairing, key: bytes) -> None:
        if pairing.computer_id != proto.pc_id(key) or pairing.key_ref != pairing.pin or pairing.instance_id != pairing.pin:
            raise worker.ToolError("pairing identity mismatch")
        self.store.save(pinning.PairingRecord(pairing.instance_id, pairing.pin, key, PAIRING_VERSION))

    def load(self, pin: str, address: str, port: int) -> tuple[NetworkPairing, bytes] | None:
        record = self.store.load(pin)
        if record is None:
            return None
        if record.pairing_version != PAIRING_VERSION or record.instance_id != pin:
            raise pinning.CorruptPairingError("Unsupported saved Play pairing")
        return (NetworkPairing(record.instance_id, address, port, pin,
                               proto.pc_id(record.key), pin), record.key)

    def forget(self, pin: str) -> bool:
        return self.store.forget(pin)


class SelectedCandidate:
    """One owner-selected TLS connection and its observed leaf fingerprint."""

    def __init__(self, address: str, port: int, subnets,
                 connection_factory=http.client.HTTPSConnection):
        self.address = checked_address(address, port, subnets)
        self.port = port
        self._client = None
        self._lock = threading.RLock()
        self._pairing_deadline = None
        self._closed = False
        self._connection = connection_factory(
            address, port, timeout=REQUEST_LIMIT, context=pinning.client_context())
        try:
            self._connection.connect()
            self._connection.auto_open = False  # An attempt may never reconnect.
            sock = self._connection.sock
            leaf = sock.getpeercert(binary_form=True)
            if sock.version() != "TLSv1.3" or not leaf:
                raise ssl.SSLError("candidate TLS certificate unavailable")
            self.pin = pair.cert_fingerprint(leaf).hex()
        except BaseException:
            self.close()
            raise
        self.instance_id = self.pin

    def close(self):
        with self._lock:
            if self._closed:
                return
            self._closed = True
            sock = self._connection.sock
            if sock is not None:
                try:
                    sock.shutdown(2)
                except OSError:
                    pass
            if self._client is not None:
                self._client.cancel()
            self._connection.close()

    def cancel(self):
        """Cancel an attempt, including a receive blocked on the phone owner."""
        self.close()

    def _check_deadline(self):
        if self._pairing_deadline is not None and time.monotonic() >= self._pairing_deadline:
            self.close()
            raise enrolment.EnrolmentError("pairing deadline expired")

    def _send(self, step, fields):
        if isinstance(fields, bytes):
            fields = (fields,)
        body = b"".join(map(pair.frame, (pair.VERSION, step.encode("ascii"), *fields)))
        sock = self._connection.sock
        if sock is None:
            raise enrolment.EnrolmentError("candidate connection closed")
        sock.settimeout(REQUEST_LIMIT)
        self._connection.request("POST", ENROL_PATH, body, {
            "Host": host_header(self.address, self.port),
            "Content-Type": "application/octet-stream",
            "Accept-Encoding": "identity",
        })

    def _receive(self, steps, sizes, deadline=None):
        # F(x) uses a u32 length. Limit the body to the largest expected transcript.
        header_size = struct.calcsize(">I")
        limit = sum(header_size + size for size in (len(pair.VERSION), max(map(len, steps)), *sizes))
        if deadline is None:
            deadline = time.monotonic() + REQUEST_LIMIT
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise enrolment.EnrolmentError("pairing deadline expired")
        with self._lock:
            sock = self._connection.sock
            if sock is None or self._closed:
                raise enrolment.EnrolmentError("candidate connection closed")
            sock.settimeout(remaining)
        self._connection.response_class = lambda sock, **kw: worker.BoundedResponse(sock, deadline=deadline, **kw)
        with self._connection.getresponse() as response:
            closes = response.will_close
            if (response.status != 200 or response.chunked or response.length is None
                    or response.length > limit or len(response.headers.get_all("Content-Length", [])) != 1
                    or response.getheader("Content-Encoding") not in (None, "identity")):
                raise enrolment.EnrolmentError("invalid enrolment reply")
            raw = response.read()
        fields = []
        for _ in range(2 + len(sizes)):
            if len(raw) < header_size:
                raise enrolment.EnrolmentError("incomplete enrolment frame")
            size, = struct.unpack_from(">I", raw)
            field, raw = raw[header_size:header_size + size], raw[header_size + size:]
            if len(field) != size:
                raise enrolment.EnrolmentError("incomplete enrolment field")
            fields.append(field)
        version, step, *values = fields
        if (raw or version != pair.VERSION or step not in steps or tuple(map(len, values)) != sizes
                or (closes and step != b"phone-declined")):
            raise enrolment.EnrolmentError("unexpected enrolment frame")
        return step.decode("ascii"), values

    def enrol(self, saver: PairingSaver, label: bytes):
        """Commit and reveal, then return the code and its attempt token."""
        if self._client is not None:
            raise enrolment.EnrolmentError("candidate already used")
        try:
            if saver.load(self.pin, self.address, self.port) is not None:
                raise worker.ToolError("Forget this phone on this computer before pairing again")

            def save(cert_fp, instance_id, key, version):
                if cert_fp.hex() != self.pin or instance_id != self.instance_id or version.encode("ascii") != pair.VERSION:
                    raise worker.ToolError("candidate identity changed")
                saver.save(NetworkPairing(instance_id, self.address, self.port, self.pin,
                                          proto.pc_id(key), self.pin), key)

            self._client = enrolment.Enrolment(self._send, save, self.close)
            self._client.start(self.instance_id, bytes.fromhex(self.pin), label)
            _, values = self._receive((b"challenge",), (pair.REQUEST_ID_BYTES, pair.SECRET_BYTES))
            return self._client.challenge(*values)
        except BaseException:
            self.close()
            raise

    def codes_match(self, attempt):
        with self._lock:
            if self._client is None or self._closed:
                raise enrolment.EnrolmentError("no enrolment attempt")
            self._check_deadline()
            self._client.codes_match(attempt)

    def codes_do_not_match(self, attempt):
        with self._lock:
            if self._client is None or self._closed:
                raise enrolment.EnrolmentError("no enrolment attempt")
            self._client.codes_do_not_match(attempt)

    def receive(self, pairing_deadline=None):
        """Read a pending reply; Reveal requires an absolute time.monotonic() deadline."""
        with self._lock:
            if self._client is None or self._closed:
                raise enrolment.EnrolmentError("no enrolment attempt")
            if self._client.state == "comparison" and self._client.approved:
                raise enrolment.EnrolmentError("no pending enrolment response")
            if self._client.state == "comparison" and pairing_deadline is None:
                raise enrolment.EnrolmentError("pairing deadline required")
            if self._pairing_deadline is None and pairing_deadline is not None:
                self._pairing_deadline = pairing_deadline
            if self._client.state != "phone-ready":
                self._check_deadline()
            steps = {
                "comparison": (b"phone-approved", b"phone-declined"),
                "phone-confirm": (b"phone-confirm",),
                "phone-ready": (b"phone-ready",),
            }.get(self._client.state)
            if not steps:
                raise enrolment.EnrolmentError("no pending enrolment response")
        try:
            deadline = self._pairing_deadline
            if steps == (b"phone-ready",):
                deadline = time.monotonic() + REQUEST_LIMIT
            elif steps == (b"phone-confirm",):
                deadline = min(time.monotonic() + REQUEST_LIMIT, deadline) if deadline is not None else None
            step, (tag,) = self._receive(steps, (pair.SECRET_BYTES,), deadline)
            with self._lock:
                if self._closed:
                    raise enrolment.EnrolmentError("enrolment cancelled")
                if self._client.state != "phone-ready":
                    self._check_deadline()
                self._client.receive(step, tag)
                if self._client.state == "complete":
                    self._connection.close()
                return step
        except BaseException:
            self.close()
            raise


class PinnedConnection(http.client.HTTPSConnection):
    def __init__(self, address, port, expected_pin, timeout):
        super().__init__(address, port, timeout=timeout, context=pinning.client_context())
        self.expected_pin = expected_pin

    def connect(self):
        super().connect()
        try:
            pinning.verify_leaf(self.sock, self.expected_pin)
        except BaseException:
            self.close()
            raise


class NetworkPC(worker.PC):
    """Worker-compatible signed transport, with a fresh pinned TLS connection per request."""

    connection_header = "close"
    _check_address = staticmethod(checked_address)

    def __init__(self, pairing: NetworkPairing, key: bytes, label: str, subnets, request_limit=REQUEST_LIMIT,
                 connection_factory=PinnedConnection):
        self._check_address(pairing.address, pairing.port, subnets)
        if pairing.computer_id != proto.pc_id(key) or pairing.key_ref != pairing.pin or pairing.instance_id != pairing.pin:
            raise worker.ToolError("pairing identity mismatch")
        if not re.fullmatch(r"[0-9a-f]{64}", pairing.pin):
            raise pinning.CorruptPairingError("Saved certificate pin is invalid")
        if not proto.valid_label(label):
            raise worker.ToolError("invalid computer label")
        self.pairing, self.key, self.label = pairing, key, label
        self.request_limit = request_limit
        self.connection_factory = connection_factory
        self.epoch = self.known_epoch = self.label_epoch = None
        self.lead_label = self.lead_label_source = None
        self.on_new_epoch = None

    def send(self, method, target, body=b"", signed=True):
        try:
            route = proto.parse_target(method, target)[0]
        except proto.ProtoError:
            raise worker.ToolError("unsupported Play route") from None
        if (route not in {"hello", "status", "work", "text", "advertise", "lane_work", "lane_status"}
                or signed == (route == "hello")):
            raise worker.ToolError("unsupported Play route")
        headers = {"Host": host_header(self.pairing.address, self.pairing.port),
                   "Accept-Encoding": "identity", "Connection": self.connection_header,
                   "X-Link-Proto": str(proto.PROTO), "X-Link-Pc": self.pairing.computer_id}
        if method == "POST":
            headers["Content-Type"] = "application/json"
        nonce = os.urandom(proto.NONCE_BYTES)
        if signed:
            if self.epoch is None:
                raise worker.ToolError("signed status confirmation required")
            if route != "status" and self.label_epoch != self.epoch:
                raise worker.ToolError("signed status confirmation required")
            headers.update({"X-Link-Nonce": nonce.hex(),
                            "X-Link-Mac": proto.request_mac(self.key, self.epoch, method, target, "", nonce, body)})
        deadline = time.monotonic() + self.request_limit
        connection = self.connection_factory(self.pairing.address, self.pairing.port,
                                             self.pairing.pin, self.request_limit)
        connection.response_class = lambda sock, **kw: worker.BoundedResponse(sock, deadline=deadline, **kw)
        try:
            connection.request(method, target, body=body, headers=headers)
            with connection.getresponse() as response:
                raw = self._read_reply(response, deadline)
                macs = [value for name, value in response.getheaders() if name.lower() == "x-link-mac"]
                if response.status == 401 and not raw and not macs:
                    if signed:
                        raise worker.RejectedError("signed request refused")
                    raise PairingForgottenError(
                        "This phone no longer knows this computer. Forget it here and pair again.")
                if signed:
                    expected = proto.reply_mac(self.key, nonce, response.status,
                                               response.getheader("Content-Range", ""), raw)
                    if len(macs) != 1 or not proto.same_mac(macs[0], expected):
                        raise worker.ToolError("reply signature missing or wrong")
                value = worker.checked_reply(target, response.status, raw)
                if route == "hello" and response.status == 200 and value["proto"] != proto.PROTO:
                    raise worker.ToolError("unsupported Play protocol")
                return response.status, value
        finally:
            connection.close()

    @staticmethod
    def _read_reply(response, deadline):
        fields = response.getheaders()
        # Header bounds match gpu_link_worker.PC.send.
        if len(fields) > 40 or sum(len(k) + len(v) for k, v in fields) > 8000:
            raise worker.ToolError("reply headers too large")
        if response.getheader("Content-Encoding") not in (None, "identity"):
            raise worker.ToolError("compressed reply refused")
        if response.status == 204 and response.getheader("Content-Length", "0") != "0":
            raise worker.RetryError("invalid empty reply")
        raw = response.read(proto.WORK_REPLY_LIMIT + 1)
        if len(raw) > proto.WORK_REPLY_LIMIT:
            raise worker.ToolError("reply body too large")
        if time.monotonic() >= deadline or response.length:
            raise worker.RetryError("incomplete phone reply")
        return raw

    def hello(self):
        previous, notify = self.known_epoch, self.on_new_epoch
        self.on_new_epoch = None
        confirmed = False
        try:
            super().hello()
            status, value = self.status()
            if status == 429 or status >= 500 or status == 400 and value.get("error") == "state":
                raise worker.RetryError("signed status confirmation unavailable")
            if status != 200 or self.label_epoch != self.epoch:
                raise worker.ToolError("signed status confirmation failed")
            if previous is not None and previous != self.epoch and notify is not None:
                notify(self.epoch)
            confirmed = True
        except worker.RejectedError:
            raise worker.RetryError("Phone epoch could not be confirmed; waiting to retry") from None
        finally:
            self.on_new_epoch = notify
            if not confirmed:
                self.epoch = self.label_epoch = None
                self.known_epoch = previous

    def enrol_request(self):
        raise worker.ToolError("Play pairing requires the selected TLS connection")


class PairingForgottenError(worker.ToolError):
    pass
