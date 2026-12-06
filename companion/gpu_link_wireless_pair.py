# SPDX-License-Identifier: Apache-2.0
"""One-shot wireless enrolment using a saved USB pairing."""

from __future__ import annotations

import base64
import hmac
import ipaddress
import os
import re
import threading
import time
from dataclasses import dataclass
from urllib.parse import urlsplit

import gpu_link_network_mode as network
import gpu_link_play_pair as play_pair
from gpu_link_network_pin import PairingRecord, PairingStoreError
from gpu_link_wireless_listener import WirelessSession, read_line
from gpu_link_worker import ToolError
from opos import gpu_link_proto as proto

WINDOW_SECONDS = 120
MAX_BAD_ATTEMPTS = 3
CHALLENGE_BYTES = 16
ENROL = b"OPOS-WL-ENROL 1 "
CODE = b"OPOS-WL-CODE 1\n"
CONFIRM_YES = b"OPOS-WL-CONFIRM 1 yes\n"
SAVED = b"OPOS-WL-SAVED 1\n"
CODE_DOMAIN = b"opos-gpulink-wireless-code-v1"


def base64url(value):
    return base64.urlsafe_b64encode(value).rstrip(b"=").decode("ascii")


def _decode(value, length):
    if not re.fullmatch(r"[A-Za-z0-9_-]+", value):
        raise ValueError("Invalid pairing link field")
    decoded = base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))
    if len(decoded) != length or base64url(decoded) != value:
        raise ValueError("Invalid pairing link field")
    return decoded


@dataclass(frozen=True)
class PairingLink:
    address: str
    port: int
    fingerprint: bytes
    challenge: bytes
    expiry: int

    def __post_init__(self):
        if (str(ipaddress.ip_address(self.address)) != self.address or "%" in self.address
                or not 1 <= self.port <= 65535 or len(self.fingerprint) != 32
                or len(self.challenge) != CHALLENGE_BYTES or not 0 < self.expiry < 10**12):
            raise ValueError("Invalid pairing link")

    def __str__(self):
        return (f"opos-gpulink://pair?v=1&h={self.address}&p={self.port}"
                f"&fp={base64url(self.fingerprint)}&c={base64url(self.challenge)}&e={self.expiry}")

    @classmethod
    def parse(cls, text):
        url = urlsplit(text)
        if len(text) > 213 or url.scheme != "opos-gpulink" or url.netloc != "pair":
            raise ValueError("Invalid pairing link")
        match = re.fullmatch(r"v=1&h=([^&]+)&p=([0-9]{1,5})&fp=([^&]+)&c=([^&]+)&e=([0-9]{1,12})", url.query)
        if not match:
            raise ValueError("Invalid pairing link")
        address, port, fingerprint, challenge, expiry = match.groups()
        link = cls(address, int(port), _decode(fingerprint, 32), _decode(challenge, CHALLENGE_BYTES), int(expiry))
        if str(link) != text:
            raise ValueError("Invalid pairing link")
        return link


def comparison_code(companion_fp, phone_fp, challenge):
    fields = map(play_pair.frame, (CODE_DOMAIN, companion_fp, phone_fp))
    return play_pair.display_code(hmac.digest(challenge, b"".join(fields), "sha256"))


class PairingWindow:
    def __init__(self, address, port, companion_pin, *, clock=time.monotonic, wall_clock=time.time):
        self.clock = clock
        self.deadline = clock() + WINDOW_SECONDS
        self.link = PairingLink(address, port, bytes.fromhex(companion_pin), os.urandom(CHALLENGE_BYTES),
                                int(wall_clock()) + WINDOW_SECONDS)
        self.lock = threading.Lock()
        self.remaining_attempts = MAX_BAD_ATTEMPTS
        self.claimed = self.saved = False
        self.save_error = None
        self.finished = threading.Event()

    def open(self):
        with self.lock:
            return not self.claimed and not self.finished.is_set() and self.clock() < self.deadline

    def cancel(self):
        with self.lock:
            self.finished.set()

    def claim(self, line):
        expected = ENROL + base64url(self.link.challenge).encode("ascii") + b"\n"
        with self.lock:
            if self.claimed or self.finished.is_set() or self.clock() >= self.deadline:
                return False
            if hmac.compare_digest(line, expected):
                self.claimed = True
                return True
            self.remaining_attempts -= 1
            if not self.remaining_attempts:
                self.finished.set()
            return False

    def enrol(self, session: WirelessSession, certificate, record, store, confirm):
        sock = session.socket
        try:
            session.hello()  # Unsigned hello for its epoch, then the authenticated no-lease status.
            code = comparison_code(self.link.fingerprint, bytes.fromhex(record.pin), self.link.challenge)
            remaining = self.deadline - self.clock()
            if remaining <= 0:
                return False
            sock.settimeout(remaining)
            sock.sendall(CODE)
            if not confirm(code, self.deadline) or read_line(sock, self.deadline) != CONFIRM_YES:
                return False
            with self.lock:
                if self.finished.is_set() or self.clock() >= self.deadline:
                    return False
                try:
                    store.save(certificate, record, replace=True)
                except (OSError, ValueError, PairingStoreError) as error:
                    self.save_error = type(error).__name__
                    raise
                self.saved = True
            sock.sendall(SAVED)
            return True
        except ToolError:
            return False

    def __call__(self, sock, certificate, binding, port, *, usb_key, label, store, confirm, loopback=False):
        try:
            line = read_line(sock, min(self.deadline, self.clock() + network.REQUEST_LIMIT))
        except OSError:
            line = b""
        if not self.claim(line):
            return False
        try:
            fingerprint = play_pair.cert_fingerprint(certificate).hex()
            record = PairingRecord(proto.pc_id(usb_key), fingerprint, usb_key, network.PAIRING_VERSION)
            session = WirelessSession.for_enrolment(sock, record, port, label, binding, self.deadline,
                                                    loopback=loopback)
            return self.enrol(session, certificate, record, store, confirm)
        finally:
            self.finished.set()
