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
        raise PinMismatchError(
            'The phone certificate changed. If GPU Link was reinstalled or its data cleared on the phone, '
            'or the phone shows "This phone has a new link key", Forget this pairing and pair again. '
            'Otherwise, do not pair again. A changed certificate can mean someone is intercepting the connection.'
        )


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
        self.replace_existing = False

    def _protector(self) -> CredentialProtector:
        if self.protector is None:
            raise PairingStoreError("OS credential protection is unavailable")
        return self.protector

    def _record_path(self, pin: str) -> Path:
        if not isinstance(pin, str) or not _PIN.fullmatch(pin):
            raise CorruptPairingError("Invalid certificate pin")
        # Per-record name follows companion/opos_gpu_link.py KeyStore.
        return self.path / (hashlib.sha256(pin.encode("ascii")).hexdigest()[:24] + ".key")

    @staticmethod
    def _check(info: os.stat_result) -> None:
        if not stat.S_ISREG(info.st_mode):
            raise CorruptPairingError("Saved pairing is not a regular key file")
        if os.name != "nt" and (stat.S_IMODE(info.st_mode) != 0o600 or info.st_uid != os.getuid()):
            raise CorruptPairingError("Saved pairing has unsafe permissions")

    @staticmethod
    def _unique_pairs(pairs: list[tuple[str, object]]) -> dict:
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError("Duplicate field")
            result[key] = value
        return result

    def load(self, pin: str) -> PairingRecord | None:
        protector = self._protector()
        path = self._record_path(pin)
        try:
            fd = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_BINARY", 0))
        except FileNotFoundError:
            return None
        except OSError as error:
            raise PairingStoreError("Could not open saved pairing") from error
        try:
            with os.fdopen(fd, "rb") as handle:
                info = os.fstat(handle.fileno())
                self._check(info)
                if info.st_size > 4096:  # companion/opos_gpu_link.py KeyStore.load.
                    raise CorruptPairingError("Saved pairing is too large")
                sealed = handle.read(4097)  # companion/opos_gpu_link.py KeyStore.load.
            if len(sealed) > 4096:
                raise CorruptPairingError("Saved pairing is too large")
        except OSError as error:
            raise PairingStoreError("Could not read saved pairing") from error
        try:
            data = json.loads(protector.open(sealed), object_pairs_hook=self._unique_pairs)
            if type(data) is not dict or set(data) != {"instance_id", "pin", "key", "pairing_version"}:
                raise ValueError("Incomplete record")
            key = data["key"]
            if type(key) is not str or not _PIN.fullmatch(key):
                raise ValueError("Invalid key")
            record = PairingRecord(data["instance_id"], data["pin"], bytes.fromhex(key), data["pairing_version"])
            record.validate()
            if pin != record.pin:
                raise ValueError("Pin does not match record")
            return record
        except (ValueError, TypeError, UnicodeError, RecursionError, CorruptPairingError) as error:
            raise CorruptPairingError("Saved pairing is corrupt; Forget this pairing and pair again") from error

    def list_records(self) -> tuple[dict[str, PairingRecord], list[Path]]:
        self._protector()
        records: dict[str, PairingRecord] = {}
        unreadable: list[Path] = []
        if not self.path.exists():
            return records, unreadable
        for path in self.path.glob("*.key"):
            try:
                fd = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_BINARY", 0))
                with os.fdopen(fd, "rb") as handle:
                    info = os.fstat(handle.fileno())
                    self._check(info)
                    if info.st_size > 4096:  # companion/opos_gpu_link.py KeyStore.load.
                        raise CorruptPairingError("Saved pairing is too large")
                    data = json.loads(self._protector().open(handle.read(4097)),
                                      object_pairs_hook=self._unique_pairs)
                pin = data["pin"]
                if self._record_path(pin) != path:
                    raise ValueError("Record path mismatch")
                record = self.load(pin)
                if record is None:
                    raise ValueError("Record disappeared")
                records[pin] = record
            except (OSError, ValueError, TypeError, KeyError, RecursionError, PairingStoreError):
                unreadable.append(path)
        return records, unreadable

    def save(self, record: PairingRecord) -> None:
        record.validate()
        path = self._record_path(record.pin)
        data = {"instance_id": record.instance_id, "pin": record.pin,
                "key": record.key.hex(), "pairing_version": record.pairing_version}
        sealed = self._protector().seal(json.dumps(data, sort_keys=True).encode("utf-8"))
        if len(sealed) > 4096:  # companion/opos_gpu_link.py KeyStore.load.
            raise PairingStoreError("Saved pairing is too large")
        self.path.mkdir(mode=0o700, parents=True, exist_ok=True)
        temporary = None
        try:
            fd, temporary = tempfile.mkstemp(dir=self.path, prefix=".pairing-", suffix=".tmp")
            with os.fdopen(fd, "wb") as handle:
                if os.name != "nt":
                    os.fchmod(handle.fileno(), 0o600)
                handle.write(sealed)
                handle.flush()
                os.fsync(handle.fileno())
            try:
                os.link(temporary, path)
            except FileExistsError:
                if not self.replace_existing:
                    raise
                os.replace(temporary, path)
        except FileExistsError as error:
            raise PairingStoreError("Saved pairing already exists") from error
        except OSError as error:
            raise PairingStoreError("Could not save pairing") from error
        finally:
            if temporary is not None:
                try:
                    Path(temporary).unlink(missing_ok=True)
                except OSError:
                    pass

    def forget(self, pin: str) -> bool:
        path = self._record_path(pin)
        try:
            self._check(path.lstat())
            path.unlink()
            return True
        except FileNotFoundError:
            return False
        except OSError as error:
            raise PairingStoreError("Could not remove saved pairing") from error
