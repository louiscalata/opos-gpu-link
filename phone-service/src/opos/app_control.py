# SPDX-License-Identifier: Apache-2.0
"""Launcher control key C: proof that a pairing action came from the OPOS app after a tap.

The host keeps one 32-byte key in ``app-control.json`` = ``{"key": hex, "issued": bool}``,
mode 0600 and written durably. It is independent of the PC key, so it survives Forget and
re-pairing. The paired computer fetches it over the signed ``GET /v1/app-control`` route and
installs it in the launcher's private files. The launcher then sends

    proof = hex(HMAC-SHA256(C, "opos-app-control-v1\\n" + action + "\\n" + arg + "\\n" + challenge))

where arg is the six-digit code for allow and deny, the 16-hex pc id for forget and "" for
reopen and control_check. The challenge is 16 random bytes, rotated at start and after every
accepted proof, so a captured proof works once.

A corrupt file is left in place and the pairing actions fail closed. The key never appears in a
snapshot, page, log or error. Callers hold the link lock.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import re
import sys
from collections.abc import Callable
from pathlib import Path

from opos.store import SCHEMA, Store

FILE = "app-control.json"
DOMAIN = "opos-app-control-v1"
ACTIONS = ("allow", "deny", "reopen", "forget", "control_check")
REFUSAL = "Allow or forget a computer in the OPOS app."
STALE = "Try again."
_KEY = re.compile(r"[0-9a-f]{64}")
_CODE = re.compile(r"[0-9]{6}")
_PC_ID = re.compile(r"[0-9a-f]{16}")


class ControlError(Exception):
    """The control key is unavailable; no message carries the key."""


def proof(key: bytes, action: str, arg: str, challenge: str) -> str:
    """Return the lowercase hex proof the launcher computes for one action."""
    message = f"{DOMAIN}\n{action}\n{arg}\n{challenge}".encode("ascii")
    return hmac.new(key, message, hashlib.sha256).hexdigest()


def valid_arg(action: object, arg: object) -> bool:
    """The argument grammar each action's proof is bound to."""
    if not isinstance(arg, str) or not arg.isascii():
        return False
    if action in ("allow", "deny"):
        return _CODE.fullmatch(arg) is not None
    if action == "forget":
        return _PC_ID.fullmatch(arg) is not None
    return action in ("reopen", "control_check") and arg == ""


class AppControl:
    """Owns C, the current and previous challenge, and the two operator switches."""

    def __init__(self, store: Store, rand: Callable[[int], bytes] = os.urandom, *,
                 required: bool = True, first_pair: bool = False) -> None:
        self._store, self._rand = store, rand
        self.required = required
        self._first_pair = first_pair
        self._key: bytes | None = None
        self._issued = False
        self._previous: str | None = None
        self._challenge = rand(16).hex()
        self._load_or_create()

    def _load_or_create(self) -> None:
        path = Path(self._store.root) / FILE
        try:
            raw = path.read_bytes()
        except FileNotFoundError:
            raw = None
        except OSError:
            self._broken("could not be read")
            return
        if raw is None:
            key = self._rand(32)
            try:
                self._store.write_json(FILE, {"key": key.hex(), "issued": False}, durable=True)
            except (OSError, ValueError):
                self._broken("could not be created")
                return
            self._key, self._issued = key, False
            return
        try:
            data = json.loads(raw.decode("utf-8"))
        except (UnicodeError, ValueError, RecursionError):
            data = None
        if (
            not isinstance(data, dict)
            or data.get("schema") != SCHEMA
            or not isinstance(data.get("key"), str)
            or _KEY.fullmatch(data["key"]) is None
            or type(data.get("issued")) is not bool
        ):
            self._broken("is not valid")
            return
        self._key, self._issued = bytes.fromhex(data["key"]), data["issued"]

    @staticmethod
    def _broken(reason: str) -> None:
        # One line, never the key or the file contents.
        print(f"GPU Link: {FILE} {reason}; Allow, Not now, Reopen and Forget are refused.", file=sys.stderr)

    @property
    def ready(self) -> bool:
        return self._key is not None

    def snapshot(self) -> dict:
        """The non-secret part the launcher needs: the challenge and whether proofs are required."""
        return {"challenge": self._challenge, "required": self.required}

    def rotate(self) -> None:
        self._previous, self._challenge = self._challenge, self._rand(16).hex()

    def check(self, action: object, arg: object, given: object, *, paired: bool) -> str:
        """Return "ok", "stale" (valid for the previous challenge) or "refused". Rotates on "ok"."""
        if action not in ACTIONS:
            return "refused"
        if not self.required:
            return "ok"
        if action == "allow" and given is None and self.first_pair_open(paired):
            return "ok"
        if (
            self._key is None
            or not valid_arg(action, arg)
            or not isinstance(given, str)
            or _KEY.fullmatch(given) is None
        ):
            return "refused"
        if hmac.compare_digest(given, proof(self._key, action, arg, self._challenge)):
            self.rotate()
            return "ok"
        if self._previous is not None and hmac.compare_digest(given, proof(self._key, action, arg, self._previous)):
            return "stale"
        return "refused"

    def first_pair_open(self, paired: bool) -> bool:
        """OPOS_GPU_LINK_FIRST_PAIR=1 allows one proofless allow while no PC is paired and C is unissued."""
        return self._first_pair and not self._issued and not paired

    def first_pair_done(self) -> None:
        """A PC was saved: the one-shot first-pair switch turns itself off."""
        self._first_pair = False

    def key_for_pc(self) -> str:
        """Return C as hex for the signed route, recording that it was issued."""
        if self._key is None:
            raise ControlError("unavailable")
        if not self._issued:
            self._store.write_json(FILE, {"key": self._key.hex(), "issued": True}, durable=True)
            self._issued = True
        return self._key.hex()
