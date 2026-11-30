# SPDX-License-Identifier: Apache-2.0
"""Control key C for proofs on OPOS app pairing actions.

The host keeps one 32-byte key in ``app-control.json`` = ``{"key": hex, "issued": bool}``,
mode 0600 and written durably. C is bound to the current pairing: whenever the paired computer
changes or is cleared (Forget, or Allow saving a different computer) the host makes a new C with
issued=false, so a former computer's copy is useless. The paired computer fetches C over the
signed ``GET /v1/app-control`` route and installs it in the launcher's private files. The
launcher then sends

    proof = hex(HMAC-SHA256(C, "opos-app-control-v1\\n" + action + "\\n" + arg + "\\n" + challenge))

where arg is the six-digit code for allow and deny, the 16-hex pc id for forget and "" for
reopen and control_check. The challenge is 16 random bytes, rotated at start and after every
accepted proof, so a captured proof works once.

First pairing: while no computer is paired (read from the saved pairing file, so it survives
restarts), Allow, Not now and Reopen need no proof; a valid one is accepted and an invalid one
ignored. Reopen is included so three refusals cannot close pairing until a restart: the app has no
key to sign with until a computer is paired.
Strict mode (OPOS_GPU_LINK_FIRST_PAIR=0) requires a proof for those too. Once a computer is
paired every pairing action needs a valid proof.

A corrupt file is left in place and the pairing actions fail closed, first pairing included.
The key never appears in a snapshot, page, log or error. Callers hold the link lock.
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
                 required: bool = True, strict_first_pair: bool = False) -> None:
        self._store, self._rand = store, rand
        self.required = required
        self._strict_first_pair = strict_first_pair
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
        """Return "ok", "stale" (valid for the previous challenge) or "refused". Rotates on a valid proof."""
        if action not in ACTIONS:
            return "refused"
        if not self.required:
            return "ok"
        if self._key is None:
            return "refused"  # A corrupt or unwritable key file fails closed, first pairing included.
        well_formed = valid_arg(action, arg) and isinstance(given, str) and _KEY.fullmatch(given) is not None
        if well_formed and hmac.compare_digest(given, proof(self._key, action, arg, self._challenge)):
            self.rotate()
            return "ok"
        if self.first_pair_open(action, paired):
            return "ok"  # No computer to protect yet: a missing or wrong proof is ignored.
        if (
            well_formed
            and self._previous is not None
            and hmac.compare_digest(given, proof(self._key, action, arg, self._previous))
        ):
            return "stale"
        return "refused"

    def first_pair_open(self, action: object, paired: bool) -> bool:
        """Allow, Not now and Reopen need no proof while no computer is paired, unless strict mode is on."""
        return action in ("allow", "deny", "reopen") and not paired and not self._strict_first_pair

    def new_key(self) -> None:
        """The paired computer changed or was cleared: replace C (0600, durable) with issued=false.

        The file is written before memory changes; a failed write raises and keeps the old key.
        """
        key = self._rand(32)
        self._store.write_json(FILE, {"key": key.hex(), "issued": False}, durable=True)
        self._key, self._issued = key, False
        self._previous = None
        self._challenge = self._rand(16).hex()

    def new_key_after_unpair(self) -> bool:
        """new_key() once the pairing file is already cleared; a failure is logged, not raised.

        The phone is unpaired by then, so the first-pairing rules apply and the next Allow tries
        again. The one log line never carries the key.
        """
        try:
            self.new_key()
        except (OSError, ValueError):
            print(f"GPU Link: {FILE} could not be replaced after the computer was forgotten; "
                  "the next pairing makes a new key.", file=sys.stderr)
            return False
        return True

    def key_for_pc(self) -> str:
        """Return C as hex for the signed route, recording that it was issued."""
        if self._key is None:
            raise ControlError("unavailable")
        if not self._issued:
            self._store.write_json(FILE, {"key": self._key.hex(), "issued": True}, durable=True)
            self._issued = True
        return self._key.hex()


def reopen_no_change() -> tuple[int, dict[str, str]]:
    return 400, {
        "error": "There are no pairing refusals to clear.",
        "code": "pairing_reopen_no_change",
    }
