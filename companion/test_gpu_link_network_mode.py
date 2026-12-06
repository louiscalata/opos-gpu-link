# SPDX-License-Identifier: Apache-2.0
import http.client
import io
import struct
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest.mock import patch

import gpu_link_network_discovery as discovery
import gpu_link_network_mode as mode
import gpu_link_network_pin as pinning
import gpu_link_play_enrol as enrolment
import gpu_link_play_pair as pair
import gpu_link_worker as worker
from opos import gpu_link_proto as proto

SUBNETS = (discovery.LocalSubnet("192.168.4.0/24", "en0", "wifi"),)
ADDRESS = "192.168.4.9"
PORT = 8767
LEAF = b"phone leaf"
PIN = pair.cert_fingerprint(LEAF).hex()
LABEL = "Studio computer"
LEASE = bytes(proto.LEASE_BYTES).hex()


class Protector:
    def seal(self, value):
        return value

    def open(self, value):
        return value


class InMemoryTLS:
    """Socket double below HTTPSConnection, including the peer certificate."""

    def __init__(self, phone):
        self.phone = phone
        self.leaf = phone.leaf
        self.closed = False
        self.written = b""
        self.reply = None

    def version(self):
        return "TLSv1.3"

    def getpeercert(self, binary_form=False):
        assert binary_form
        return self.leaf

    def close(self):
        self.closed = True

    def shutdown(self, how):
        self.closed = True

    def settimeout(self, timeout):
        pass

    def sendall(self, data):
        assert not self.closed
        self.written += data
        head, separator, body = self.written.partition(b"\r\n\r\n")
        if not separator:
            return
        first, *fields = head.decode("ascii").split("\r\n")
        method, path, version = first.split()
        headers = dict(field.split(": ", 1) for field in fields)
        assert version == "HTTP/1.1" and headers["Host"] == f"{ADDRESS}:{PORT}"
        if len(body) < int(headers.get("Content-Length", "0")):
            return
        assert int(headers.get("Content-Length", "0")) == len(body)
        self.written = b""
        assert self.reply is None
        self.reply = self.phone.respond(self, method, path, headers, body)

    def makefile(self, *args, **kwargs):
        reply, self.reply = self.reply, None
        if callable(reply):
            reply = reply()
        status, raw, mac = reply
        reply = f"HTTP/1.1 {status} Reply\r\nContent-Length: {len(raw)}\r\n".encode()
        if mac is not None:
            reply += f"X-Link-Mac: {mac}\r\n".encode()
        if self.phone.approval == "phone-declined" and b"phone-declined" in raw:
            reply += b"Connection: close\r\n"
        return io.BytesIO(reply + b"\r\n" + raw)


def unpack_frames(raw):
    fields = []
    while raw:
        length, = struct.unpack(">I", raw[:4])
        fields.append(raw[4:4 + length])
        assert len(fields[-1]) == length
        raw = raw[4 + length:]
    return fields


class Phone:
    def __init__(self):
        self.leaf = LEAF
        self.connections = []
        self.calls = []
        self.pending_key = self.key = None
        self.epoch = bytes(proto.EPOCH_BYTES)
        self.approval = "phone-approved"
        self.approval_delay = 0
        self.real_approval = False
        self.bad_status = False
        self.status_override = None
        self.text = None
        self.nonces = set()

    def connect(self, connection):
        assert (connection.host, connection.port) == (ADDRESS, PORT)
        connection.sock = InMemoryTLS(self)
        self.connections.append(connection.sock)

    def respond(self, sock, method, path, headers, body):
        self.calls.append((method, path, dict(headers)))
        if path == mode.ENROL_PATH:
            assert method == "POST" and headers["Content-Type"] == "application/octet-stream"
            response = self.pair_response(sock, body)
            if response is None:
                return self.approval_reply
            return self.pair_reply(*response)
        return self.signed_response(method, path, headers, body)

    @staticmethod
    def pair_reply(step, *fields):
        return 200, b"".join(map(pair.frame, (pair.VERSION, step.encode(), *fields))), None

    def approval_reply(self):
        if self.approval_delay:
            time.sleep(self.approval_delay)
            self.real_approval = True
        return self.pair_reply(self.approval, pair.confirm_tag(self.approval, *self.transcript))

    def pair_response(self, sock, body):
        version, step, *fields = unpack_frames(body)
        assert version == pair.VERSION
        if step == b"commit":
            self.real_approval = False
            self.candidate_socket = sock
            self.label, self.commitment = fields
            self.request_id = bytes(pair.REQUEST_ID_BYTES)
            self.np = bytes(pair.SECRET_BYTES)
            return "challenge", self.request_id, self.np
        assert sock is self.candidate_socket
        if step == b"reveal":
            self.pending_key, nc = fields
            fp = pair.cert_fingerprint(sock.leaf)
            assert pair.verify_commitment(self.commitment, fp, self.pending_key, nc, self.label)
            self.code = pair.display_code(pair.code_hash(fp, self.pending_key, nc, self.np, self.label))
            self.transcript = (self.pending_key, fp, self.request_id, self.commitment, nc, self.np, self.label)
            return None
        assert self.real_approval
        name = step.decode()
        assert pair.verify_confirm_tag(fields[0], name, *self.transcript)
        if name == "companion-confirm":
            return "phone-confirm", pair.confirm_tag("phone-confirm", *self.transcript)
        assert name == "companion-saved"
        self.key = self.pending_key
        return "phone-ready", pair.confirm_tag("phone-ready", *self.transcript)

    def signed_response(self, method, path, headers, body):
        route = proto.parse_target(method, path)[0]
        if self.key is None:
            return 401, b"", None
        assert headers["X-Link-Pc"] == proto.pc_id(self.key)
        if route == "hello":
            assert "X-Link-Mac" not in headers
            return 200, proto.hello_body("Phone", self.epoch, proto_version=proto.PROTO), None
        nonce = bytes.fromhex(headers["X-Link-Nonce"])
        assert nonce not in self.nonces
        self.nonces.add(nonce)
        if headers["X-Link-Mac"] != proto.request_mac(self.key, self.epoch, method, path, "", nonce, body):
            return 401, b"", None
        status, value = self.work_response(route, body)
        raw = proto.dumps(value)
        return status, raw, proto.reply_mac(self.key, nonce, status, "", raw)

    def work_response(self, route, body):
        if route in {"status", "lane_status"}:
            proto.parse_status(body)
            if self.status_override is not None:
                return self.status_override
            return (503, {"error": "state"}) if self.bad_status else (200, {"cancel": None, "proto": proto.PROTO})
        if route == "work":
            return 200, {"lease": LEASE, "model_sha256": "00" * 32, "question": "Hi", "partial": ""}
        if route == "lane_work":
            return 200, {"lease": LEASE, "model_id": "model", "question": "Hi", "partial": ""}
        if route == "advertise":
            return 200, {"accepted": len(proto.parse_advertise(body))}
        assert route == "text"
        self.text = proto.parse_text(body)
        return 200, {"acked": len(self.text["data"])}


class Answer:
    def snapshot(self):
        return b"OK", True, "stop", None, False

    def close(self):
        pass


class NetworkModeTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name)
        self.saver = self.open_store()
        self.phone = Phone()
        patcher = patch.object(http.client.HTTPSConnection, "connect", autospec=True, side_effect=self.phone.connect)
        patcher.start()
        self.addCleanup(patcher.stop)
        # Exercise the transport with a fake TLS socket even on hosts lacking TLS 1.3.
        patcher = patch.object(pinning, "client_context", return_value=None)
        patcher.start()
        self.addCleanup(patcher.stop)

    def open_store(self):
        return mode.PinStoreSaver(pinning.PinKeyStore(self.path, Protector()))

    def candidate(self):
        candidate = mode.SelectedCandidate(ADDRESS, PORT, SUBNETS)
        self.addCleanup(candidate.close)
        return candidate

    def approve(self, candidate):
        code, attempt = candidate.enrol(self.saver, LABEL.encode())
        self.assertIsNone(self.saver.load(PIN, ADDRESS, PORT))
        self.assertEqual(code, self.phone.code)
        self.phone.real_approval = True
        self.assertEqual(candidate.receive(time.monotonic() + 3 * mode.REQUEST_LIMIT), "phone-approved")
        candidate.codes_match(attempt)
        self.assertEqual(candidate.receive(), "phone-confirm")
        self.assertEqual(candidate.receive(), "phone-ready")

    def reconnect(self):
        pairing, key = self.open_store().load(PIN, ADDRESS, PORT)
        return mode.NetworkPC(pairing, key, LABEL, SUBNETS)

    def test_adb_absent_discover_pair_reload_and_answer(self):
        browse = (
            discovery.BrowseResult("other", {b"v": b"1", b"id": b"other"}, ("192.168.4.8",), PORT),
            discovery.BrowseResult("selected", {b"v": b"1", b"id": b"hint"}, (ADDRESS,), PORT),
        )
        with (patch.dict("os.environ", {"PATH": str(self.path)}),
              patch("subprocess.Popen", side_effect=AssertionError("program launch")),
              patch("shutil.which", side_effect=AssertionError("program lookup"))):
            responders = discovery.filter_responders(
                browse, SUBNETS, version_key=b"v", instance_key=b"id", expected_version=b"1")
            self.assertEqual(len(responders), 2)
            selected = responders[1]
            self.assertEqual(self.phone.connections, [])
            candidate = mode.SelectedCandidate(selected.address, selected.port, SUBNETS)
            self.addCleanup(candidate.close)
            self.approve(candidate)
            self.assertEqual(candidate.instance_id, PIN)
            self.assertEqual(len(self.phone.connections), 1)
            self.assertTrue(self.phone.connections[0].closed)
            pc = self.reconnect()
            answer_worker = worker.AnswerWorker(pc, lambda job: Answer(), emit=lambda line: None)
            answer_worker.step()
            self.assertEqual(self.phone.text, {"offset": 0, "data": b"OK", "done": True, "finish": "stop"})
            paths = [path for _, path, _ in self.phone.calls]
            self.assertEqual(paths[:4], [mode.ENROL_PATH] * 4)
            self.assertEqual(paths[4:6], ["/v1/hello", "/v1/status"])
            self.assertLess(paths.index("/v1/status"), paths.index("/v1/work?wait=0"))
            self.assertEqual(self.phone.calls[4][2]["X-Link-Pc"], proto.pc_id(self.phone.key))
            self.assertEqual(pc.label_epoch, self.phone.epoch)

    def test_rogue_approval_and_decline_are_refused(self):
        for step in ("phone-approved", "phone-declined", "phone-confirm"):
            with self.subTest(step=step):
                self.phone.approval = step
                candidate = self.candidate()
                _, attempt = candidate.enrol(self.saver, LABEL.encode())
                if step == "phone-confirm":
                    with self.assertRaises(enrolment.EnrolmentError):
                        candidate.receive(time.monotonic() + 3 * mode.REQUEST_LIMIT)
                else:
                    self.assertEqual(candidate.receive(time.monotonic() + 3 * mode.REQUEST_LIMIT), step)
                    if step == "phone-approved":
                        candidate.codes_do_not_match(attempt)
                self.assertTrue(self.phone.connections[-1].closed)
                self.assertIsNone(self.saver.load(PIN, ADDRESS, PORT))
                self.assertIsNone(self.phone.key)
        self.assertEqual(len(self.phone.calls), 6)

    def test_local_confirmation_first_still_waits_for_phone(self):
        candidate = self.candidate()
        code, attempt = candidate.enrol(self.saver, LABEL.encode())
        self.assertEqual(code, self.phone.code)
        candidate.codes_match(attempt)
        self.assertEqual(len(self.phone.calls), 2)
        self.assertIsNone(self.saver.load(PIN, ADDRESS, PORT))
        self.phone.real_approval = True
        self.assertEqual(candidate.receive(time.monotonic() + 3 * mode.REQUEST_LIMIT), "phone-approved")
        self.assertEqual(candidate.receive(), "phone-confirm")
        self.assertEqual(candidate.receive(), "phone-ready")

    def test_delayed_owner_approval_in_both_confirmation_orders(self):
        for local_first in (False, True):
            with self.subTest(local_first=local_first):
                candidate = self.candidate()
                _, attempt = candidate.enrol(self.saver, LABEL.encode())
                if local_first:
                    candidate.codes_match(attempt)
                self.phone.approval_delay = mode.REQUEST_LIMIT + 0.05
                self.assertEqual(candidate.receive(time.monotonic() + 3 * mode.REQUEST_LIMIT), "phone-approved")
                self.phone.approval_delay = 0
                if not local_first:
                    with self.assertRaisesRegex(enrolment.EnrolmentError, "no pending"):
                        candidate.receive()
                    candidate.codes_match(attempt)
                self.assertEqual(candidate.receive(), "phone-confirm")
                self.assertEqual(candidate.receive(), "phone-ready")
                self.assertTrue(self.saver.forget(PIN))

    def test_deadline_expires_before_and_after_approval(self):
        for local_first in (False, True):
            with self.subTest(local_first=local_first):
                candidate = self.candidate()
                _, attempt = candidate.enrol(self.saver, LABEL.encode())
                if local_first:
                    candidate.codes_match(attempt)
                self.phone.real_approval = True
                self.assertEqual(candidate.receive(time.monotonic() + mode.REQUEST_LIMIT), "phone-approved")
                with patch.object(mode.time, "monotonic", return_value=float("inf")):
                    with self.assertRaisesRegex(enrolment.EnrolmentError, "deadline expired"):
                        (candidate.receive() if local_first else candidate.codes_match(attempt))
                self.assertTrue(self.phone.connections[-1].closed)
                self.assertIsNone(self.saver.load(PIN, ADDRESS, PORT))
        candidate = self.candidate()
        candidate.enrol(self.saver, LABEL.encode())
        with self.assertRaisesRegex(enrolment.EnrolmentError, "deadline expired"):
            candidate.receive(time.monotonic() - 1)
        self.assertTrue(self.phone.connections[-1].closed)

    def test_cancel_wakes_blocked_receive(self):
        candidate = self.candidate()
        _, attempt = candidate.enrol(self.saver, LABEL.encode())
        entered = threading.Event()
        released = threading.Event()
        sock = self.phone.connections[-1]

        def blocked_reply(*args, **kwargs):
            entered.set()
            if not released.wait(2 * mode.REQUEST_LIMIT):
                raise TimeoutError("cancel did not wake receive")
            raise OSError("connection closed")

        def shutdown(how):
            sock.closed = True
            released.set()

        sock.shutdown = shutdown
        result = []
        with patch.object(candidate._connection, "getresponse", side_effect=blocked_reply):
            thread = threading.Thread(target=lambda: result.append(self._receive_result(candidate)))
            thread.start()
            self.assertTrue(entered.wait(mode.REQUEST_LIMIT))
            candidate.codes_do_not_match(attempt)
            thread.join(mode.REQUEST_LIMIT)
        self.assertFalse(thread.is_alive())
        self.assertIn(result, (["EnrolmentError"], ["OSError"]))
        self.assertIsNone(self.saver.load(PIN, ADDRESS, PORT))
        self.assertEqual(len(self.phone.calls), 2)

    def test_saved_record_survives_window_deadline_before_phone_ready(self):
        candidate = self.candidate()
        _, attempt = candidate.enrol(self.saver, LABEL.encode())
        self.phone.real_approval = True
        deadline = time.monotonic() + 3 * mode.REQUEST_LIMIT
        self.assertEqual(candidate.receive(deadline), "phone-approved")
        candidate.codes_match(attempt)
        self.assertEqual(candidate.receive(), "phone-confirm")
        self.assertIsNotNone(self.saver.load(PIN, ADDRESS, PORT))
        with patch.object(mode.time, "monotonic", return_value=deadline + 1):
            self.assertEqual(candidate.receive(), "phone-ready")

    def test_automatic_replies_use_request_limit(self):
        candidate = self.candidate()
        _, attempt = candidate.enrol(self.saver, LABEL.encode())
        self.phone.real_approval = True
        candidate.receive(time.monotonic() + 10 * mode.REQUEST_LIMIT)
        candidate.codes_match(attempt)
        with patch.object(candidate, "_receive", wraps=candidate._receive) as receive:
            candidate.receive()
            self.assertLessEqual(receive.call_args.args[2] - time.monotonic(), mode.REQUEST_LIMIT)

    def test_close_before_receive_reports_enrolment_error(self):
        candidate = self.candidate()
        candidate.enrol(self.saver, LABEL.encode())
        with patch.object(candidate, "_receive", wraps=candidate._receive) as receive:
            candidate.close()
            with self.assertRaises(enrolment.EnrolmentError):
                receive((b"phone-approved",), (pair.SECRET_BYTES,))

    def test_approval_after_deadline_is_rejected(self):
        candidate = self.candidate()
        candidate.enrol(self.saver, LABEL.encode())
        self.phone.approval_delay = 0.05
        with self.assertRaises((enrolment.EnrolmentError, TimeoutError)):
            candidate.receive(time.monotonic() + 0.01)
        self.assertTrue(self.phone.connections[-1].closed)
        self.assertIsNone(self.saver.load(PIN, ADDRESS, PORT))

    @staticmethod
    def _receive_result(candidate):
        try:
            candidate.receive(time.monotonic() + 3 * mode.REQUEST_LIMIT)
        except (enrolment.EnrolmentError, OSError) as exc:
            return type(exc).__name__
        return "unexpected success"

    def test_pre_enrolment_actions_raise_enrolment_error(self):
        candidate = self.candidate()
        for action in (lambda: candidate.receive(), lambda: candidate.codes_match(object()),
                       lambda: candidate.codes_do_not_match(object())):
            with self.assertRaises(enrolment.EnrolmentError):
                action()

    def test_atomic_save_has_no_partial_record_on_link_failure(self):
        record = mode.NetworkPairing(PIN, ADDRESS, PORT, PIN, proto.pc_id(bytes(32)), PIN)
        with patch("gpu_link_network_pin.os.link", side_effect=OSError("write failure")):
            with self.assertRaises(pinning.PairingStoreError):
                self.saver.save(record, bytes(32))
        self.assertEqual(list(self.path.iterdir()), [])
        self.approve(self.candidate())
        self.assertEqual(len(list(self.path.glob("*.key"))), 1)

    def test_pinned_reconnect_refuses_mismatch_before_http(self):
        self.approve(self.candidate())
        self.phone.leaf = b"other leaf"
        self.phone.calls.clear()
        with self.assertRaises(pinning.PinMismatchError):
            self.reconnect().hello()
        self.assertTrue(self.phone.connections[-1].closed)
        self.assertEqual(self.phone.connections[-1].written, b"")
        self.assertEqual(self.phone.calls, [])

    def test_failed_signed_status_blocks_work_and_text(self):
        self.approve(self.candidate())
        pc = self.reconnect()
        self.phone.bad_status = True
        with self.assertRaisesRegex(worker.RetryError, "confirmation unavailable"):
            pc.hello()
        self.assertIsNone(pc.epoch)
        for method, target in (("GET", "/v1/work?wait=0"), ("POST", f"/v1/runs/{LEASE}/text")):
            with self.assertRaisesRegex(worker.ToolError, "confirmation required"):
                pc.send(method, target)
        self.assertEqual([path for _, path, _ in self.phone.calls[-2:]], ["/v1/hello", "/v1/status"])

    def test_worker_recovers_after_transient_status_confirmation(self):
        self.approve(self.candidate())
        pc = self.reconnect()
        answer_worker = worker.AnswerWorker(pc, lambda job: Answer(), emit=lambda line: None)
        self.phone.bad_status = True
        answer_worker.step()
        self.assertIsNone(pc.epoch)
        self.assertIsNone(self.phone.text)
        self.phone.bad_status = False
        answer_worker.retry_at = 0
        answer_worker.step()
        self.assertEqual(self.phone.text, {"offset": 0, "data": b"OK", "done": True, "finish": "stop"})

    def test_transient_status_classes_keep_work_gate_closed(self):
        self.approve(self.candidate())
        for status, value in ((429, {"error": "busy"}), (500, {"error": "busy"}),
                              (400, {"error": "state"})):
            with self.subTest(status=status):
                self.phone.status_override = status, value
                pc = self.reconnect()
                with self.assertRaises(worker.RetryError):
                    pc.hello()
                self.assertIsNone(pc.epoch)
                with self.assertRaisesRegex(worker.ToolError, "confirmation required"):
                    pc.send("GET", "/v1/work?wait=0")
        self.phone.status_override = None

    def test_epoch_rollover_confirms_before_worker_retry(self):
        self.approve(self.candidate())
        pc = self.reconnect()
        pc.hello()
        self.phone.epoch = bytes([1]) * proto.EPOCH_BYTES
        self.phone.calls.clear()
        answer_worker = worker.AnswerWorker(pc, lambda job: Answer(), emit=lambda line: None)
        answer_worker.next_status = float("inf")
        answer_worker.step()
        self.assertEqual([path for _, path, _ in self.phone.calls[:4]],
                         ["/v1/work?wait=0", "/v1/hello", "/v1/status", "/v1/work?wait=0"])
        self.assertEqual(pc.label_epoch, self.phone.epoch)
        self.assertEqual(pc.key, self.phone.key)

    def test_phone_forget_requires_explicit_local_forget_and_fresh_pairing(self):
        self.approve(self.candidate())
        pc = self.reconnect()
        pc.hello()
        self.phone.key = None
        answer_worker = worker.AnswerWorker(pc, lambda job: Answer(), emit=lambda line: None)
        with self.assertRaisesRegex(mode.PairingForgottenError, "no longer knows"):
            answer_worker.step()
        self.assertEqual(self.phone.calls[-1][1], "/v1/hello")
        count = len(self.phone.calls)
        with self.assertRaisesRegex(worker.ToolError, "Forget this phone"):
            self.candidate().enrol(self.saver, LABEL.encode())
        self.assertEqual(len(self.phone.calls), count)
        self.assertTrue(self.saver.forget(PIN))
        self.approve(self.candidate())
        self.assertNotEqual(pc.key, self.phone.key)
        self.reconnect().hello()

    def test_signed_advertisement_and_lanes(self):
        self.approve(self.candidate())
        pc = self.reconnect()
        pc.hello()
        self.assertEqual(pc.send("POST", "/v1/advertise", proto.dumps({"models": []}))[1], {"accepted": 0})
        for lane in ("g1", "g2", "g3"):
            self.assertEqual(pc.send("GET", f"/v1/lanes/{lane}/work?wait=0")[1]["model_id"], "model")
            status_body = proto.dumps(dict(state="ready", lease=None, copied=None, total=None,
                                           gpu=None, tokens=None, tps=None, error=None))
            self.assertEqual(pc.send("POST", f"/v1/lanes/{lane}/status", status_body)[0], 200)
        for target in ("/v1/app-control", "/v1/models/" + "0" * 64, "/v1/lanes/g4/work?wait=0"):
            with self.assertRaisesRegex(worker.ToolError, "unsupported Play route"):
                pc.send("GET", target)

    def test_scoped_host_and_public_address_refusal(self):
        self.assertEqual(mode.host_header("fe80::1%usb0", PORT), f"[fe80::1]:{PORT}")
        with self.assertRaises(worker.ToolError):
            mode.SelectedCandidate("8.8.8.8", PORT, SUBNETS)
        self.assertEqual(self.phone.connections, [])
