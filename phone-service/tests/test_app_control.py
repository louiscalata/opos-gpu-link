# SPDX-License-Identifier: Apache-2.0
"""SEC-01: pairing actions need a proof from the OPOS app made with the launcher control key."""

from __future__ import annotations

import contextlib
import http.client
import io
import json
import os
import stat
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import run_link
from opos import app_control, gpu_link_server, link_api
from opos import gpu_link_proto as proto
from opos.ai_answers import AnswerStore
from opos.app_control import REFUSAL, STALE, AppControl
from opos.gpu_link import LinkService
from opos.store import Store

from tests.gpu_link_fake_pc import Clock, FakePC, RandomBytes

NO_REFUSALS = "There are no pairing refusals to clear."

VECTOR_KEY = bytes(range(32))


class VectorTests(unittest.TestCase):
    def test_shared_vectors(self):
        cases = [
            ("allow", "123456", "00112233445566778899aabbccddeeff",
             "81a9adb2434d8003ec2c0bb01b11e9c6cd0877e780b74a602368fda96677c3c8"),
            ("forget", "3bdde51499026e60", "ffeeddccbbaa99887766554433221100",
             "802c6324baeb5af849a83e6f12a8b3c8083369850acb7f2f6109e25ba7e03cb5"),
            ("control_check", "", "0123456789abcdef0123456789abcdef",
             "d047994232b8c87c2a211476cd40f7316988b11c145263d811f4f33a21b08e70"),
        ]
        for action, arg, challenge, expected in cases:
            with self.subTest(action=action):
                self.assertEqual(app_control.proof(VECTOR_KEY, action, arg, challenge), expected)


class Temp(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(dir=Path(__file__).parent)
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.store = Store(self.root / "state")
        self.file = self.root / "state" / "app-control.json"

    def saved(self):
        return json.loads(self.file.read_text())


class KeyFileTests(Temp):
    def test_created_once_private_and_kept_across_restarts(self):
        first = AppControl(self.store)
        saved = self.saved()
        self.assertRegex(saved["key"], r"\A[0-9a-f]{64}\Z")
        self.assertIs(saved["issued"], False)
        self.assertEqual(stat.S_IMODE(self.file.stat().st_mode), 0o600)
        self.assertTrue(first.ready)
        AppControl(self.store).key_for_pc()
        self.assertEqual(self.saved(), {**saved, "issued": True})
        self.assertEqual(AppControl(self.store).key_for_pc(), saved["key"])

    def test_corrupt_file_fails_closed_without_logging_the_key(self):
        good = AppControl(self.store)
        key = self.saved()["key"]
        for raw in (json.dumps({"key": key, "issued": False}),  # no schema
                    json.dumps({"key": key.upper(), "issued": False, "schema": 1}),
                    json.dumps({"key": key, "issued": "no", "schema": 1}),
                    "not json"):
            with self.subTest(raw=raw):
                self.file.write_text(raw)
                err = io.StringIO()
                with contextlib.redirect_stderr(err):
                    control = AppControl(self.store)
                self.assertFalse(control.ready)
                self.assertEqual(len(err.getvalue().splitlines()), 1)
                self.assertNotIn(key, err.getvalue())
                self.assertNotIn(key.upper(), err.getvalue())
                self.assertEqual(self.file.read_text(), raw)  # left for the owner, never replaced
                challenge = control.snapshot()["challenge"]
                good_proof = app_control.proof(bytes.fromhex(key), "control_check", "", challenge)
                self.assertEqual(control.check("control_check", "", good_proof, paired=True), "refused")
                with self.assertRaises(app_control.ControlError):
                    control.key_for_pc()
        self.assertTrue(good.ready)

    def test_proof_grammar(self):
        control = AppControl(self.store, RandomBytes())
        key = bytes.fromhex(self.saved()["key"])
        challenge = control.snapshot()["challenge"]
        self.assertRegex(challenge, r"\A[0-9a-f]{32}\Z")
        right = app_control.proof(key, "allow", "123456", challenge)
        bad = [
            ("deny", "123456", right),  # another action
            ("allow", "123457", right),  # another code
            ("allow", "123456", app_control.proof(key, "allow", "123456", "0" * 32)),  # another challenge
            ("allow", "123456", right.upper()),
            ("allow", "123456", right[:-1]),
            ("allow", "123456", None),
            ("allow", "12345", app_control.proof(key, "allow", "12345", challenge)),
            ("forget", "", app_control.proof(key, "forget", "", challenge)),  # forget needs the pc id
            ("forget", "ABCDEF0123456789", app_control.proof(key, "forget", "ABCDEF0123456789", challenge)),
            ("reopen", "x", app_control.proof(key, "reopen", "x", challenge)),
            ("ask", "", app_control.proof(key, "ask", "", challenge)),
        ]
        for action, arg, given in bad:
            with self.subTest(action=action, arg=arg):
                self.assertEqual(control.check(action, arg, given, paired=True), "refused")
                self.assertEqual(control.snapshot()["challenge"], challenge)
        self.assertEqual(control.check("allow", "123456", right, paired=True), "ok")
        self.assertNotEqual(control.snapshot()["challenge"], challenge)

    def test_first_pairing_needs_no_proof_only_for_allow_deny_and_reopen(self):
        control = AppControl(self.store, RandomBytes())
        key = bytes.fromhex(self.saved()["key"])
        challenge = control.snapshot()["challenge"]
        for action, arg in (("allow", "123456"), ("deny", "123456"), ("reopen", "")):
            for given in (None, "0" * 64, "nope", app_control.proof(b"W" * 32, action, arg, challenge)):
                with self.subTest(action=action, given=given):
                    self.assertEqual(control.check(action, arg, given, paired=False), "ok")
                    self.assertEqual(control.snapshot()["challenge"], challenge)  # ignored, not used
        for action, arg in (("forget", "0" * 16), ("control_check", "")):
            with self.subTest(action=action):
                self.assertEqual(control.check(action, arg, None, paired=False), "refused")
        # A valid proof is fine too, and it is used up as usual.
        self.assertEqual(control.check("allow", "123456", app_control.proof(key, "allow", "123456", challenge),
                                       paired=False), "ok")
        self.assertNotEqual(control.snapshot()["challenge"], challenge)

    def test_strict_mode_needs_a_proof_for_the_first_pairing(self):
        control = AppControl(self.store, RandomBytes(), strict_first_pair=True)
        key = bytes.fromhex(self.saved()["key"])
        self.assertEqual(control.check("allow", "123456", None, paired=False), "refused")
        self.assertEqual(control.check("deny", "123456", "0" * 64, paired=False), "refused")
        self.assertEqual(control.check("reopen", "", None, paired=False), "refused")
        challenge = control.snapshot()["challenge"]
        self.assertEqual(control.check("allow", "123456", app_control.proof(key, "allow", "123456", challenge),
                                       paired=False), "ok")

    def test_new_key_replaces_c_unissued_and_private(self):
        control = AppControl(self.store, RandomBytes())
        old = control.key_for_pc()
        self.assertIs(self.saved()["issued"], True)
        challenge = control.snapshot()["challenge"]
        control.new_key()
        saved = self.saved()
        self.assertNotEqual(saved["key"], old)
        self.assertIs(saved["issued"], False)
        self.assertEqual(stat.S_IMODE(self.file.stat().st_mode), 0o600)
        self.assertNotEqual(control.snapshot()["challenge"], challenge)
        now = control.snapshot()["challenge"]
        self.assertEqual(control.check("control_check", "", app_control.proof(bytes.fromhex(old), "control_check",
                                                                              "", now), paired=True), "refused")
        self.assertEqual(AppControl(self.store).key_for_pc(), saved["key"])  # survives a restart

    def test_failed_new_key_write_keeps_the_old_key(self):
        control = AppControl(self.store, RandomBytes())
        old = self.saved()["key"]
        with mock.patch.object(self.store, "write_json", side_effect=OSError("disk")):
            with self.assertRaises(OSError):
                control.new_key()
        self.assertEqual(self.saved()["key"], old)
        self.assertEqual(control.key_for_pc(), old)


class Base(Temp):
    def setUp(self):
        super().setUp()
        self.answers = AnswerStore(self.store)
        self.clock = Clock()
        self.link = self.service()
        self.pc = FakePC(self.link)
        self.assertEqual(self.pc.hello().status, 200)

    def service(self, **switches):
        link = LinkService(self.answers, self.store, clock=self.clock, rand=RandomBytes(), **switches)
        self.addCleanup(link.close)
        return link

    def api(self):
        api = link_api.LinkApi(None, answers=lambda: self.answers, link=lambda: self.link)
        self.addCleanup(api.close)
        return api

    def key(self):
        return bytes.fromhex(self.saved()["key"])

    def proof(self, action, arg=""):
        return app_control.proof(self.key(), action, arg, self.link.snapshot()["control"]["challenge"])

    def pair(self, api):
        self.assertEqual(self.pc.enrol().status, 202)
        status, data = api.post({"action": "allow", "code": self.pc.code, "proof": self.proof("allow", self.pc.code)})
        self.assertEqual(status, 200, data)
        self.assertEqual(self.pc.hello().status, 200)
        return data["gpu"]["link"]["pc"]["id"]

    def state(self):
        link = self.link.snapshot()
        return link["pc"], link["pending"], link["enrol"], self.store.read_json("gpu-link-pc.json", {})[0]


class RouteTests(Base):
    def test_snapshot_has_the_challenge_and_never_the_key(self):
        api = self.api()
        self.pair(api)
        control = api.snapshot()["gpu"]["link"]["control"]
        self.assertEqual(set(control), {"challenge", "required"})
        self.assertRegex(control["challenge"], r"\A[0-9a-f]{32}\Z")
        self.assertIs(control["required"], True)
        key = self.saved()["key"]
        self.assertNotIn(key, json.dumps(api.snapshot()))
        self.assertNotIn(key, json.dumps(self.link.snapshot()))

    def test_unsigned_request_is_401(self):
        api = self.api()
        self.pair(api)
        reply = self.pc.send("GET", "/v1/app-control")
        self.assertEqual((reply.status, reply.body, reply.headers), (401, b"", ()))
        self.assertIs(self.saved()["issued"], False)
        self.assertFalse(LinkService.unsigned("GET", "/v1/app-control"))
        self.assertEqual(self.link.body_limit("GET", "/v1/app-control"), 0)

    def test_signed_request_gets_a_mac_signed_key_and_marks_it_issued(self):
        api = self.api()
        self.pair(api)
        reply = self.pc.request("GET", "/v1/app-control")  # verify() raises on a bad reply MAC
        self.assertEqual(reply.status, 200)
        self.assertEqual(json.loads(reply.body), {"key": self.saved()["key"]})
        self.assertIs(self.saved()["issued"], True)
        self.assertEqual(proto.parse_target("GET", "/v1/app-control"), ("app_control",))

    def test_rate_limit_is_six_a_minute(self):
        self.pair(self.api())
        for _ in range(6):
            self.assertEqual(self.pc.request("GET", "/v1/app-control").status, 200)
        reply = self.pc.request("GET", "/v1/app-control")
        self.assertEqual((reply.status, json.loads(reply.body)), (429, {"error": "rate"}))
        self.clock.advance(10)
        self.assertEqual(self.pc.request("GET", "/v1/app-control").status, 200)

    def test_corrupt_key_file_is_a_signed_500(self):
        self.pair(self.api())
        self.file.write_text("not json")
        with contextlib.redirect_stderr(io.StringIO()):
            self.link = self.service()
        self.pc.link = self.link
        self.assertEqual(self.pc.hello().status, 200)
        reply = self.pc.request("GET", "/v1/app-control")
        self.assertEqual((reply.status, json.loads(reply.body)), (500, {"error": "state"}))
        self.assertIsNone(self.link.snapshot()["storage"])

    def test_pre_upgrade_pairing_still_authenticates(self):
        other = Store(self.root / "old")
        key = b"K" * 32
        other.write_json("gpu-link-pc.json", {"label": "Test PC", "key": key.hex()}, durable=True)
        before = (self.root / "old" / "gpu-link-pc.json").read_bytes()
        self.assertFalse((self.root / "old" / "app-control.json").exists())
        link = LinkService(AnswerStore(other), other, clock=self.clock, rand=RandomBytes())
        self.addCleanup(link.close)
        pc = FakePC(link, key=key)
        self.assertEqual(pc.hello().status, 200)
        self.assertEqual(pc.status("idle").status, 200)
        self.assertEqual(link.snapshot()["pc"]["label"], "Test PC")
        self.assertEqual(pc.request("GET", "/v1/app-control").status, 200)
        self.assertEqual((self.root / "old" / "gpu-link-pc.json").read_bytes(), before)
        self.assertTrue((self.root / "old" / "app-control.json").exists())


class ActionTests(Base):
    def test_pairing_actions_without_a_proof_are_refused_and_change_nothing(self):
        api = self.api()
        self.assertEqual(self.pc.enrol().status, 202)
        for body in ({"action": "control_check"}, {"action": "forget"}):  # no PC: still need a proof
            with self.subTest(body=body):
                before = self.state()
                self.assertEqual(api.post(body), (400, {"error": REFUSAL}))
                self.assertEqual(self.state(), before)
        ident = self.pair(api)
        # With a computer paired, every pairing action needs a valid proof.
        for body in ({"action": "allow", "code": self.pc.code}, {"action": "deny", "code": self.pc.code},
                     {"action": "allow", "code": self.pc.code, "proof": "0" * 64},
                     {"action": "reopen"}, {"action": "control_check"},
                     {"action": "forget"}, {"action": "forget", "expect": ident},
                     {"action": "forget", "expect": ident, "proof": "0" * 64}):
            with self.subTest(body=body):
                before = self.state()
                self.assertEqual(api.post(body), (400, {"error": REFUSAL}))
                self.assertEqual(self.state(), before)
        self.assertIsNotNone(self.link.snapshot()["pc"])

    def test_first_pairing_without_a_proof_and_after_restarts(self):
        api = self.api()
        self.assertEqual(self.pc.enrol().status, 202)
        status, data = api.post({"action": "allow", "code": self.pc.code})  # no PC paired: no proof needed
        self.assertEqual(status, 200, data)
        ident = data["gpu"]["link"]["pc"]["id"]
        # A restart keeps the pairing, so proofs are still required: the state comes from the file.
        with contextlib.redirect_stderr(io.StringIO()):
            self.link = self.service()
        self.pc.link = self.link
        self.assertEqual(self.pc.hello().status, 200)
        before = self.state()
        self.assertEqual(api.post({"action": "forget", "expect": ident}), (400, {"error": REFUSAL}))
        self.assertEqual(self.state(), before)
        self.assertEqual(api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})[0], 200)
        # Restart with no computer saved: the first-pairing path is open again, proofless and with a bad proof.
        self.link = self.service()
        self.pc = FakePC(self.link, key=b"N" * 32, label="New Mac")
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "deny", "code": self.pc.code, "proof": "1" * 64})[0], 200)
        self.clock.advance(120)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code, "proof": "1" * 64})[0], 200)
        self.assertEqual(self.link.snapshot()["pc"]["label"], "New Mac")

    def test_reopen_needs_no_proof_while_unpaired_so_three_refusals_do_not_lock_pairing(self):
        api = self.api()
        for _ in range(3):
            self.clock.advance(61)  # past the enrol rate limit
            self.assertEqual(self.pc.enrol().status, 202)
            self.assertEqual(api.post({"action": "deny", "code": self.pc.code})[0], 200)
        self.assertEqual(self.link.snapshot()["enrol"], "closed")
        self.clock.advance(61)
        self.assertEqual(self.pc.enrol().status, 403)
        status, data = api.post({"action": "reopen"})  # the app has no key yet: no proof to send
        self.assertEqual(status, 200, data)
        self.assertEqual(self.link.snapshot()["enrol"], "open")
        self.clock.advance(61)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code})[0], 200)
        # Paired: Reopen needs a proof again.
        self.assertEqual(api.post({"action": "reopen"}), (400, {"error": REFUSAL}))
        self.assertEqual(api.post({"action": "reopen", "proof": self.proof("reopen")}),
                         (400, {"error": NO_REFUSALS}))

    def test_three_expired_requests_close_pairing_and_reopen_needs_no_proof(self):
        api = self.api()
        for _ in range(3):
            self.assertEqual(self.pc.enrol().status, 202)
            self.clock.advance(61)  # the request waits 60 seconds, and this is past the enrol rate limit
        self.assertEqual(self.pc.enrol().status, 403)
        self.assertEqual(self.link.snapshot()["enrol"], "closed")
        self.assertEqual(api.post({"action": "reopen"})[0], 200)
        self.clock.advance(61)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code})[0], 200)

    def test_strict_first_pair_refuses_a_proofless_reopen(self):
        self.link = self.service(strict_first_pair=True)
        self.pc.link = self.link
        api = self.api()
        self.assertEqual(api.post({"action": "reopen"}), (400, {"error": REFUSAL}))
        self.assertEqual(api.post({"action": "reopen", "proof": self.proof("reopen")}),
                         (400, {"error": NO_REFUSALS}))

    def test_forget_makes_a_new_key_and_the_old_one_is_refused(self):
        api = self.api()
        ident = self.pair(api)
        first = json.loads(self.pc.request("GET", "/v1/app-control").body)["key"]
        self.assertIs(self.saved()["issued"], True)
        self.assertEqual(api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})[0], 200)
        second = self.saved()
        self.assertNotEqual(second["key"], first)
        self.assertIs(second["issued"], False)
        self.assertEqual(stat.S_IMODE(self.file.stat().st_mode), 0o600)
        # Pair again (first-pairing path), which makes yet another key for the new computer.
        self.clock.advance(120)
        self.pc = FakePC(self.link, key=b"N" * 32, label="New Mac")
        self.assertEqual(self.pc.hello().status, 200)
        ident = self.pair(api)
        third = self.saved()["key"]
        self.assertNotIn(third, (first, second["key"]))
        challenge = self.link.snapshot()["control"]["challenge"]
        for old in (first, second["key"]):
            for action, arg, body in (("forget", ident, {"expect": ident}), ("reopen", "", {}),
                                      ("control_check", "", {})):
                with self.subTest(old=old, action=action):
                    before = self.state()
                    proof = app_control.proof(bytes.fromhex(old), action, arg, challenge)
                    self.assertEqual(api.post({"action": action, **body, "proof": proof}),
                                     (400, {"error": REFUSAL}))
                    self.assertEqual(self.state(), before)
        self.assertEqual(json.loads(self.pc.request("GET", "/v1/app-control").body), {"key": third})
        self.assertEqual(api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})[0], 200)

    def test_allow_replacing_a_computer_makes_a_new_key(self):
        """The API never leaves a request pending while a PC is paired; LinkService still rotates C."""
        old = self.link._control.key_for_pc()  # the old computer had fetched C
        self.assertEqual(self.pc.enrol().status, 202)
        with self.link._lock:
            self.link._pc = ("Old PC", b"O" * 32)
        self.assertTrue(self.link.allow(self.pc.code))
        self.assertNotEqual(self.saved()["key"], old)
        self.assertIs(self.saved()["issued"], False)
        self.assertEqual(self.link.snapshot()["pc"]["label"], self.pc.label)

    def test_corrupt_key_file_refuses_even_the_first_pairing(self):
        self.file.write_text("not json")
        with contextlib.redirect_stderr(io.StringIO()):
            self.link = self.service()
        self.pc.link = self.link
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(self.api().post({"action": "allow", "code": self.pc.code}), (400, {"error": REFUSAL}))
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertEqual(self.file.read_text(), "not json")

    def test_sec01_token_and_visible_code_cannot_approve_over_http(self):
        """Another phone app can fetch the page token and read the code; in strict mode that is not
        enough to allow. (By default the first pairing needs no proof, by design.)"""
        self.link = self.service(strict_first_pair=True)
        self.pc.link = self.link
        server = link_api.AppServer(self.api(), port=0)
        server.start()
        self.addCleanup(server.stop)

        def request(method, path, body=None, headers=None):
            connection = http.client.HTTPConnection("127.0.0.1", server.port, timeout=5)
            try:
                connection.request(method, path, body, headers or {})
                response = connection.getresponse()
                return response.status, response.read()
            finally:
                connection.close()

        attacker = FakePC(self.link, key=b"A" * 32, label="Attacker")
        self.assertEqual(attacker.enrol().status, 202)
        _, page = request("GET", "/ai")
        token = page.decode().split('name="opos-token" content="', 1)[1].split('"', 1)[0]
        _, raw = request("GET", "/api/ai", headers={"X-OPOS-Token": token})
        code = json.loads(raw)["gpu"]["link"]["pending"]["code"]
        self.assertEqual(code, attacker.code)
        headers = {"Content-Type": "application/json", "Origin": f"http://127.0.0.1:{server.port}",
                   "X-OPOS-Token": token}
        for body in ({"action": "allow", "code": code}, {"action": "allow", "code": code, "proof": "f" * 64}):
            status, raw = request("POST", "/api/ai", json.dumps(body).encode(), headers)
            self.assertEqual((status, json.loads(raw)), (400, {"error": REFUSAL}))
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertEqual(self.link.snapshot()["pending"]["code"], code)
        self.assertEqual(self.store.read_json("gpu-link-pc.json", {})[0], {})

    def test_paired_computer_cannot_be_forgotten_or_reopened_over_http_with_the_token(self):
        api = self.api()
        ident = self.pair(api)
        server = link_api.AppServer(api, port=0)
        server.start()
        self.addCleanup(server.stop)

        def request(method, path, body=None, headers=None):
            connection = http.client.HTTPConnection("127.0.0.1", server.port, timeout=5)
            try:
                connection.request(method, path, body, headers or {})
                response = connection.getresponse()
                return response.status, response.read()
            finally:
                connection.close()

        _, page = request("GET", "/ai")
        token = page.decode().split('name="opos-token" content="', 1)[1].split('"', 1)[0]
        headers = {"Content-Type": "application/json", "Origin": f"http://127.0.0.1:{server.port}",
                   "X-OPOS-Token": token}
        for body in ({"action": "forget", "expect": ident}, {"action": "forget", "expect": ident, "proof": "f" * 64},
                     {"action": "reopen"}, {"action": "allow", "code": "123456"}):
            with self.subTest(body=body):
                status, raw = request("POST", "/api/ai", json.dumps(body).encode(), headers)
                self.assertEqual((status, json.loads(raw)), (400, {"error": REFUSAL}))
        self.assertEqual(self.link.snapshot()["pc"]["id"], ident)

    def pair_from_another_app(self, api):
        other = FakePC(self.link, key=b"A" * 32, label="Other Mac")
        self.assertEqual(other.enrol().status, 202)
        code = api.snapshot()["gpu"]["link"]["pending"]["code"]
        status, data = api.post({"action": "allow", "code": code})
        self.assertEqual((status, data["gpu"]["link"]["pc"]["label"]), (200, other.label))
        return data["gpu"]["link"]["pc"]["id"], other

    def delete_state_files(self):
        self.link.close()
        (self.root / "state" / "gpu-link-pc.json").unlink()
        self.file.unlink()

    def test_first_pairing_by_another_app_locks_the_owner_out(self):
        api = self.api()
        ident, other = self.pair_from_another_app(api)
        self.assertEqual(self.pc.enrol().status, 409)
        for body in ({"action": "forget", "expect": ident}, {"action": "reopen"}):
            with self.subTest(body=body):
                self.assertEqual(api.post(body), (400, {"error": REFUSAL}))
        self.assertEqual(api.snapshot()["gpu"]["link"]["pc"]["id"], ident)
        self.assertEqual(other.hello().status, 200)
        self.assertEqual(other.status("ready").status, 200)
        model = {"id": "other-model", "label": "Other model", "maker": "Other", "gpu": None}
        self.assertEqual(other.advertise([model]).status, 200)
        self.assertEqual(other.lane_status("g1", "ready").status, 200)
        self.assertEqual(api.post({"action": "ask", "question": "Why?", "panes": ["g1"]})[0], 200)
        work = other.data(other.lane_work("g1"))
        self.assertEqual(work["question"], "Why?")
        self.assertEqual(other.text(work["lease"], 0, "Because.", done=True, finish="stop").status, 200)
        self.assertEqual(api.snapshot()["models"][0]["answer"]["text"], "Because.")

    def test_owner_recovers_from_another_apps_pairing_by_deleting_the_state_files(self):
        api = self.api()
        self.pair_from_another_app(api)
        self.delete_state_files()
        self.link = self.service()
        self.pc.link = self.link
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(self.pc.enrol().status, 202)
        status, data = api.post({"action": "allow", "code": self.pc.code})
        self.assertEqual((status, data["gpu"]["link"]["pc"]["label"]), (200, self.pc.label))

    def test_another_app_can_pair_again_after_state_file_recovery(self):
        api = self.api()
        _, other = self.pair_from_another_app(api)
        self.delete_state_files()
        self.link = self.service()
        other.link = self.link
        self.pc.link = self.link
        self.assertEqual(other.hello().status, 200)
        self.assertEqual(other.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": other.code})[0], 200)
        self.assertEqual(self.pc.enrol().status, 409)

    def test_strict_state_file_recovery_needs_a_temporary_override(self):
        api = self.api()
        self.pair_from_another_app(api)
        self.delete_state_files()
        self.link = self.service(strict_first_pair=True)
        self.pc.link = self.link
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code}), (400, {"error": REFUSAL}))
        self.link.close()
        self.link = self.service(strict_first_pair=True, app_control_required=False)
        self.pc.link = self.link
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code})[0], 200)
        self.link.close()
        self.link = self.service(strict_first_pair=True)
        self.pc.link = self.link
        ident = self.link.snapshot()["pc"]["id"]
        self.assertEqual(api.post({"action": "forget", "expect": ident}), (400, {"error": REFUSAL}))
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(json.loads(self.pc.request("GET", "/v1/app-control").body), {"key": self.saved()["key"]})
        self.assertEqual(api.post({"action": "forget", "expect": ident,
                                   "proof": self.proof("forget", ident)})[0], 200)

    def test_owner_recovers_from_another_apps_pairing_with_the_kill_switch(self):
        api = self.api()
        ident, _ = self.pair_from_another_app(api)
        self.link.close()
        self.link = self.service(app_control_required=False)
        self.assertEqual(api.post({"action": "forget", "expect": ident})[0], 200)
        self.pc.link = self.link
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(self.pc.enrol().status, 202)
        status, data = api.post({"action": "allow", "code": self.pc.code})
        self.assertEqual((status, data["gpu"]["link"]["pc"]["label"]), (200, self.pc.label))
        self.link.close()
        self.link = self.service()
        self.pc.link = self.link
        self.assertEqual(self.link.snapshot()["pc"]["label"], self.pc.label)
        owner = data["gpu"]["link"]["pc"]["id"]
        self.assertEqual(api.post({"action": "forget", "expect": owner}), (400, {"error": REFUSAL}))

    def test_valid_proofs_pair_deny_reopen_and_forget(self):
        api = self.api()
        ident = self.pair(api)
        self.assertEqual(self.link.snapshot()["pc"]["id"], ident)
        status, data = api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})
        self.assertEqual((status, data["gpu"]["link"]["pc"]), (200, None))
        self.assertIs(self.saved()["issued"], False)  # Forget made a new C for the next computer
        for _ in range(3):
            self.clock.advance(120)
            self.assertEqual(self.pc.enrol().status, 202)
            self.assertEqual(api.post({"action": "deny", "code": self.pc.code,
                                       "proof": self.proof("deny", self.pc.code)})[0], 200)
        self.assertEqual(self.link.snapshot()["enrol"], "closed")
        status, data = api.post({"action": "reopen", "proof": self.proof("reopen")})
        self.assertEqual((status, data["gpu"]["link"]["enrol"]), (200, "open"))

    def test_forget_proof_is_bound_to_expect(self):
        api = self.api()
        ident = self.pair(api)
        other = "0" * 16
        before = self.state()
        self.assertEqual(api.post({"action": "forget", "expect": other, "proof": self.proof("forget", ident)}),
                         (400, {"error": REFUSAL}))
        self.assertEqual(self.state(), before)
        self.assertEqual(api.post({"action": "forget", "expect": other, "proof": self.proof("forget", other)}),
                         (400, {"error": "That is a different computer now."}))
        self.assertEqual(self.state(), before)

    def test_replayed_proof_is_refused(self):
        api = self.api()
        ident = self.pair(api)
        self.assertEqual(self.pc.enrol().status, 409)
        proof = self.proof("forget", ident)
        challenge = self.link.snapshot()["control"]["challenge"]
        api.post({"action": "control_check", "proof": self.proof("control_check")})
        self.assertNotEqual(self.link.snapshot()["control"]["challenge"], challenge)
        # The proof was made for the challenge just replaced: "Try again." and nothing changes.
        before = self.state()
        self.assertEqual(api.post({"action": "forget", "expect": ident, "proof": proof}), (400, {"error": STALE}))
        self.assertEqual(self.state(), before)
        # A proof that was used once is refused the second time.
        used = self.proof("control_check")
        self.assertEqual(api.post({"action": "control_check", "proof": used})[0], 200)
        self.assertEqual(api.post({"action": "control_check", "proof": used}), (400, {"error": STALE}))

    def test_stale_challenge_says_try_again_then_refuses(self):
        api = self.api()
        self.pair(api)
        old = self.proof("reopen")
        self.assertEqual(api.post({"action": "control_check", "proof": self.proof("control_check")})[0], 200)
        self.assertEqual(api.post({"action": "reopen", "proof": old}), (400, {"error": STALE}))
        self.assertEqual(api.post({"action": "reopen", "proof": self.proof("reopen")}),
                         (400, {"error": NO_REFUSALS}))
        self.assertEqual(api.post({"action": "control_check", "proof": self.proof("control_check")})[0], 200)
        self.assertEqual(api.post({"action": "reopen", "proof": old}), (400, {"error": REFUSAL}))

    def test_control_check_changes_only_the_challenge(self):
        api = self.api()
        self.pair(api)
        before, challenge = self.state(), self.link.snapshot()["control"]["challenge"]
        status, data = api.post({"action": "control_check", "proof": self.proof("control_check")})
        self.assertEqual(status, 200)
        self.assertEqual(self.state(), before)
        self.assertNotEqual(data["gpu"]["link"]["control"]["challenge"], challenge)

    def test_ask_cancel_and_retry_need_no_proof(self):
        api = self.api()
        self.pair(api)
        self.assertEqual(self.pc.status("ready").status, 200)
        status, data = api.post({"action": "ask", "question": "Why?", "panes": ["gpu"]})
        self.assertEqual(status, 200, data)
        ident = data["gpu"]["answer"]["id"]
        status, data = api.post({"action": "cancel", "id": ident})
        self.assertEqual((status, data["gpu"]["answer"]["state"]), (200, "cancelled"))
        status, data = api.post({"action": "retry", "pane": "gpu", "id": ident})
        self.assertEqual(status, 200, data)
        self.assertEqual(data["gpu"]["answer"]["question"], "Why?")

    def test_corrupt_key_file_refuses_pairing_actions_only(self):
        api = self.api()
        ident = self.pair(api)
        key = self.key()
        self.file.write_text("{}")
        with contextlib.redirect_stderr(io.StringIO()):
            self.link = self.service()
        self.pc.link = self.link
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(self.pc.status("ready").status, 200)
        challenge = self.link.snapshot()["control"]["challenge"]
        for action, arg, body in (("forget", ident, {"expect": ident}), ("reopen", "", {}),
                                  ("control_check", "", {})):
            with self.subTest(action=action):
                proof = app_control.proof(key, action, arg, challenge)
                self.assertEqual(api.post({"action": action, **body, "proof": proof}), (400, {"error": REFUSAL}))
        self.assertEqual(api.post({"action": "ask", "question": "Still?", "panes": ["gpu"]})[0], 200)
        self.assertIsNotNone(self.link.snapshot()["pc"])


class SwitchTests(Base):
    def test_kill_switch_restores_proofless_actions(self):
        self.link = self.service(app_control_required=False)
        self.pc.link = self.link
        api = self.api()
        self.assertIs(self.link.snapshot()["control"]["required"], False)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code})[0], 200)
        self.assertEqual(api.post({"action": "forget"})[0], 200)
        self.assertIsNone(self.link.snapshot()["pc"])

    def test_start_reads_the_switches_and_warns_once_when_off(self):
        self.addCleanup(gpu_link_server.stop)
        base = {"OPOS_GPU_LINK": "1", "OPOS_GPU_LINK_PORT": "0", "XDG_STATE_HOME": str(self.root / "env")}
        err = io.StringIO()
        with contextlib.redirect_stderr(err):
            link = gpu_link_server.start(self.answers, {**base, "OPOS_GPU_LINK_APP_CONTROL": "off"})
        self.assertIs(link.snapshot()["control"]["required"], False)
        self.assertEqual(len(err.getvalue().splitlines()), 1)
        self.assertIn("OPOS_GPU_LINK_APP_CONTROL=off", err.getvalue())
        gpu_link_server.stop()
        for value, strict in ((None, False), ("1", False), ("0", True), (" 0\n", True)):
            env = dict(base) if value is None else {**base, "OPOS_GPU_LINK_FIRST_PAIR": value}
            err = io.StringIO()
            with self.subTest(first_pair=value), contextlib.redirect_stderr(err):
                link = gpu_link_server.start(self.answers, env)
                self.assertEqual(err.getvalue(), "")
                self.assertIs(link.snapshot()["control"]["required"], True)
                self.assertIs(link._control.first_pair_open("allow", False), not strict)
                self.assertFalse(link._control.first_pair_open("allow", True))
            gpu_link_server.stop()
        with contextlib.redirect_stderr(io.StringIO()):
            link = gpu_link_server.start(self.answers, {**base, "OPOS_GPU_LINK_APP_CONTROL": " OFF\n"})
        self.assertIs(link.snapshot()["control"]["required"], False)  # same parse as the phone host

    def test_runner_passes_the_switches_through(self):
        args = run_link.arguments([])
        with mock.patch.dict(os.environ, {"OPOS_GPU_LINK_APP_CONTROL": "off", "OPOS_GPU_LINK_FIRST_PAIR": "0"}):
            env = run_link.environment(args)
        self.assertEqual((env["OPOS_GPU_LINK_APP_CONTROL"], env["OPOS_GPU_LINK_FIRST_PAIR"]), ("off", "0"))
        with mock.patch.dict(os.environ, {}, clear=True):
            self.assertNotIn("OPOS_GPU_LINK_APP_CONTROL", run_link.environment(args))

    def test_strict_first_pair_refuses_a_proofless_first_allow(self):
        self.link = self.service(strict_first_pair=True)
        self.pc.link = self.link
        api = self.api()
        self.assertEqual(self.pc.enrol().status, 202)
        for body in ({"action": "allow", "code": self.pc.code}, {"action": "deny", "code": self.pc.code},
                     {"action": "allow", "code": self.pc.code, "proof": "0" * 64}):
            with self.subTest(body=body):
                self.assertEqual(api.post(body), (400, {"error": REFUSAL}))
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code,
                                   "proof": self.proof("allow", self.pc.code)})[0], 200)
        self.assertIsNotNone(self.link.snapshot()["pc"])

class WriteFailureTests(Base):
    """SEC-01: a failed write never leaves a computer paired under a key it was not given."""

    def failing_write(self, name, payload=None):
        """Make the next write_json of name (optionally only with this payload) raise OSError."""
        real = self.store.write_json
        state = {"done": False}

        def write_json(target, data, *args, **kwargs):
            if not state["done"] and target == name and (payload is None or data == payload):
                state["done"] = True
                raise OSError("injected")
            return real(target, data, *args, **kwargs)

        return mock.patch.object(self.store, "write_json", side_effect=write_json)

    def paired_with_key(self):
        api = self.api()
        ident = self.pair(api)
        key = json.loads(self.pc.request("GET", "/v1/app-control").body)["key"]
        return api, ident, key

    def test_forget_pairing_write_failure_keeps_the_computer_and_its_key(self):
        api, ident, key = self.paired_with_key()
        with self.failing_write("gpu-link-pc.json", {}):
            self.assertEqual(api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})[0],
                             500)
        self.assertEqual(self.link.snapshot()["pc"]["id"], ident)
        self.assertEqual(self.saved()["key"], key)
        # The app's key still works, so Forget can be tried again.
        self.assertEqual(api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})[0], 200)
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertNotEqual(self.saved()["key"], key)

    def test_forget_key_write_failure_leaves_the_phone_unpaired_and_logs_once(self):
        api, ident, key = self.paired_with_key()
        err = io.StringIO()
        with self.failing_write(app_control.FILE), contextlib.redirect_stderr(err):
            status, data = api.post({"action": "forget", "expect": ident, "proof": self.proof("forget", ident)})
        self.assertEqual(status, 200, data)
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertNotIn("key", self.store.read_json("gpu-link-pc.json", {})[0])  # cleared
        self.assertEqual(len(err.getvalue().splitlines()), 1)
        self.assertIn(app_control.FILE, err.getvalue())
        self.assertNotIn(key, err.getvalue())
        self.assertEqual(self.saved()["key"], key)  # the old key is kept on disk and in memory
        # Unpaired, so the first-pairing rules apply, and the next Allow makes the new key.
        self.clock.advance(120)
        self.pc = FakePC(self.link, key=b"N" * 32, label="New Mac")
        self.assertEqual(self.pc.hello().status, 200)
        self.assertEqual(self.pc.enrol().status, 202)
        self.assertEqual(api.post({"action": "allow", "code": self.pc.code})[0], 200)
        self.assertNotEqual(self.saved()["key"], key)
        self.assertIs(self.saved()["issued"], False)

    def replacing(self):
        """A pending request from a different computer while one is paired (LinkService level)."""
        old_key = self.link._control.key_for_pc()
        self.assertEqual(self.pc.enrol().status, 202)
        with self.link._lock:
            self.link._pc = ("Old PC", b"O" * 32)
        self.store.write_json("gpu-link-pc.json", {"label": "Old PC", "key": (b"O" * 32).hex()}, durable=True)
        return old_key

    def test_allow_replacing_clear_failure_keeps_the_old_computer_and_key(self):
        old_key = self.replacing()
        with self.failing_write("gpu-link-pc.json", {}), self.assertRaises(OSError):
            self.link.allow(self.pc.code)
        self.assertEqual(self.link.snapshot()["pc"]["label"], "Old PC")
        self.assertEqual(self.store.read_json("gpu-link-pc.json", {})[0]["label"], "Old PC")
        self.assertEqual(self.saved()["key"], old_key)

    def test_allow_replacing_key_failure_leaves_the_phone_unpaired_with_the_old_key(self):
        old_key = self.replacing()
        with self.failing_write(app_control.FILE), self.assertRaises(OSError):
            self.link.allow(self.pc.code)
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertNotIn("key", self.store.read_json("gpu-link-pc.json", {})[0])  # cleared
        self.assertEqual(self.saved()["key"], old_key)
        # First-pairing rules: the retry needs no proof and makes the new key.
        status, data = self.api().post({"action": "allow", "code": self.pc.code})
        self.assertEqual(status, 200, data)
        self.assertEqual(self.link.snapshot()["pc"]["label"], self.pc.label)
        self.assertNotEqual(self.saved()["key"], old_key)

    def test_allow_replacing_pairing_failure_leaves_the_phone_unpaired_with_a_new_key(self):
        old_key = self.replacing()
        new = {"label": self.pc.label, "key": self.pc.key.hex()}
        with self.failing_write("gpu-link-pc.json", new), self.assertRaises(OSError):
            self.link.allow(self.pc.code)
        self.assertIsNone(self.link.snapshot()["pc"])
        self.assertNotIn("key", self.store.read_json("gpu-link-pc.json", {})[0])  # cleared
        self.assertNotEqual(self.saved()["key"], old_key)
        self.assertIs(self.saved()["issued"], False)


if __name__ == "__main__":
    unittest.main()
