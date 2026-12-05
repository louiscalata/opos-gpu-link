# SPDX-License-Identifier: Apache-2.0
import hashlib
import os
import ssl
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from gpu_link_network_pin import (
    CorruptPairingError,
    PairingRecord,
    PairingStoreError,
    PinKeyStore,
    PinMismatchError,
    client_context,
    verify_leaf,
)


class PlainTestProtector:
    def seal(self, plaintext):
        return plaintext

    def open(self, ciphertext):
        return ciphertext


class FakeConnection:
    def __init__(self, leaf=b"certificate", version="TLSv1.3"):
        self.leaf = leaf
        self.tls_version = version

    def version(self):
        return self.tls_version

    def getpeercert(self, binary_form=False):
        assert binary_form
        return self.leaf


class NetworkPinTest(unittest.TestCase):
    def test_good_pin_and_tls_context(self):
        context = client_context()
        self.assertEqual(context.minimum_version, ssl.TLSVersion.TLSv1_3)
        self.assertEqual(context.maximum_version, ssl.TLSVersion.TLSv1_3)
        self.assertEqual(context.verify_mode, ssl.CERT_NONE)
        verify_leaf(FakeConnection(), hashlib.sha256(b"certificate").hexdigest())

    def test_changed_pin_is_distinct_and_never_replaced(self):
        with self.assertRaises(PinMismatchError):
            verify_leaf(FakeConnection(b"new certificate"), hashlib.sha256(b"certificate").hexdigest())

    def test_tls_12_refused(self):
        with self.assertRaises(ssl.SSLError):
            verify_leaf(FakeConnection(version="TLSv1.2"), hashlib.sha256(b"certificate").hexdigest())

    def test_corrupt_store_refuses_signed_work(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "pairings"
            path.write_bytes(b"{")
            os.chmod(path, 0o600)
            store = PinKeyStore(path, PlainTestProtector())
            with self.assertRaises(CorruptPairingError):
                store.load()
            with self.assertRaises(CorruptPairingError):
                store.save(self.record(b"one"))

    def test_save_interrupted_preserves_previous_records(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            first = self.record(b"one")
            store.save(first)
            with patch("gpu_link_network_pin.os.replace", side_effect=OSError("interrupted")):
                with self.assertRaises(PairingStoreError):
                    store.save(self.record(b"two"))
            self.assertEqual(store.load(), {first.pin: first})
            self.assertEqual(list(Path(directory).glob(".pairing-*")), [])

    def test_several_records_and_forget_one(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            first, second = self.record(b"one"), self.record(b"two")
            store.save(first)
            store.save(second)
            self.assertEqual(store.load(), {first.pin: first, second.pin: second})
            self.assertTrue(store.forget(first.pin))
            self.assertEqual(store.load(), {second.pin: second})

    def test_unavailable_credentials_refuse_work(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(PairingStoreError):
                PinKeyStore(Path(directory) / "pairings").load()

    @staticmethod
    def record(leaf):
        return PairingRecord("instance", hashlib.sha256(leaf).hexdigest(), b"k" * 32, 1)


if __name__ == "__main__":
    unittest.main()
