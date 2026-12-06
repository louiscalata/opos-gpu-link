# SPDX-License-Identifier: Apache-2.0
import errno
import queue
import socket
import ssl
import stat
import tempfile
import threading
import time
import unittest
from dataclasses import replace
from email.message import Message
from functools import partial
from pathlib import Path
from unittest.mock import Mock, patch

import gpu_link_network_mode as network
import gpu_link_network_pin as pinning
import gpu_link_wireless_cli as cli
import gpu_link_worker as worker
import opos
from gpu_link_network_discovery import LocalSubnet
from gpu_link_wireless_cli import FileProtector
from gpu_link_wireless_listener import CERT_PREFACE, SESSION_LINE, Binding, Identity, WirelessListener, certificate_der
from gpu_link_wireless_pair import (
    CODE,
    CONFIRM_YES,
    ENROL,
    SAVED,
    PairingLink,
    PairingWindow,
    base64url,
    comparison_code,
)
from gpu_link_wireless_store import WirelessPairings
from opos import gpu_link_proto as proto
from opos_gpu_link import main

BINDING = Binding("127.0.0.1", LocalSubnet("127.0.0.1/32", "test", "wifi"))
KEY = b"a" * proto.KEY_BYTES
EPOCH = b"b" * proto.EPOCH_BYTES
LEASE = b"c" * proto.LEASE_BYTES
WORK = "/v1/work?wait=0"
WIRELESS_WORK = "/v1/work?wait=0&waiting=1"


class ListenerRecoveryTest(unittest.TestCase):
    def make_listener(self, **kwargs):
        listener = WirelessListener(Mock(), Mock(), "Studio computer", Mock(), Mock(),
                                    port=0, loopback=True, **kwargs)
        self.addCleanup(listener.close)
        return listener

    def test_five_consecutive_accept_errors_rebind_on_the_next_poll(self):
        listener = self.make_listener()
        first, second, raw = Mock(), Mock(), Mock()
        first.getsockname.return_value = second.getsockname.return_value = (BINDING.address, 0)
        error = OSError(errno.EMFILE, "limit")
        first.accept.side_effect = [error] * 4 + [TimeoutError()] + [error] * 4 + [
            (raw, (BINDING.address, 0)),
        ] + [error] * 5
        second.accept.side_effect = TimeoutError()

        with patch.object(socket, "socket", side_effect=[first, second]) as create, \
                patch.object(listener, "_admit") as admit:
            for _ in range(14):
                listener.poll(BINDING)
                first.close.assert_not_called()
            listener.poll(BINDING)
            first.close.assert_called_once()
            create.assert_called_once()
            listener.poll(BINDING)
            self.assertEqual(create.call_count, 2)

        admit.assert_called_once_with(first, BINDING, raw, BINDING.address)
        second.accept.assert_called_once()

    def test_accept_handles_socket_timeout_when_distinct_from_timeout_error(self):
        class LegacySocketTimeoutError(OSError):
            pass

        listener = self.make_listener()
        sock = Mock()
        sock.getsockname.return_value = (BINDING.address, 0)
        sock.accept.side_effect = LegacySocketTimeoutError()
        with patch.object(socket, "timeout", LegacySocketTimeoutError), \
                patch.object(socket, "socket", return_value=sock):
            for _ in range(5):
                listener.poll(BINDING)
        sock.close.assert_not_called()

    def test_same_bind_error_is_reported_once_per_thirty_seconds(self):
        now = 0
        emit = Mock()
        listener = self.make_listener(emit=emit, clock=lambda: now)
        sock = Mock()
        sock.bind.side_effect = OSError(errno.EADDRINUSE, "busy")
        with patch.object(socket, "socket", return_value=sock):
            listener.poll(BINDING)
            now = 29.9
            listener.poll(BINDING)
            emit.assert_called_once_with(f"Wireless bind failed at {BINDING.address} (EADDRINUSE).")
            now = 30
            listener.poll(BINDING)
        self.assertEqual(emit.call_count, 2)
        self.assertEqual(emit.call_args_list[0], emit.call_args_list[1])

    def test_bind_errors_expire_as_addresses_change(self):
        now = 0
        emit = Mock()
        listener = self.make_listener(emit=emit, clock=lambda: now)
        sock = Mock()
        sock.bind.side_effect = OSError(errno.EADDRINUSE, "busy")
        subnet = LocalSubnet("127.0.0.0/8", "test", "wifi")
        with patch.object(socket, "socket", return_value=sock):
            for index in range(1, 21):
                listener.poll(Binding(f"127.0.0.{index}", subnet))
                self.assertEqual(len(listener.bind_errors), min(index, 3))
                now += 10
        self.assertEqual(emit.call_count, 20)

    def test_successful_bind_reenables_reporting_the_same_error(self):
        now = 0
        emit = Mock()
        listener = self.make_listener(emit=emit, clock=lambda: now)
        sock = Mock()
        error = OSError(errno.EADDRINUSE, "busy")
        sock.bind.side_effect = [error, None, error]
        sock.accept.side_effect = TimeoutError()
        sock.getsockname.return_value = (BINDING.address, 0)
        with patch.object(socket, "socket", return_value=sock):
            listener.poll(BINDING)
            now = 5
            listener.poll(BINDING)
            sock.accept.assert_called_once()
            listener.poll(None)
            now = 10
            listener.poll(BINDING)
        self.assertEqual(emit.call_count, 2)
        self.assertEqual(emit.call_args_list[0], emit.call_args_list[1])

    def test_accept_error_closures_are_reported_once_per_thirty_seconds(self):
        now = 0
        emit = Mock()
        listener = self.make_listener(emit=emit, clock=lambda: now)
        message = ("Wireless listener closed after repeated accept errors (EMFILE). "
                   "It restarts at the next interface check.")
        sockets = [Mock() for _ in range(3)]
        for sock in sockets:
            sock.getsockname.return_value = (BINDING.address, 0)
            sock.accept.side_effect = OSError(errno.EMFILE, "limit")
        with patch.object(socket, "socket", side_effect=sockets):
            for _ in range(4):
                listener.poll(BINDING)
            emit.assert_not_called()
            listener.poll(BINDING)
            emit.assert_called_once_with(message)
            now = 29.9
            for _ in range(5):
                listener.poll(BINDING)
            emit.assert_called_once_with(message)
            now = 30
            for _ in range(5):
                listener.poll(BINDING)
        for sock in sockets:
            sock.close.assert_called_once()
        self.assertEqual(emit.call_count, 2)
        self.assertEqual(emit.call_args.args, (message,))


class ListenerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        cls.state = Path(temporary.name)
        cls.companion = Identity.load_or_create(cls.state / "companion")
        cls.phone = Identity.load_or_create(cls.state / "phone")
        cls.unknown = Identity.load_or_create(cls.state / "unknown")
        cls.phone_der = certificate_der(cls.phone.certificate)
        cls.record = pinning.PairingRecord(cls.phone.pin, cls.phone.pin, KEY, network.PAIRING_VERSION)

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.store = WirelessPairings(Path(directory.name), FileProtector())
        self.store.save(self.phone_der, self.record)
        self.sessions = queue.Queue()
        self.advertiser = Mock()
        self.listener = WirelessListener(self.companion, self.store.phones, "Studio computer", self.sessions.put,
                                         self.advertiser, port=0, loopback=True)
        self.addCleanup(self.listener.close)
        self.listener.poll(BINDING)
        self.port = self.listener.listener.getsockname()[1]

    def dial(self):
        raw = socket.create_connection(("127.0.0.1", self.port), timeout=2)
        self.addCleanup(raw.close)
        self.listener.poll(BINDING)
        return raw

    def tls(self, identity=None, version=ssl.TLSVersion.TLSv1_3, *, candidate=None):
        context = pinning.client_context()
        context.minimum_version = context.maximum_version = version
        if identity:
            context.load_cert_chain(identity.certificate, identity.private_key)
        raw = self.dial()
        if candidate:
            raw.sendall(CERT_PREFACE + str(len(candidate)).encode("ascii") + b"\n" + candidate)
        phone = context.wrap_socket(raw)
        self.addCleanup(phone.close)
        return phone

    def paired(self):
        phone = self.tls(self.phone)
        pinning.verify_leaf(phone, self.companion.pin)
        phone.sendall(SESSION_LINE)
        return phone, self.sessions.get(timeout=2)

    def wait_for_handshakes(self):
        deadline = time.monotonic() + 2
        while time.monotonic() < deadline:
            with self.listener.lock:
                if not self.listener.pending:
                    return
            time.sleep(0.01)
        self.fail("Pending handshakes did not close")

    def test_identity_reload_retains_pin_and_owner_only_modes(self):
        self.assertEqual(Identity.load_or_create(self.state / "companion"), self.companion)
        for path in (self.companion.certificate, self.companion.private_key):
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)

    def test_tls_client_rejects_wrong_companion_pin(self):
        phone = self.tls(self.phone)
        with self.assertRaises(pinning.PinMismatchError):
            pinning.verify_leaf(phone, self.unknown.pin)
        phone.close()

    def test_unknown_or_missing_client_certificate_refused(self):
        for identity in (self.unknown, None):
            with self.subTest(identity=bool(identity)), self.assertRaises(ssl.SSLError):
                phone = self.tls(identity)
                phone.recv(1)
        self.wait_for_handshakes()
        self.assertTrue(self.sessions.empty())

    def test_tls_12_refused(self):
        with self.assertRaises(ssl.SSLError):
            self.tls(self.phone, ssl.TLSVersion.TLSv1_2)
        self.wait_for_handshakes()
        self.assertTrue(self.sessions.empty())

    def test_plaintext_refused(self):
        raw = self.dial()
        raw.sendall(b"GET /v1/work?wait=0 HTTP/1.1\r\n\r\n")
        self.assertEqual(raw.recv(1), b"")
        self.wait_for_handshakes()
        self.assertTrue(self.sessions.empty())

    def test_off_subnet_peer_refused_before_tls(self):
        raw = Mock()
        with patch.object(self.listener.identity.__class__, "server_context") as context:
            self.listener._admit(self.listener.listener, BINDING, raw, "127.0.0.2")
            raw.close.assert_called_once()
            context.assert_not_called()
        self.assertFalse(self.listener.pending)

    def test_handshake_cap_and_timeout(self):
        self.listener.handshake_limit = 1
        self.listener.handshake_timeout = 0.6
        stalled = self.dial()
        overflow = self.dial()
        self.assertEqual(overflow.recv(1), b"")
        self.assertEqual(len(self.listener.pending), 1)
        self.assertEqual(stalled.recv(1), b"")
        self.wait_for_handshakes()
        self.paired()

    def test_forgotten_pairing_refused(self):
        self.assertTrue(self.store.forget(self.phone.pin))
        with self.assertRaises(ssl.SSLError):
            self.tls(self.phone).recv(1)
        self.wait_for_handshakes()
        self.assertTrue(self.sessions.empty())

    def test_session_requires_the_v1_preface(self):
        phone = self.tls(self.phone)
        phone.sendall(b"OPOS-WL-SESSION 2\n")
        self.assertEqual(phone.recv(1), b"")
        self.wait_for_handshakes()
        self.assertTrue(self.sessions.empty())

    def test_live_session_closes_after_forget_from_another_store(self):
        phone, session = self.paired()
        with patch("builtins.print") as output:
            self.assertEqual(main(["--wireless-list"], data_dir=self.store.path.parent), 0)
            output.assert_called_once_with(self.phone.pin, flush=True)
            self.assertEqual(main(["--wireless-forget", self.phone.pin], data_dir=self.store.path.parent), 0)
        self.listener.poll(BINDING)
        self.assertTrue(session.stop.is_set())
        self.assertEqual(phone.recv(1), b"")
        self.assertNotIn(self.phone.pin, self.listener.sessions)
        self.assertIsNone(self.store.records.load(self.phone.pin))

    def test_live_session_closes_after_same_pin_signing_key_changes(self):
        phone, session = self.paired()
        other_store = WirelessPairings(self.store.path.parent, FileProtector())
        replacement = replace(self.record, key=b"d" * proto.KEY_BYTES)
        self.assertTrue(other_store.forget(self.phone.pin))
        other_store.save(self.phone_der, replacement)
        self.assertEqual(self.store.phones()[self.phone.pin].pairing, replacement)

        self.listener.poll(BINDING)
        self.assertTrue(session.stop.is_set())
        self.assertEqual(phone.recv(1), b"")
        self.assertNotIn(self.phone.pin, self.listener.sessions)

    def test_live_session_stays_open_when_pairing_is_unchanged(self):
        _, session = self.paired()
        for _ in range(3):
            self.listener.poll(BINDING)
            self.assertFalse(session.stop.is_set())
            self.assertIs(self.listener.sessions[self.phone.pin], session)

    def test_enrolment_requires_the_exact_candidate_leaf(self):
        self.listener.enrolment_open = lambda: True
        self.listener.on_enrolment = Mock()
        with self.assertRaises(ssl.SSLError):
            self.tls(self.phone, candidate=certificate_der(self.unknown.certificate)).recv(1)
        self.wait_for_handshakes()
        self.listener.on_enrolment.assert_not_called()
        self.assertTrue(self.sessions.empty())

    def start_enrolment(self, owner):
        self.store.forget(self.phone.pin)
        window = PairingWindow(BINDING.address, self.port, self.companion.pin)
        self.listener.enrolment_open = window.open

        def enrol(sock, leaf, binding, port):
            return window(sock, leaf, binding, port, usb_key=KEY, label="Studio computer",
                          store=self.store, confirm=owner, loopback=True)

        self.listener.on_enrolment = enrol
        phone = self.tls(self.unknown, candidate=certificate_der(self.unknown.certificate))
        pinning.verify_leaf(phone, self.companion.pin)
        phone.sendall(ENROL + base64url(window.link.challenge).encode("ascii") + b"\n")
        return phone, window

    def enrolment_replies(self, stream, status=200, signature=True, *, usb_key=KEY):
        self.reply(stream, "/v1/hello", proto.hello_body("Studio computer", EPOCH, proto_version=proto.PROTO),
                   usb_key=usb_key)
        payload = proto.dumps({"cancel": None, "proto": proto.PROTO}) if status == 200 else b""
        proof = self.reply(stream, "/v1/status", payload, status, signature, usb_key=usb_key)
        self.assertIsNone(proto.parse_status(proof)["lease"])

    def test_enrolment_proves_usb_trust_and_then_accepts_only_the_saved_certificate(self):
        owner = Mock(return_value=True)
        phone, window = self.start_enrolment(owner)
        with phone.makefile("rwb", buffering=0) as stream:
            self.enrolment_replies(stream)
            self.assertEqual(stream.readline(), CODE)
            self.assertEqual(self.store.phones(), {})
            stream.write(CONFIRM_YES)
            self.assertEqual(stream.readline(), SAVED)
            self.assertIn(self.unknown.pin, self.store.phones())
            self.assertEqual(stream.read(1), b"")
        self.assertTrue(window.finished.is_set())
        self.assertFalse(window.open())
        expected = comparison_code(window.link.fingerprint, bytes.fromhex(self.unknown.pin), window.link.challenge)
        owner.assert_called_once_with(expected, window.deadline)
        saved = self.store.phones()[self.unknown.pin].pairing
        self.assertEqual(saved.instance_id, proto.pc_id(KEY))
        self.assertEqual(saved.key, KEY)
        self.assertTrue(self.sessions.empty())

        self.listener.on_enrolment = None
        paired = self.tls(self.unknown)
        paired.sendall(SESSION_LINE)
        self.assertEqual(self.sessions.get(timeout=2).pairing.pin, self.unknown.pin)
        with self.assertRaises(ssl.SSLError):
            self.tls(self.phone).recv(1)
        self.wait_for_handshakes()
        self.assertTrue(self.sessions.empty())

    def test_enrolment_refuses_an_unknown_usb_phone_and_bad_signatures(self):
        for status, signature in ((401, None), (200, None), (200, False)):
            with self.subTest(status=status, signature=signature):
                owner = Mock(return_value=True)
                phone, window = self.start_enrolment(owner)
                with phone.makefile("rwb", buffering=0) as stream:
                    self.enrolment_replies(stream, status, signature)
                    self.assertEqual(stream.read(1), b"")
                self.assertTrue(window.finished.is_set())
                self.assertFalse(window.saved)
                owner.assert_not_called()
                self.assertEqual(self.store.phones(), {})

    def test_enrolment_needs_both_confirmations(self):
        for answer, approve in ((b"OPOS-WL-CONFIRM 1 no\n", True), (CONFIRM_YES, False),
                                (b"OPOS-WL-CONFIRM 1 000000\n", True)):
            with self.subTest(answer=answer, approve=approve):
                phone, window = self.start_enrolment(Mock(return_value=approve))
                with phone.makefile("rwb", buffering=0) as stream:
                    self.enrolment_replies(stream)
                    self.assertEqual(stream.readline(), CODE)
                    if approve:  # A computer rejection can close the connection before the phone sends yes.
                        stream.write(answer)
                    self.assertEqual(stream.read(1), b"")
                self.assertTrue(window.finished.is_set())
                self.assertEqual(self.store.phones(), {})

    def cli_pair_once(self, usb_key, response, expected, previous, *, while_confirming=lambda: None):
        self.listener.poll(BINDING)
        self.port = self.listener.listener.getsockname()[1]
        args = Mock(data_dir=self.store.path.parent, label="Studio computer", wireless_port=self.port,
                    wireless_forget=None, wireless_list=False, wireless_pair=True)
        enrol = PairingWindow.__call__
        pair = partial(cli.pair_phone, prompt=lambda *_: True)

        def enrol_over_loopback(window, *args, **kwargs):
            return enrol(window, *args, loopback=True, **kwargs)

        def use_loopback_listener(*_, enrolment_open, on_enrolment, **_options):
            self.listener.enrolment_open = enrolment_open
            self.listener.on_enrolment = on_enrolment
            return self.listener

        def scan_link(link, **_options):
            if not isinstance(link, PairingLink):
                return
            with self.tls(self.phone, candidate=self.phone_der) as phone, \
                    phone.makefile("rwb", buffering=0) as stream:
                pinning.verify_leaf(phone, self.companion.pin)
                stream.write(ENROL + base64url(link.challenge).encode("ascii") + b"\n")
                self.enrolment_replies(stream, usb_key=usb_key)
                self.assertEqual(stream.readline(), CODE)
                self.assertEqual(self.store.records.load(self.phone.pin), previous)
                while_confirming()
                stream.write(response)
                self.assertEqual(stream.readline(), SAVED if expected == 0 else b"")

        with patch.object(cli, "InterfacePoll", return_value=lambda: BINDING), \
                patch.object(cli.Identity, "load_or_create", return_value=self.companion), \
                patch.object(cli, "WirelessListener", side_effect=use_loopback_listener), \
                patch.object(PairingWindow, "__call__", enrol_over_loopback), \
                patch.object(cli, "system_advertiser"), \
                patch.object(cli, "WirelessPairings", return_value=self.store), \
                patch.object(cli, "pair_phone", pair), \
                patch("builtins.print", side_effect=scan_link) as output:
            self.assertEqual(cli.run(args, load_usb_key=lambda: usb_key), expected)
        return [str(call.args[0]) for call in output.call_args_list]

    def test_cli_pairs_same_leaf_again_with_new_record_and_owner_only_permissions(self):
        self.store.forget(self.phone.pin)
        path = self.store.records._record_path(self.phone.pin)
        previous = None
        next_key = b"d" * proto.KEY_BYTES

        for usb_key, response, expected in ((KEY, CONFIRM_YES, 0), (next_key, b"OPOS-WL-CONFIRM 1 no\n", 2),
                                            (next_key, CONFIRM_YES, 0)):
            with self.subTest(expected=expected, first_pairing=previous is None):
                messages = self.cli_pair_once(usb_key, response, expected, previous)
                if expected == 0:
                    previous = pinning.PairingRecord(proto.pc_id(usb_key), self.phone.pin, usb_key,
                                                     network.PAIRING_VERSION)
                    self.assertEqual(messages[-1], "GPU Link: Wireless phone paired.")
                self.assertEqual(self.store.records.load(self.phone.pin), previous)
                self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)

    def test_cli_reports_failed_replacement_and_keeps_the_old_record(self):
        path = self.store.records._record_path(self.phone.pin)
        with patch.object(pinning.os, "replace", side_effect=OSError("private write detail")) as publish:
            messages = self.cli_pair_once(b"d" * proto.KEY_BYTES, CONFIRM_YES, 2, self.record)
        publish.assert_called_once()
        self.assertEqual(messages[-1], "GPU Link: Could not save the pairing (PairingStoreError).")
        self.assertNotIn("private write detail", "\n".join(messages))
        self.assertNotIn("Could not save pairing", "\n".join(messages))
        self.assertEqual(self.store.records.load(self.phone.pin), self.record)
        self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)

    def test_cli_pairing_window_does_not_allow_plain_saves_to_replace(self):
        replacement = replace(self.record, key=b"d" * proto.KEY_BYTES)

        def check_plain_save(previous):
            with self.assertRaisesRegex(pinning.PairingStoreError, "Saved pairing already exists"):
                self.store.save(self.phone_der, replacement)
            self.assertEqual(self.store.records.load(self.phone.pin), previous)

        self.cli_pair_once(KEY, CONFIRM_YES, 0, self.record,
                           while_confirming=partial(check_plain_save, self.record))
        check_plain_save(replace(self.record, instance_id=proto.pc_id(KEY)))

    def test_store_ignores_damaged_anchor_and_rejects_mismatched_leaf(self):
        with self.assertRaises(pinning.CorruptPairingError):
            self.store.save(certificate_der(self.unknown.certificate), self.record)
        (self.store.path / f"{self.phone.pin}.pem").write_text("damaged", encoding="ascii")
        self.assertEqual(self.store.phones(), {})

    def reply(self, stream, target, payload=None, status=200, signature=True, *, service=None, usb_key=KEY):
        request = stream.readline().decode().strip()
        method, path, version = request.split()
        self.assertEqual((path, version), (target, "HTTP/1.1"))
        headers = {}
        while (line := stream.readline()) != b"\r\n":
            name, value = line.decode().strip().split(": ", 1)
            headers[name.lower()] = value
        self.assertEqual(headers["connection"], "keep-alive")
        self.assertEqual(headers["host"], f"127.0.0.1:{self.port}")
        self.assertEqual(headers["x-link-pc"], proto.pc_id(usb_key))
        body = stream.read(int(headers.get("content-length", 0)))
        if service is not None:
            message = Message()
            for name, value in headers.items():
                message[name] = value
            response = service.handle(method, path, message, body)
            result = f"HTTP/1.1 {response.status} Result\r\nContent-Length: {len(response.body)}\r\n"
            for name, value in response.headers:
                result += f"{name}: {value}\r\n"
            stream.write(result.encode("ascii") + b"\r\n" + response.body)
            if response.sent is not None:
                response.sent()
            return body
        reply = f"HTTP/1.1 {status} Result\r\nContent-Length: {len(payload)}\r\n".encode()
        if "x-link-nonce" in headers:
            nonce = bytes.fromhex(headers["x-link-nonce"])
            self.assertEqual(headers["x-link-mac"], proto.request_mac(usb_key, EPOCH, method, target, "", nonce, body))
            if signature is not None:
                mac = proto.reply_mac(usb_key, nonce, status, "", payload) if signature else "0" * 64
                reply += f"X-Link-Mac: {mac}\r\n".encode()
        stream.write(reply + b"\r\n" + payload)
        return body

    def exchange(self, phone, exchanges, action, *, service=None):
        result = queue.Queue()

        def responder():
            try:
                with phone.makefile("rwb", buffering=0) as stream:
                    bodies = [self.reply(stream, *exchange, service=service) for exchange in exchanges]
                result.put(bodies)
            except Exception as error:
                result.put(error)

        thread = threading.Thread(target=responder, daemon=True)
        thread.start()
        try:
            action()
        finally:
            thread.join(timeout=3)
            response = result.get(timeout=1)
            if isinstance(response, Exception):
                raise response
        return response

    def hello(self, phone, session):
        self.exchange(phone, [
            ("/v1/hello", proto.hello_body("Studio computer", EPOCH, proto_version=proto.PROTO)),
            ("/v1/status", proto.dumps({"cancel": None, "proto": proto.PROTO})),
        ], session.hello)

    def test_signed_work_and_text_over_one_tls_connection(self):
        phone, session = self.paired()
        self.hello(phone, session)
        target = f"/v1/runs/{LEASE.hex()}/text"
        payload = proto.dumps({"offset": 0, "text": "yes", "done": True, "finish": "stop"})

        def answer():
            status, value = session.send("GET", WORK)
            self.assertEqual((status, value["lease"]), (200, LEASE.hex()))
            self.assertEqual(session.send("POST", target, payload), (200, {"acked": 3}))

        bodies = self.exchange(phone, [
            (WIRELESS_WORK, proto.work_reply(LEASE, "0" * 64, "Question", "")),
            (target, proto.dumps({"acked": 3})),
        ], answer)
        self.assertEqual(bodies[1], payload)
        self.assertIsNone(session.authority.active_lease)

    def test_wrong_signed_reply_retires_connection(self):
        phone, session = self.paired()
        self.hello(phone, session)
        with self.assertRaisesRegex(worker.ToolError, "signature"):
            self.exchange(phone, [(WIRELESS_WORK, b"", 204, False)],
                          lambda: session.send("GET", WORK))
        self.assertTrue(session.stop.is_set())

    def test_reconnect_rejects_late_reply_and_old_lease(self):
        phone, old = self.paired()
        self.hello(phone, old)
        work = (WIRELESS_WORK, proto.work_reply(LEASE, "0" * 64, "Question", ""))
        self.exchange(phone, [work], lambda: old.send("GET", WORK))
        target = f"/v1/runs/{LEASE.hex()}/text"
        body = proto.dumps({"offset": 0, "text": "yes", "done": False, "finish": None})
        verified, release = threading.Event(), threading.Event()
        results = queue.Queue()
        original = network.NetworkPC.send

        def hold_reply(session, *args):
            value = original(session, *args)
            verified.set()
            if not release.wait(3):
                raise TimeoutError("Test did not release the reply")
            return value

        def post():
            try:
                old.send("POST", target, body)
            except Exception as error:
                results.put(error)

        with patch.object(network.NetworkPC, "send", hold_reply):
            thread = threading.Thread(target=post, daemon=True)
            thread.start()
            try:
                with phone.makefile("rwb", buffering=0) as stream:
                    self.reply(stream, target, proto.dumps({"acked": 3}))
                self.assertTrue(verified.wait(2))
                new_phone, new = self.paired()
                self.assertTrue(old.stop.is_set())
                self.assertTrue(old.interrupted)
                self.assertEqual(new.session_epoch, old.session_epoch + 1)
            finally:
                release.set()
                thread.join(timeout=3)
        self.assertIsInstance(results.get(timeout=1), worker.StopRequested)
        self.hello(new_phone, new)

        with self.assertRaisesRegex(worker.ToolError, "lease from this session"):
            new.send("POST", target, body)

    def check_interrupted_answer(self, prefix):
        phone_source = Path(__file__).resolve().parents[1] / "phone-service" / "src" / "opos"
        with patch.object(opos, "__path__", [str(phone_source)]):
            from opos.ai_answers import AnswerStore
            from opos.gpu_link import LinkService
            from opos.store import Store

        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        state = Path(directory.name)
        store = Store(state / "phone")
        answers = AnswerStore(store)
        model = state / "test.gguf"
        model.write_bytes(b"test model")
        label = "Studio computer"
        service = LinkService(answers, store, model)
        self.addCleanup(service.close)
        service._hasher.join(2)
        enrol = service.handle("POST", "/v1/enrol", {}, proto.dumps({"pc_label": label, "key": KEY.hex()}))
        self.assertEqual(enrol.status, 202)
        self.assertTrue(service.allow(proto.code(label, KEY)))
        question = "Question"
        interrupted = answers.ask("gpu", question)["id"]

        def request(phone, target, action, *, hello=False):
            result = []
            paths = [("/v1/hello",), ("/v1/status",)] if hello else [(target,)]
            self.exchange(phone, paths, lambda: result.append(action()), service=service)
            return result[0]

        phone, old = self.paired()
        request(phone, None, old.hello, hello=True)
        status, work = request(phone, WIRELESS_WORK, lambda: old.send("GET", WORK))
        self.assertEqual(status, 200)
        if prefix:
            target = f"/v1/runs/{work['lease']}/text"
            body = proto.dumps({"offset": 0, "text": prefix, "done": False, "finish": None})
            self.assertEqual(request(phone, target, lambda: old.send("POST", target, body)),
                             (200, {"acked": len(prefix.encode("utf-8"))}))

        phone, new = self.paired()
        self.assertTrue(old.interrupted)
        request(phone, None, new.hello, hello=True)

        def wireless_poll():
            return request(phone, WIRELESS_WORK, lambda: new.send("GET", WORK))

        self.assertEqual(wireless_poll(), (204, {}))
        # Exercise the real legacy poll against this same answer. It rotates the lease
        # regardless of whether any text was acknowledged.
        status, rotated = request(phone, WORK, lambda: network.NetworkPC.send(new, "GET", WORK))
        self.assertEqual(status, 200)
        self.assertNotEqual(rotated["lease"], work["lease"])
        self.assertEqual(rotated["partial"], prefix)

        request(phone, "/v1/status", new.status)
        for _ in range(3):
            self.assertEqual(wireless_poll(), (204, {}))
        request(phone, "/v1/status", new.status)
        self.assertEqual(answers.get(interrupted)["state"], "paused")
        self.assertEqual(answers.get(interrupted)["text"], prefix)
        self.assertEqual(wireless_poll(), (204, {}))

        # The phone's Retry cancels the old answer and queues the same question again.
        service.cancel(interrupted)
        retry = answers.ask("gpu", question)["id"]
        status, offer = wireless_poll()
        self.assertEqual(status, 200)
        self.assertEqual((offer["question"], offer["partial"]), (question, ""))
        self.assertNotIn(offer["lease"], (work["lease"], rotated["lease"]))
        self.assertEqual(answers.get(retry)["state"], "loading")
        self.assertEqual(answers.get(interrupted)["text"], prefix)

    def test_interrupted_work_requires_retry_before_first_text_ack(self):
        self.check_interrupted_answer("")

    def test_interrupted_work_requires_retry_after_first_text_ack(self):
        self.check_interrupted_answer("Café")
