# SPDX-License-Identifier: Apache-2.0
"""TLS leaf pin checks and durable network pairing records."""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import re
import ssl
import stat
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol


class PinMismatchError(Exception):
    pass


class PairingStoreError(Exception):
    pass


class CorruptPairingError(PairingStoreError):
    pass


class CredentialProtector(Protocol):
    def seal(self, plaintext: bytes) -> bytes: ...
    def open(self, ciphertext: bytes) -> bytes: ...


_PIN = re.compile(r"[0-9a-f]{64}\Z")  # SHA-256 leaf fingerprint; docs/PLAY-FLAVOR.md, Network transport and pairing.


def client_context() -> ssl.SSLContext:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.maximum_version = ssl.TLSVersion.TLSv1_3
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE
    return context


def verify_leaf(connection: ssl.SSLObject | ssl.SSLSocket, expected_pin: str) -> None:
    if not _PIN.fullmatch(expected_pin):
        raise CorruptPairingError("Saved certificate pin is invalid")
    if connection.version() != "TLSv1.3":
        raise ssl.SSLError("TLS 1.3 is required")
    leaf = connection.getpeercert(binary_form=True)
    if not leaf:
        raise ssl.SSLError("Server certificate is missing")
    actual = hashlib.sha256(leaf).hexdigest()
    if not hmac.compare_digest(actual, expected_pin):
        raise PinMismatchError("Phone certificate changed; Forget this phone and pair again")


@dataclass(frozen=True)
class PairingRecord:
    instance_id: str
    pin: str
    key: bytes
    pairing_version: int

    def validate(self) -> None:
        if not self.instance_id or not isinstance(self.instance_id, str):
            raise CorruptPairingError("Invalid phone instance ID")
        if not isinstance(self.pin, str) or not _PIN.fullmatch(self.pin):
            raise CorruptPairingError("Invalid certificate pin")
        if not isinstance(self.key, bytes) or len(self.key) != 32:  # gpu_link_proto.KEY_BYTES.
            raise CorruptPairingError("Invalid shared key")
        if type(self.pairing_version) is not int or self.pairing_version < 1:
            raise CorruptPairingError("Invalid pairing version")


class PinKeyStore:
    def __init__(self, path: Path, protector: CredentialProtector | None = None):
        self.path = path
        self.protector = protector

    def _protector(self) -> CredentialProtector:
        if self.protector is None:
            raise PairingStoreError("OS credential protection is unavailable")
        return self.protector

    def load(self) -> dict[str, PairingRecord]:
        protector = self._protector()
        try:
            fd = os.open(self.path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_BINARY", 0))
        except FileNotFoundError:
            return {}
        except OSError as error:
            raise PairingStoreError("Could not open saved pairings") from error
        try:
            with os.fdopen(fd, "rb") as handle:
                info = os.fstat(handle.fileno())
                if not stat.S_ISREG(info.st_mode) or (os.name != "nt" and
                        (stat.S_IMODE(info.st_mode) != 0o600 or info.st_uid != os.getuid())):
                    raise CorruptPairingError("Saved pairings have unsafe permissions")
                sealed = handle.read()
            data = json.loads(protector.open(sealed))
            if type(data) is not dict:
                raise ValueError("Not an object")
            records = {}
            for pin, value in data.items():
                if type(value) is not dict or set(value) != {"instance_id", "pin", "key", "pairing_version"}:
                    raise ValueError("Incomplete record")
                key = value["key"]
                if type(key) is not str or not re.fullmatch(r"[0-9a-f]{64}", key):
                    raise ValueError("Invalid key")
                record = PairingRecord(value["instance_id"], value["pin"], bytes.fromhex(key), value["pairing_version"])
                record.validate()
                if pin != record.pin:
                    raise ValueError("Pin does not match record")
                records[pin] = record
            return records
        except (ValueError, TypeError, UnicodeError, CorruptPairingError, OSError) as error:
            raise CorruptPairingError("Saved pairings are corrupt; Forget and pair again") from error

    def save(self, record: PairingRecord) -> None:
        record.validate()
        records = self.load()
        if record.pin in records:
            raise PairingStoreError("Saved pairing already exists")
        records[record.pin] = record
        self._write(records)

    def forget(self, pin: str) -> bool:
        records = self.load()
        if pin not in records:
            return False
        del records[pin]
        self._write(records)
        return True

    def _write(self, records: dict[str, PairingRecord]) -> None:
        data = {pin: {"instance_id": r.instance_id, "pin": r.pin,
                      "key": r.key.hex(), "pairing_version": r.pairing_version}
                for pin, r in records.items()}
        sealed = self._protector().seal(json.dumps(data, sort_keys=True).encode("utf-8"))
        self.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        temp = None
        try:
            with tempfile.NamedTemporaryFile(dir=self.path.parent, prefix=".pairing-", delete=False) as handle:
                temp = Path(handle.name)
                if os.name != "nt":
                    os.fchmod(handle.fileno(), 0o600)
                handle.write(sealed)
                handle.flush()
                os.fsync(handle.fileno())
            os.replace(temp, self.path)
            temp = None
            if os.name != "nt":
                fd = os.open(self.path.parent, os.O_RDONLY)
                try:
                    os.fsync(fd)
                finally:
                    os.close(fd)
        except OSError as error:
            raise PairingStoreError("Could not save pairing") from error
        finally:
            if temp is not None:
                temp.unlink(missing_ok=True)
