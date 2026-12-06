# SPDX-License-Identifier: Apache-2.0
"""Associate a protected wireless pairing record with its TLS trust anchor."""

from __future__ import annotations

import hashlib
import os
import ssl
import tempfile
from pathlib import Path

from gpu_link_network_mode import PAIRING_VERSION
from gpu_link_network_pin import CorruptPairingError, PairingRecord, PinKeyStore
from gpu_link_wireless_listener import CERT_LIMIT, TrustedPhone, certificate_der
from opos import gpu_link_proto as proto


class WirelessPairings:
    def __init__(self, state_dir: Path, protector):
        self.path = state_dir / "wireless-pairings"
        self.records = PinKeyStore(self.path, protector)

    @staticmethod
    def _matches_identity(record):
        return record.instance_id in (record.pin, proto.pc_id(record.key))

    def save(self, certificate: bytes, record: PairingRecord, *, replace: bool = False):
        """Save after owner approval. The protected record commits trust."""
        record.validate()
        pin = hashlib.sha256(certificate).hexdigest()
        if (pin != record.pin or not self._matches_identity(record) or record.pairing_version != PAIRING_VERSION
                or not 0 < len(certificate) <= CERT_LIMIT):
            raise CorruptPairingError("Wireless certificate and pairing do not match")
        pem = ssl.DER_cert_to_PEM_cert(certificate)
        if len(pem) > CERT_LIMIT:
            raise CorruptPairingError("Wireless certificate is too large")
        # Validate the anchor before making the pairing visible.
        ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER).load_verify_locations(cadata=pem)
        self.path.mkdir(mode=0o700, parents=True, exist_ok=True)
        path = self.path / f"{pin}.pem"
        with tempfile.NamedTemporaryFile(dir=self.path) as staging:
            staging.write(pem.encode("ascii"))
            staging.flush()
            os.fsync(staging.fileno())
            try:
                os.link(staging.name, path)
            except FileExistsError:
                if certificate_der(path) != certificate:
                    raise CorruptPairingError("Saved wireless certificate does not match") from None
        self.records.save(record, replace=replace)

    def phones(self) -> dict[str, TrustedPhone]:
        records, _ = self.records.list_records()
        phones = {}
        for pin, record in records.items():
            if not self._matches_identity(record) or record.pairing_version != PAIRING_VERSION:
                continue
            try:
                certificate = certificate_der(self.path / f"{pin}.pem")
            except (OSError, ValueError, CorruptPairingError):
                continue
            if hashlib.sha256(certificate).hexdigest() == pin:
                phones[pin] = TrustedPhone(certificate, record)
        return phones

    def forget(self, pin: str) -> bool:
        # The public certificate is inert without the protected pairing record.
        return self.records.forget(pin)
