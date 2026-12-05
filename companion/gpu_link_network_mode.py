# SPDX-License-Identifier: Apache-2.0
"""Selected Play phone transport; no USB bridge is involved."""
from __future__ import annotations

import hashlib
import http.client
import ipaddress
import os
import re
import ssl
import time
from dataclasses import dataclass
from typing import Protocol

import gpu_link_network_discovery as discovery
import gpu_link_network_pin as pinning
import gpu_link_play_enrol as enrolment
import gpu_link_worker as worker
from opos import gpu_link_proto as proto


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
        if pairing.computer_id != proto.pc_id(key) or pairing.key_ref != pairing.pin:
            raise worker.ToolError("pairing identity mismatch")
        self.store.save(pinning.PairingRecord(pairing.instance_id, pairing.pin, key, 1))

    def load(self, pin: str, address: str, port: int) -> tuple[NetworkPairing, bytes] | None:
        record = self.store.load(pin)
        if record is None:
            return None
        return (NetworkPairing(record.instance_id, address, port, pin,
                               proto.pc_id(record.key), pin), record.key)

    def forget(self, pin: str) -> bool:
        return self.store.forget(pin)


class SelectedCandidate:
    """One owner-selected TLS connection and its observed leaf fingerprint."""

    def __init__(self, address: str, port: int, subnets, connect):
        self.address = checked_address(address, port, subnets)
        self.port = port
        self.connection = connect(address, port, pinning.client_context())
        leaf = self.connection.getpeercert(binary_form=True)
        if self.connection.version() != "TLSv1.3" or not leaf:
            self.connection.close()
            raise ssl.SSLError("candidate TLS certificate unavailable")
        self.pin = hashlib.sha256(leaf).hexdigest()
        self.instance_id = self.pin

    def enrol(self, send, saver: PairingSaver, label: bytes, *, token_bytes=None):
        if saver.load(self.pin, self.address, self.port) is not None:
            raise worker.ToolError("Forget this phone on this computer before pairing again")
        def save(cert_fp, instance_id, key, version):
            if cert_fp.hex() != self.pin or instance_id != self.instance_id or version != "play-pair-v1":
                raise worker.ToolError("candidate identity changed")
            pairing = NetworkPairing(instance_id, self.address, self.port, self.pin,
                                     proto.pc_id(key), self.pin)
            saver.save(pairing, key)
        options = {} if token_bytes is None else {"token_bytes": token_bytes}
        client = enrolment.Enrolment(send, save, self.connection.close, **options)
        client.start(self.instance_id, bytes.fromhex(self.pin), label)
        return client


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

    def __init__(self, pairing: NetworkPairing, key: bytes, label: str, subnets, request_limit=1,
                 connection_factory=PinnedConnection):
        checked_address(pairing.address, pairing.port, subnets)
        if pairing.computer_id != proto.pc_id(key) or pairing.key_ref != pairing.pin:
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
        allowed = (method == "GET" and (target == "/v1/hello" or target == "/v1/advertise"
                   or re.fullmatch(r"/v1/(?:work|lanes/g[1-3]/work)\?wait=(?:0|[1-9]|1[0-9]|20)", target))
                   or method == "POST" and (target == "/v1/status"
                   or re.fullmatch(r"/v1/lanes/g[1-3]/status", target)
                   or re.fullmatch(r"/v1/runs/[0-9a-f]{32}/text", target)))
        if not allowed or (not signed and target != "/v1/hello"):
            raise worker.ToolError("unsupported Play route")
        headers = {"Host": host_header(self.pairing.address, self.pairing.port),
                   "Accept-Encoding": "identity", "Connection": "close",
                   "X-Link-Proto": str(proto.PROTO), "X-Link-Pc": self.pairing.computer_id}
        if method == "POST":
            headers["Content-Type"] = "application/json"
        nonce = os.urandom(proto.NONCE_BYTES)
        if signed:
            if self.epoch is None:
                raise worker.ToolError("signed status confirmation required")
            if target not in ("/v1/status",) and self.label_epoch != self.epoch:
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
                if not signed and target == "/v1/hello" and response.status == 401 and not raw and not any(
                        name.lower() == "x-link-mac" for name, _ in fields):
                    raise PairingForgottenError("This phone no longer knows this computer. Forget it here and pair again.")
                if signed:
                    macs = [value for name, value in fields if name.lower() == "x-link-mac"]
                    if response.status == 401 and not raw and not macs:
                        raise worker.RejectedError("signed request refused")
                    expected = proto.reply_mac(self.key, nonce, response.status,
                                               response.getheader("Content-Range", ""), raw)
                    if len(macs) != 1 or not proto.same_mac(macs[0], expected):
                        raise worker.ToolError("reply signature missing or wrong")
                return response.status, worker.checked_reply(target, response.status, raw)
        finally:
            connection.close()

    def hello(self):
        super().hello()
        status, _ = self.status()
        if status != 200 or self.label_epoch != self.epoch:
            raise worker.ToolError("signed status confirmation failed")

    def enrol_request(self):
        raise worker.ToolError("Play pairing requires the selected TLS connection")


class PairingForgottenError(worker.ToolError):
    pass
