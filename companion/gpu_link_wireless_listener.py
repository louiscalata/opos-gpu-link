# SPDX-License-Identifier: Apache-2.0
"""Accept a phone's TLS dial and run signed HTTP over the accepted stream."""

from __future__ import annotations

import errno
import hashlib
import http.client
import ipaddress
import os
import socket
import ssl
import stat
import subprocess
import tempfile
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

import gpu_link_network_discovery as discovery
import gpu_link_network_mode as network
import gpu_link_network_pin as pinning
import gpu_link_worker as worker
from opos import gpu_link_proto as proto

DEFAULT_PORT = 47867
HANDSHAKE_LIMIT = 4
HANDSHAKE_TIMEOUT = 3
ACCEPT_ERROR_LIMIT = 5
BIND_ERROR_INTERVAL = 30
CERT_LIMIT = 16 * 1024
CERT_PREFACE = b"OPOS-WL-CERT 1 "
SESSION_LINE = b"OPOS-WL-SESSION 1\n"
CONTROL_LIMIT = 64


class IdentityCreationError(worker.ToolError):
    pass


def certificate_der(path: Path) -> bytes:
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "r", encoding="ascii") as handle:
        pinning.PinKeyStore._check(os.fstat(handle.fileno()))
        pem = handle.read(CERT_LIMIT + 1)
        if len(pem) > CERT_LIMIT:
            raise ValueError("Wireless certificate is too large")
        return ssl.PEM_cert_to_DER_cert(pem)


@dataclass(frozen=True)
class Identity:
    certificate: Path
    private_key: Path
    pin: str

    @classmethod
    def load_or_create(cls, directory: Path, runner=subprocess.run) -> Identity:
        directory.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        if not directory.exists():
            with tempfile.TemporaryDirectory(dir=directory.parent) as temporary:
                staging = Path(temporary) / "identity"
                staging.mkdir(mode=0o700)
                paths = [staging / name for name in ("identity.pem", "identity-private.pem")]
                for path in paths:
                    path.touch(mode=0o600, exist_ok=False)
                try:
                    runner(
                        ["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256",
                         "-nodes", "-days", "3650", "-subj", "/CN=OPOS GPU Link",
                         "-out", str(paths[0]), "-keyout", str(paths[1])],
                        check=True, timeout=10, stdin=subprocess.DEVNULL,
                        stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True, errors="replace",
                    )
                except subprocess.CalledProcessError as error:
                    lines = (error.stderr or "").splitlines()
                    detail = f": {lines[-1]}" if lines else ""
                    raise IdentityCreationError(f"Could not create the wireless identity{detail}") from error
                for path in paths:
                    path.chmod(0o600)
                try:
                    staging.rename(directory)
                except OSError:
                    if not directory.is_dir():
                        raise
        info = directory.lstat()
        if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid() or stat.S_IMODE(info.st_mode) != 0o700:
            raise worker.ToolError("Wireless identity directory must be owner-only")
        certificate, private_key = (directory / name for name in ("identity.pem", "identity-private.pem"))
        for path in (certificate, private_key):
            pinning.PinKeyStore._check(path.lstat())
        return cls(certificate, private_key, hashlib.sha256(certificate_der(certificate)).hexdigest())

    def server_context(self, trusted_leaves: tuple[bytes, ...]) -> ssl.SSLContext:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = context.maximum_version = ssl.TLSVersion.TLSv1_3
        context.num_tickets = 0
        context.options |= ssl.OP_NO_TICKET
        context.verify_mode = ssl.CERT_REQUIRED
        if not hasattr(ssl, "VERIFY_X509_PARTIAL_CHAIN"):
            raise worker.ToolError("Wireless TLS requires exact trust-anchor matching")
        context.verify_flags |= ssl.VERIFY_X509_PARTIAL_CHAIN
        context.load_cert_chain(self.certificate, self.private_key)
        if trusted_leaves:
            context.load_verify_locations(cadata="".join(map(ssl.DER_cert_to_PEM_cert, trusted_leaves)))
        return context


@dataclass(frozen=True)
class Binding:
    address: str
    subnet: discovery.LocalSubnet

    def eligible(self, *, loopback: bool = False) -> bool:
        literal = ipaddress.ip_address(self.address)
        return ((loopback and literal.is_loopback and self.allows(self.address, loopback=True))
                or (self.subnet.transport == "wifi" and not literal.is_link_local
                    and discovery.eligible_address(self.address, (self.subnet,)) == self.subnet.interface))

    def allows(self, peer: str, *, loopback: bool = False) -> bool:
        literal = ipaddress.ip_address(peer)
        if loopback and literal.is_loopback:
            return self.eligible_loopback(peer)
        return discovery.eligible_address(peer, (self.subnet,)) == self.subnet.interface

    def eligible_loopback(self, peer: str) -> bool:
        return (ipaddress.ip_address(self.address).is_loopback
                and ipaddress.ip_address(peer) in ipaddress.ip_network(self.subnet.network, strict=False))


@dataclass(frozen=True)
class TrustedPhone:
    certificate: bytes  # DER, matched to the protected pairing record by fingerprint
    pairing: pinning.PairingRecord


class AcceptedHTTPConnection(http.client.HTTPConnection):
    """One exchange on a borrowed socket. The session controls socket lifetime."""

    def __init__(self, address, port, sock, timeout):
        super().__init__(address, port, timeout=timeout)
        self.sock = sock
        self.auto_open = False

    def close(self):
        self.sock = None
        super().close()


class SessionAuthority:
    def __init__(self):
        self.lock = threading.Lock()
        self.epoch = 0
        self.active_lease = None


class WirelessSession(network.NetworkPC):
    connection_header = "keep-alive"

    def __init__(self, sock, record, listener_port, label, binding, authority, *, loopback=False):
        self.socket = sock
        self.authority = authority
        self.stop = threading.Event()
        self.interrupted = False
        self.exchange_lock = threading.Lock()
        self.loopback = loopback
        pairing = network.NetworkPairing(record.pin, binding.address, listener_port, record.pin,
                                         proto.pc_id(record.key), record.pin)
        super().__init__(pairing, record.key, label, (binding.subnet,), connection_factory=self._connection)
        with authority.lock:
            authority.epoch += 1
            self.session_epoch = authority.epoch

    @classmethod
    def for_enrolment(cls, sock, record, port, label, binding, deadline, *, loopback=False):
        session = cls(sock, record, port, label, binding, SessionAuthority(), loopback=loopback)
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise TimeoutError("Wireless enrolment expired")
        session.request_limit = min(session.request_limit, remaining / 2)
        return session

    def _check_address(self, address, port, subnets):
        if not self.loopback or not Binding(address, subnets[0]).eligible(loopback=True):
            super()._check_address(address, port, subnets)

    def _connection(self, address, port, _pin, timeout):
        self.socket.settimeout(timeout)
        return AcceptedHTTPConnection(address, port, self.socket, timeout)

    def retire(self):
        with self.authority.lock:
            if self.stop.is_set():
                return
            if self.session_epoch == self.authority.epoch and self.authority.active_lease is not None:
                self.authority.active_lease = None
                self.interrupted = True
            self.stop.set()
        _close_socket(self.socket)

    def _check_live(self):
        if self.stop.is_set() or self.session_epoch != self.authority.epoch:
            raise worker.StopRequested

    def send(self, method, target, body=b"", signed=True):
        if method == "GET" and target.startswith("/v1/work?"):
            if target != "/v1/work?wait=0":
                raise worker.ToolError("Wireless work requires a nonblocking poll")
            target = proto.WIRELESS_WORK_TARGET
        with self.exchange_lock:
            with self.authority.lock:
                self._check_live()
                if target.startswith("/v1/runs/") and target.endswith("/text"):
                    if target.split("/")[3] != self.authority.active_lease:
                        raise worker.ToolError("Wireless text requires a lease from this session")
            try:
                status, value = super().send(method, target, body, signed)
                with self.authority.lock:
                    self._check_live()
                    return self._accept_current_reply(target, body, status, value)
            except worker.RejectedError:
                raise  # The worker can confirm a new phone signing epoch over this same TLS connection.
            except Exception:
                self.retire()
                raise

    def _accept_current_reply(self, target, body, status, value):
        if status == 200 and target == proto.WIRELESS_WORK_TARGET:
            self.authority.active_lease = value["lease"]
        elif target.endswith("/text"):
            if status == 404 or (status == 200 and self._final_ack(body, value)):
                self.authority.active_lease = None
        elif target == "/v1/status":
            if (status == 200 and value.get("cancel") == self.authority.active_lease
                    or status == 404 and value.get("error") == "lease"):
                self.authority.active_lease = None
        return status, value

    @staticmethod
    def _final_ack(body, value):
        text = proto.parse_text(body)
        return text["done"] and value["acked"] == text["offset"] + len(text["data"])

    @staticmethod
    def _read_reply(response, deadline):
        lengths = response.headers.get_all("Content-Length", [])
        framed = (lengths in ([], ["0"]) if response.status == 204
                  else len(lengths) == 1 and lengths[0].isascii() and lengths[0].isdecimal()
                  and response.length is not None)
        if (response.version != 11 or response.will_close
                or response.headers.get_all("Transfer-Encoding") or not framed):
            raise worker.ToolError("Wireless reply requires persistent, length-delimited HTTP")
        if response.length is not None and response.length > proto.WORK_REPLY_LIMIT:
            raise worker.ToolError("reply body too large")
        return network.NetworkPC._read_reply(response, deadline)


def _receive(sock, length, deadline):
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        raise TimeoutError("Wireless control frame expired")
    sock.settimeout(remaining)
    return sock.recv(length)


def read_line(sock, deadline):
    line = bytearray()
    for _ in range(CONTROL_LIMIT):
        chunk = _receive(sock, 1, deadline)
        if not chunk:
            break
        line.extend(chunk)
        if chunk == b"\n":
            return bytes(line)
    return b""


def _read_candidate(sock, deadline):
    line = read_line(sock, deadline)
    if not line.startswith(CERT_PREFACE):
        raise ValueError("Wireless certificate preface required")
    length = line[len(CERT_PREFACE):-1]
    if not length.isdigit() or len(length) > len(str(CERT_LIMIT)) or length.startswith(b"0"):
        raise ValueError("Invalid wireless certificate length")
    size = int(length)
    if size > CERT_LIMIT:
        raise ValueError("Wireless certificate too large")
    certificate = bytearray()
    while len(certificate) < size:
        chunk = _receive(sock, size - len(certificate), deadline)
        if not chunk:
            raise ValueError("Incomplete wireless certificate")
        certificate.extend(chunk)
    return bytes(certificate)


def _close_socket(sock):
    try:
        sock.shutdown(socket.SHUT_RDWR)
    except OSError:
        pass
    sock.close()


class WirelessListener:
    def __init__(
        self, identity: Identity, phones: Callable[[], dict[str, TrustedPhone]], label: str,
        on_session: Callable[[WirelessSession], None], advertiser, *, port=DEFAULT_PORT,
        enrolment_open: Callable[[], bool] = lambda: False,
        on_enrolment: Callable[[ssl.SSLSocket, bytes, Binding, int], bool] | None = None,
        handshake_limit=HANDSHAKE_LIMIT, handshake_timeout=HANDSHAKE_TIMEOUT,
        loopback=False, emit=lambda _message: None, clock=time.monotonic,
    ):
        if not (1 <= port <= 65535 or loopback and port == 0):
            raise ValueError("Invalid wireless port")
        if handshake_limit <= 0 or handshake_timeout <= 0:
            raise ValueError("Wireless handshake limits must be positive")
        self.identity, self.phones, self.label = identity, phones, label
        self.on_session, self.advertiser, self.port = on_session, advertiser, port
        self.enrolment_open, self.on_enrolment = enrolment_open, on_enrolment
        self.handshake_limit, self.handshake_timeout = handshake_limit, handshake_timeout
        self.loopback = loopback
        self.emit, self.clock = emit, clock
        self.lock = threading.RLock()
        self.binding = self.listener = None
        self.accept_errors = 0
        self.last_accept_error_report = float("-inf")
        self.bind_errors = {}
        self.pending = {}
        self.sessions = {}
        self.authorities = {}

    def poll(self, binding: Binding | None):
        if binding is not None and not binding.eligible(loopback=self.loopback):
            binding = None
        with self.lock:
            if binding != self.binding:
                self.close()
            if self.listener is None and binding is not None:
                try:
                    self._bind(binding)
                except OSError as error:
                    self._report_bind_error(binding, error)
            if self.sessions:
                trusted = self.phones()
                for pin, session in tuple(self.sessions.items()):
                    if session.stop.is_set() or pin not in trusted or session.key != trusted[pin].pairing.key:
                        session.retire()
                        del self.sessions[pin]
            listener = self.listener
        if listener is None:
            return
        try:
            raw, address = listener.accept()
        except (TimeoutError, socket.timeout):  # noqa: UP041
            raw = None
        except OSError as error:
            with self.lock:
                if listener is self.listener:
                    self.accept_errors += 1
                    if self.accept_errors >= ACCEPT_ERROR_LIMIT:
                        self._close_listener()
                        self.advertiser.stop()
                        self._report_accept_error(error)
            return
        with self.lock:
            if listener is self.listener:
                self.accept_errors = 0
        if raw is not None:
            self._admit(listener, binding, raw, address[0])

    def _report_bind_error(self, binding, error):
        name = errno.errorcode.get(error.errno, type(error).__name__)
        message = f"Wireless bind failed at {binding.address} ({name})."
        now = self.clock()
        self.bind_errors = {text: reported for text, reported in self.bind_errors.items()
                            if now < reported + BIND_ERROR_INTERVAL}
        if message not in self.bind_errors:
            self.bind_errors[message] = now
            self.emit(message)

    def _report_accept_error(self, error):
        now = self.clock()
        if now >= self.last_accept_error_report + BIND_ERROR_INTERVAL:
            self.last_accept_error_report = now
            name = errno.errorcode.get(error.errno, type(error).__name__)
            self.emit(f"Wireless listener closed after repeated accept errors ({name}). "
                      "It restarts at the next interface check.")

    def _bind(self, binding):
        family = socket.AF_INET6 if ":" in binding.address else socket.AF_INET
        listener = socket.socket(family)
        try:
            if family == socket.AF_INET6:
                listener.setsockopt(socket.IPPROTO_IPV6, socket.IPV6_V6ONLY, 1)
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            listener.bind((binding.address, self.port))
            listener.listen(self.handshake_limit)
            listener.settimeout(0.2)
            self.advertiser.start(listener.getsockname()[1])
        except BaseException:
            listener.close()
            raise
        self.listener, self.binding = listener, binding
        self.bind_errors.clear()

    def _admit(self, listener, binding, raw, peer):
        with self.lock:
            if (listener is not self.listener or not binding.allows(peer, loopback=self.loopback)
                    or len(self.pending) >= self.handshake_limit):
                raw.close()
                return
            self.pending[raw] = raw
            args = (raw, binding, listener.getsockname()[1], time.monotonic() + self.handshake_timeout)
            try:
                threading.Thread(target=self._handshake, args=args, daemon=True).start()
            except RuntimeError:
                self.pending.pop(raw)
                raw.close()
                raise

    def _handshake(self, raw, binding, port, deadline):
        sock = raw
        owned = True
        try:
            pairing = self.on_enrolment is not None
            if pairing:
                if not self.enrolment_open():
                    return
                candidate = _read_candidate(raw, deadline)
                if not self.enrolment_open():
                    return
                trusted = (candidate,)
            else:
                trusted = tuple(phone.certificate for phone in self.phones().values())
            context = self.identity.server_context(trusted)
            with self.lock:
                if raw not in self.pending or time.monotonic() >= deadline:
                    return
                sock = context.wrap_socket(raw, server_side=True, do_handshake_on_connect=False)
                self.pending[raw] = sock
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return
            sock.settimeout(remaining)
            sock.do_handshake()
            leaf = sock.getpeercert(binary_form=True)
            if pairing:
                if candidate == leaf and self.enrolment_open():
                    self.on_enrolment(sock, leaf, binding, port)
                return
            if read_line(sock, deadline) != SESSION_LINE:
                return
            pin = hashlib.sha256(leaf).hexdigest()
            with self.lock:
                phone = self.phones().get(pin)
                if (raw not in self.pending or time.monotonic() >= deadline or phone is None
                        or phone.certificate != leaf or phone.pairing.pin != pin):
                    return
                previous = self.sessions.get(pin)
                if previous is not None:
                    previous.retire()
                if pin not in self.authorities:
                    self.authorities[pin] = SessionAuthority()
                session = WirelessSession(sock, phone.pairing, port, self.label, binding, self.authorities[pin],
                                          loopback=self.loopback)
                self.sessions[pin] = session
                self.pending.pop(raw)
                owned = False
            try:
                self.on_session(session)
            except Exception:
                session.retire()
                raise
        except (OSError, ValueError, http.client.HTTPException, worker.ToolError, pinning.PairingStoreError):
            pass
        finally:
            with self.lock:
                self.pending.pop(raw, None)
            if owned:
                _close_socket(sock)

    def _close_listener(self):
        listener, self.listener = self.listener, None
        self.accept_errors = 0
        if listener is not None:
            try:
                listener.close()
            except OSError:
                pass

    def close(self):
        with self.lock:
            was_listening = self.listener is not None
            self._close_listener()
            self.binding = None
            for sock in self.pending.values():
                _close_socket(sock)
            self.pending.clear()
            for session in self.sessions.values():
                session.retire()
            self.sessions.clear()
            if was_listening:
                self.advertiser.stop()
