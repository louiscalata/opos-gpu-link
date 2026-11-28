# SPDX-License-Identifier: Apache-2.0
"""SEC-01 end to end: phone service, companion client and an Android-formula proof.

The real GPU Link listener and app API run on loopback. The companion's own ``PC`` client
proves the saved pairing and fetches the control key over ``GET /v1/app-control`` (again after
every pairing change, since the host then makes a new key); its own
``AdbBridge.push_app_control`` hands the key to a stand-in ``adb`` that writes the launcher's
``files/opos-control.key``. The proof is then made the way ``AppControl.java`` makes it, from
that file, and posted to ``/api/ai`` like the launcher does. No real adb, no real phone.
"""

from __future__ import annotations

import contextlib
import hashlib
import hmac
import http.client
import importlib
import io
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "phone-service" / "src"))
sys.path.insert(1, str(ROOT / "companion"))

from opos import gpu_link_server, link_api  # noqa: E402
from opos.ai_answers import AnswerStore  # noqa: E402
from opos.app_control import REFUSAL, STALE  # noqa: E402
from opos.store import Store  # noqa: E402

# The companion modules load after the phone-service ``opos`` package: gpu_link_worker puts
# companion/src first on sys.path, and its gpu_link_proto is byte-identical (checked below).
gpu_link_worker = importlib.import_module("gpu_link_worker")
opos_gpu_link = importlib.import_module("opos_gpu_link")

SERIAL = "E2E0001"
PC_LABEL = "Test PC"
SHARED_VECTORS = (
    ("allow", "123456", "00112233445566778899aabbccddeeff",
     "81a9adb2434d8003ec2c0bb01b11e9c6cd0877e780b74a602368fda96677c3c8"),
    ("forget", "3bdde51499026e60", "ffeeddccbbaa99887766554433221100",
     "802c6324baeb5af849a83e6f12a8b3c8083369850acb7f2f6109e25ba7e03cb5"),
    ("control_check", "", "0123456789abcdef0123456789abcdef",
     "d047994232b8c87c2a211476cd40f7316988b11c145263d811f4f33a21b08e70"),
)


def android_read_key(files: Path) -> bytes | None:
    """AppControl.readKey/parseKey: 64 lowercase hex plus one optional newline, else not set up."""
    try:
        raw = (files / "opos-control.key").read_bytes()
    except FileNotFoundError:
        return None
    if len(raw) >= 66:
        return None
    text = raw.decode("ascii")
    text = text[:-1] if text.endswith("\n") else text
    return bytes.fromhex(text) if re.fullmatch(r"[0-9a-f]{64}", text) else None


def android_proof(key: bytes, action: str, arg: str, challenge: str) -> str:
    """AppControl.proof: DOMAIN + "\\n" + action + "\\n" + arg + "\\n" + challenge, UTF-8, HmacSHA256."""
    message = "opos-app-control-v1" + "\n" + action + "\n" + arg + "\n" + challenge
    return hmac.new(key, message.encode("utf-8"), hashlib.sha256).digest().hex()


class FakeAdb:
    """Stands in for adb: ``nc`` reaches the real listener, ``run-as`` writes the launcher file."""

    def __init__(self, port: int, files: Path) -> None:
        self.port, self.files, self.argv = port, files, []

    def __call__(self, argv, input=None, **_):
        self.argv.append(list(argv))
        args = argv[1:]
        if args[:4] == ["-s", SERIAL, "shell", "-T"] and args[4:5] == ["nc"]:
            with socket.create_connection(("127.0.0.1", self.port), timeout=5) as sock:
                sock.sendall(input)
                sock.shutdown(socket.SHUT_WR)
                out = b""
                while chunk := sock.recv(65536):
                    out += chunk
            return subprocess.CompletedProcess(argv, 0, out, b"")
        if args == ["-s", SERIAL, "shell", "-T", "run-as", "os.opos.launcher", "sh", "-c",
                    opos_gpu_link.APP_CONTROL_SCRIPT]:
            # umask 077 && mkdir -p files && cat > files/opos-control.tmp && mv -f ... opos-control.key
            self.files.mkdir(mode=0o700, exist_ok=True)
            tmp = self.files / "opos-control.tmp"
            tmp.write_bytes(input)
            os.chmod(tmp, 0o600)
            os.replace(tmp, self.files / "opos-control.key")
            return subprocess.CompletedProcess(argv, 0, b"", b"")
        return subprocess.CompletedProcess(argv, 1, b"", b"")


class Sec01EndToEnd(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(dir=Path(__file__).parent)
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.files = self.root / "launcher-files"
        state = self.root / "state"
        # A pairing saved before SEC-01: no app-control.json yet, and no re-pairing.
        self.pc_key = os.urandom(32)
        store = Store(state / "opos")
        store.write_json("gpu-link-pc.json", {"label": PC_LABEL, "key": self.pc_key.hex()}, durable=True)
        self.answers = AnswerStore(store)
        self.addCleanup(gpu_link_server.stop)
        with contextlib.redirect_stderr(io.StringIO()):
            gpu_link_server.start(self.answers, {"OPOS_GPU_LINK": "1", "OPOS_GPU_LINK_PORT": "0",
                                                 "XDG_STATE_HOME": str(state)})
        self.link_port = gpu_link_server.listening_port()
        self.api = link_api.LinkApi(None, answers=lambda: self.answers, link=gpu_link_server.service)
        self.addCleanup(self.api.close)
        self.app = link_api.AppServer(self.api, port=0)
        self.app.start()
        self.addCleanup(self.app.stop)
        self.adb = FakeAdb(self.link_port, self.files)
        self.bridge = opos_gpu_link.AdbBridge("adb", SERIAL, runner=self.adb)
        self.token = None

    # The launcher's view of the app API.
    def http(self, method, path, body=None):
        headers = {}
        if self.token is not None:
            headers["X-OPOS-Token"] = self.token
        if body is not None:
            headers.update({"Content-Type": "application/json", "Origin": f"http://127.0.0.1:{self.app.port}"})
        connection = http.client.HTTPConnection("127.0.0.1", self.app.port, timeout=5)
        try:
            connection.request(method, path, None if body is None else json.dumps(body).encode(), headers)
            response = connection.getresponse()
            return response.status, response.read()
        finally:
            connection.close()

    def snapshot(self):
        if self.token is None:
            _, page = self.http("GET", "/ai")
            self.token = page.decode().split('name="opos-token" content="', 1)[1].split('"', 1)[0]
        status, raw = self.http("GET", "/api/ai")
        self.assertEqual(status, 200)
        return json.loads(raw)

    def post(self, body):
        status, raw = self.http("POST", "/api/ai", body)
        return status, json.loads(raw)

    def signed(self, action, arg, **fields):
        key = android_read_key(self.files)
        self.assertIsNotNone(key)
        challenge = self.snapshot()["gpu"]["link"]["control"]["challenge"]
        proof = android_proof(key, action, arg, challenge)
        return {"action": action, **fields, "proof": proof}

    def state(self):
        link = self.snapshot()["gpu"]["link"]
        return link["pc"], link["pending"], link["enrol"]

    def test_android_formula_matches_the_shared_vectors(self):
        self.assertEqual(
            (ROOT / "companion" / "src" / "opos" / "gpu_link_proto.py").read_bytes(),
            (ROOT / "phone-service" / "src" / "opos" / "gpu_link_proto.py").read_bytes(),
        )
        for action, arg, challenge, expected in SHARED_VECTORS:
            with self.subTest(action=action):
                self.assertEqual(android_proof(bytes(range(32)), action, arg, challenge), expected)

    def test_key_over_the_link_then_launcher_proofs_are_accepted_and_old_ones_refused(self):
        control = self.snapshot()["gpu"]["link"]["control"]
        self.assertIs(control["required"], True)
        self.assertRegex(control["challenge"], r"\A[0-9a-f]{32}\Z")
        self.assertIsNone(android_read_key(self.files))  # launcher: "Not set up"
        status, data = self.post({"action": "control_check"})
        self.assertEqual((status, data), (400, {"error": REFUSAL}))

        # Companion, saved-key branch: prove the link, then fetch and push the key.
        pc = gpu_link_worker.PC(f"127.0.0.1:{self.link_port}", self.pc_key, PC_LABEL)
        self.assertTrue(opos_gpu_link.authenticated_idle(pc))
        key_hex = pc.app_control()
        self.bridge.push_app_control(key_hex)
        self.assertEqual((self.files / "opos-control.key").read_bytes(), (key_hex + "\n").encode())
        self.assertFalse(any(key_hex in arg for argv in self.adb.argv for arg in argv), "key not in argv")
        saved = json.loads((self.root / "state" / "opos" / "app-control.json").read_text())
        self.assertEqual((saved["key"], saved["issued"]), (key_hex, True))
        self.assertNotIn(key_hex, json.dumps(self.snapshot()))

        # control_check with the launcher's proof: accepted, nothing else changes.
        before = self.state()
        check = self.signed("control_check", "")
        status, data = self.post(check)
        self.assertEqual(status, 200, data)
        self.assertEqual(self.state(), before)
        # The same proof again is for the previous challenge: "Try again.", state unchanged.
        self.assertEqual(self.post(check), (400, {"error": STALE}))

        # Forget (bound to expect). C is bound to the pairing: the host makes a new, unissued C.
        ident = before[0]["id"]
        status, data = self.post(self.signed("forget", ident, expect=ident))
        self.assertEqual((status, data["gpu"]["link"]["pc"]), (200, None))
        saved = json.loads((self.root / "state" / "opos" / "app-control.json").read_text())
        self.assertNotEqual(saved["key"], key_hex)
        self.assertIs(saved["issued"], False)
        # The forgotten computer can no longer fetch any key.
        with self.assertRaises(gpu_link_worker.RejectedError):
            pc.app_control()
        # The launcher still holds the old C: two challenges old and the wrong key, so refused.
        self.assertEqual(self.post(check), (400, {"error": REFUSAL}))
        self.assertEqual(self.post(self.signed("control_check", "")), (400, {"error": REFUSAL}))

        # First pairing of a new Mac over the companion's nc path: no computer is paired, so Allow
        # needs no proof, and the launcher's stale proof is ignored rather than refused.
        new_key = os.urandom(32)
        new_pc = gpu_link_worker.PC(f"127.0.0.1:{self.link_port}", new_key, "New Mac")
        status, _ = self.bridge.enrol(new_pc)
        self.assertEqual(status, 202)
        code = self.snapshot()["gpu"]["link"]["pending"]["code"]
        status, data = self.post(self.signed("allow", code, code=code))
        self.assertEqual(status, 200, data)
        self.assertEqual(data["gpu"]["link"]["pc"]["label"], "New Mac")
        self.assertIsNone(data["gpu"]["link"]["pending"])
        new_ident = data["gpu"]["link"]["pc"]["id"]

        # Paired again: the launcher's old key no longer works for anything.
        before = self.state()
        for body in ({"action": "forget", "expect": new_ident},
                     self.signed("forget", new_ident, expect=new_ident),
                     self.signed("reopen", "")):
            with self.subTest(body=sorted(body)):
                self.assertEqual(self.post(body), (400, {"error": REFUSAL}))
                self.assertEqual(self.state(), before)

        # The companion's next proven connect fetches the new C and pushes it to the launcher.
        self.assertTrue(opos_gpu_link.authenticated_idle(new_pc))
        rotated = new_pc.app_control()
        self.assertNotIn(rotated, (key_hex, saved["key"]))
        self.bridge.push_app_control(rotated)
        self.assertEqual((self.files / "opos-control.key").read_bytes(), (rotated + "\n").encode())
        status, data = self.post(self.signed("control_check", ""))
        self.assertEqual(status, 200, data)
        status, data = self.post(self.signed("forget", new_ident, expect=new_ident))
        self.assertEqual((status, data["gpu"]["link"]["pc"]), (200, None))

    def test_strict_first_pair_needs_the_key_even_for_the_first_computer(self):
        gpu_link_server.stop()
        state = self.root / "strict"
        with contextlib.redirect_stderr(io.StringIO()):
            gpu_link_server.start(self.answers, {"OPOS_GPU_LINK": "1", "OPOS_GPU_LINK_PORT": "0",
                                                 "XDG_STATE_HOME": str(state), "OPOS_GPU_LINK_FIRST_PAIR": "0"})
        self.adb.port = gpu_link_server.listening_port()
        new_pc = gpu_link_worker.PC(f"127.0.0.1:{self.adb.port}", os.urandom(32), "New Mac")
        status, _ = self.bridge.enrol(new_pc)
        self.assertEqual(status, 202)
        code = self.snapshot()["gpu"]["link"]["pending"]["code"]
        self.assertEqual(self.post({"action": "allow", "code": code}), (400, {"error": REFUSAL}))
        self.assertIsNone(self.snapshot()["gpu"]["link"]["pc"])

if __name__ == "__main__":
    unittest.main()
