# SPDX-License-Identifier: Apache-2.0
import queue
import socket
import ssl
import stat
import tempfile
import threading
import time
import unittest
from email.message import Message
from pathlib import Path
from unittest.mock import Mock, patch

import gpu_link_network_mode as network
import gpu_link_network_pin as pinning
import gpu_link_worker as worker
import opos
from gpu_link_network_discovery import LocalSubnet
from gpu_link_wireless_cli import FileProtector
from gpu_link_wireless_listener import Binding, Identity, WirelessListener, certificate_der
from gpu_link_wireless_store import WirelessPairings
from opos import gpu_link_proto as proto

BINDING = Binding("127.0.0.1", LocalSubnet("127.0.0.1/32", "test", "wifi"))
KEY = b"a" * proto.KEY_BYTES
EPOCH = b"b" * proto.EPOCH_BYTES
LEASE = b"c" * proto.LEASE_BYTES
WORK = "/v1/work?wait=0"
WIRELESS_WORK = "/v1/work?wait=0&waiting=1"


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

    def tls(self, identity=None, version=ssl.TLSVersion.TLSv1_3):
        context = pinning.client_context()
        context.minimum_version = context.maximum_version = version
        if identity:
            context.load_cert_chain(identity.certificate, identity.private_key)
        phone = context.wrap_socket(self.dial())
        self.addCleanup(phone.close)
        return phone

    def paired(self):
        phone = self.tls(self.phone)
        pinning.verify_leaf(phone, self.companion.pin)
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

    def test_explicit_enrolment_leaf_never_enters_worker(self):
        received = queue.Queue()
        self.listener.enrolment_certificate = lambda: certificate_der(self.unknown.certificate)
        self.listener.on_enrolment = lambda sock, leaf: received.put(leaf)
        self.tls(self.unknown)
        self.assertEqual(received.get(timeout=2), certificate_der(self.unknown.certificate))
        self.assertTrue(self.sessions.empty())

    def test_store_ignores_damaged_anchor_and_rejects_mismatched_leaf(self):
        with self.assertRaises(pinning.CorruptPairingError):
            self.store.save(certificate_der(self.unknown.certificate), self.record)
        (self.store.path / f"{self.phone.pin}.pem").write_text("damaged", encoding="ascii")
        self.assertEqual(self.store.phones(), {})

    def reply(self, stream, target, payload=None, status=200, signature=True, *, service=None):
        request = stream.readline().decode().strip()
        method, path, version = request.split()
        self.assertEqual((path, version), (target, "HTTP/1.1"))
        headers = {}
        while (line := stream.readline()) != b"\r\n":
            name, value = line.decode().strip().split(": ", 1)
            headers[name.lower()] = value
        self.assertEqual(headers["connection"], "keep-alive")
        self.assertEqual(headers["host"], f"127.0.0.1:{self.port}")
        self.assertEqual(headers["x-link-pc"], proto.pc_id(KEY))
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
            self.assertEqual(headers["x-link-mac"], proto.request_mac(KEY, EPOCH, method, target, "", nonce, body))
            mac = proto.reply_mac(KEY, nonce, status, "", payload) if signature else "0" * 64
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
