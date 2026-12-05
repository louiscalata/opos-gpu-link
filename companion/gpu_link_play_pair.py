# SPDX-License-Identifier: Apache-2.0
"""Play pairing values from docs/PLAY-FLAVOR.md: framing, commitment, code, and confirmation tags.

Pure functions only. The pairing state machine, challenge cap, and transport belong to the
companion network orchestration.
"""

from __future__ import annotations

import hashlib
import hmac
import struct
import unicodedata

VERSION = b"play-pair-v1"
COMMIT_DOMAIN = b"opos-play-pair-commit"
CODE_DOMAIN = b"opos-play-pair-code"
CONFIRM_DOMAIN = b"opos-play-pair-confirm"
STEPS = (
    "phone-approved",
    "phone-declined",
    "companion-confirm",
    "phone-confirm",
    "companion-saved",
    "phone-ready",
)
SECRET_BYTES = 32
REQUEST_ID_BYTES = 16
MAX_LABEL_BYTES = 64
CODE_DIGITS = 6
_REJECTED_CATEGORIES = frozenset({"Cc", "Cf", "Zl", "Zp"})


class PairError(ValueError):
    """A pairing value with the wrong length or form. `code` names the field."""

    def __init__(self, code: str) -> None:
        super().__init__(code)
        self.code = code


def frame(value: bytes) -> bytes:
    """F(x): the 4-byte big-endian length of x, then x."""
    return struct.pack(">I", len(value)) + value


def cert_fingerprint(der: bytes) -> bytes:
    """cert_fp: SHA-256 over the complete DER-encoded leaf certificate."""
    if not der:
        raise PairError("certificate")
    return hashlib.sha256(der).digest()


def check_label(label: bytes) -> str:
    """Return the computer label as text, or raise PairError("label").

    Rejects Cc, Cf, Zl and Zp, and any character unassigned in Unicode 3.2. Android
    API 29 and later know every Unicode 3.2 character, so every phone accepts a label
    this check accepts, whatever Unicode version the companion's Python ships.
    """
    if not 1 <= len(label) <= MAX_LABEL_BYTES:
        raise PairError("label")
    try:
        text = label.decode("utf-8")
    except UnicodeDecodeError:
        raise PairError("label") from None
    if unicodedata.normalize("NFC", text) != text:
        raise PairError("label")
    for char in text:
        if unicodedata.ucd_3_2_0.category(char) == "Cn" or unicodedata.category(char) in _REJECTED_CATEGORIES:
            raise PairError("label")
    return text


def _check(name: str, value: bytes, size: int) -> None:
    if len(value) != size:
        raise PairError(name)


def _checked(cert_fp: bytes, key: bytes, nc: bytes, label: bytes) -> None:
    _check("cert_fp", cert_fp, SECRET_BYTES)
    _check("key", key, SECRET_BYTES)
    _check("nc", nc, SECRET_BYTES)
    check_label(label)


def commitment(cert_fp: bytes, key: bytes, nc: bytes, label: bytes) -> bytes:
    """C, sent by the companion before it sees Np."""
    _checked(cert_fp, key, nc, label)
    parts = (COMMIT_DOMAIN, VERSION, cert_fp, key, nc, label)
    return hashlib.sha256(b"".join(frame(part) for part in parts)).digest()


def verify_commitment(c: bytes, cert_fp: bytes, key: bytes, nc: bytes, label: bytes) -> bool:
    """Whether the revealed key and Nc open C. Compared in constant time."""
    _check("c", c, SECRET_BYTES)
    return hmac.compare_digest(c, commitment(cert_fp, key, nc, label))


def code_hash(cert_fp: bytes, key: bytes, nc: bytes, np: bytes, label: bytes) -> bytes:
    """H, the hash both screens derive the code from."""
    _checked(cert_fp, key, nc, label)
    _check("np", np, SECRET_BYTES)
    parts = (CODE_DOMAIN, VERSION, cert_fp, key, nc, np, label)
    return hashlib.sha256(b"".join(frame(part) for part in parts)).digest()


def display_code(h: bytes) -> str:
    """uint64be(H[0:8]) mod 1,000,000 as exactly six digits."""
    _check("h", h, SECRET_BYTES)
    return f"{int.from_bytes(h[:8], 'big') % 10**CODE_DIGITS:0{CODE_DIGITS}d}"


def confirm_tag(
    step: str, key: bytes, cert_fp: bytes, request_id: bytes, c: bytes, nc: bytes, np: bytes, label: bytes
) -> bytes:
    """T(step), the key-authenticated tag on one confirmation message."""
    if step not in STEPS:
        raise PairError("step")
    _checked(cert_fp, key, nc, label)
    _check("request_id", request_id, REQUEST_ID_BYTES)
    _check("c", c, SECRET_BYTES)
    _check("np", np, SECRET_BYTES)
    parts = (CONFIRM_DOMAIN, step.encode("ascii"), VERSION, cert_fp, request_id, c, nc, np, label)
    return hmac.new(key, b"".join(frame(part) for part in parts), hashlib.sha256).digest()


def verify_confirm_tag(
    tag: bytes, step: str, key: bytes, cert_fp: bytes, request_id: bytes, c: bytes, nc: bytes, np: bytes, label: bytes
) -> bool:
    """Whether tag is T(step) for this transcript. Compared in constant time."""
    _check("tag", tag, SECRET_BYTES)
    return hmac.compare_digest(tag, confirm_tag(step, key, cert_fp, request_id, c, nc, np, label))
