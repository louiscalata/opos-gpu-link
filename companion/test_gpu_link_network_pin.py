# SPDX-License-Identifier: Apache-2.0
import hashlib
import os
import ssl
import tempfile
import unittest
from dataclasses import replace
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

    def test_changed_pin_warns_about_interception(self):
        with self.assertRaisesRegex(PinMismatchError, "Otherwise, do not pair again.*intercepting"):
            verify_leaf(FakeConnection(b"new certificate"), hashlib.sha256(b"certificate").hexdigest())

    def test_tls_12_refused(self):
        with self.assertRaises(ssl.SSLError):
            verify_leaf(FakeConnection(version="TLSv1.2"), hashlib.sha256(b"certificate").hexdigest())

    def test_corrupt_record_is_isolated_and_forget_recovers(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            first, second = self.record(b"one"), self.record(b"two")
            store.save(first)
            store.save(second)
            store._record_path(first.pin).write_bytes(b"{")
            with self.assertRaisesRegex(CorruptPairingError, "Forget this pairing"):
                store.load(first.pin)
            self.assertEqual(store.load(second.pin), second)
            records, unreadable = store.list_records()
            self.assertEqual(records, {second.pin: second})
            self.assertEqual(unreadable, [store._record_path(first.pin)])
            self.assertTrue(store.forget(first.pin))
            self.assertIsNone(store.load(first.pin))

    def test_duplicate_save_and_missing_forget(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            store.save(record)
            with self.assertRaisesRegex(PairingStoreError, "Saved pairing already exists"):
                store.save(replace(record, instance_id="replacement"))
            self.assertFalse(store.forget("0" * 64))
            self.assertEqual(store.load(record.pin), record)

    def test_strict_record_fields_and_duplicates(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            store.save(record)
            path = store._record_path(record.pin)
            original = path.read_text()
            for bad in (original.replace('"pairing_version": 1, ', ''),
                        original.replace('"key":', '"key": "' + '0' * 64 + '", "key":'),
                        original.replace(record.pin, "0" * 64),
                        original.replace(record.key.hex(), "invalid")):
                path.write_text(bad)
                with self.assertRaises(CorruptPairingError):
                    store.load(record.pin)
            path.write_text(original)
            self.assertEqual(store.load(record.pin), record)

    @unittest.skipIf(os.name == "nt", "POSIX permissions")
    def test_permissions_and_symlink_refused(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            store.save(record)
            path = store._record_path(record.pin)
            os.chmod(path, 0o644)
            with self.assertRaises(CorruptPairingError):
                store.load(record.pin)
            os.chmod(path, 0o600)
            path.rename(path.with_suffix(".target"))
            path.symlink_to(path.with_suffix(".target"))
            with self.assertRaises(PairingStoreError):
                store.load(record.pin)
            with self.assertRaises(CorruptPairingError):
                store.forget(record.pin)

    def test_oversized_record_refused(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            store.save(record)
            store._record_path(record.pin).write_bytes(b"x" * 4097)
            with self.assertRaises(CorruptPairingError):
                store.load(record.pin)
            self.assertTrue(store.forget(record.pin))
            self.assertIsNone(store.load(record.pin))

    def test_oversized_forget_preserves_other_pairing(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            first, second = self.record(b"one"), self.record(b"two")
            store.save(first)
            store.save(second)
            store._record_path(first.pin).write_bytes(b"x" * 4097)
            self.assertTrue(store.forget(first.pin))
            self.assertEqual(store.load(second.pin), second)

    def test_copied_record_name_is_unreadable(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            store.save(record)
            copied = store.path / ("f" * 24 + ".key")
            copied.write_bytes(store._record_path(record.pin).read_bytes())
            os.chmod(copied, 0o600)
            records, unreadable = store.list_records()
            self.assertEqual(records, {record.pin: record})
            self.assertEqual(unreadable, [copied])

    def test_save_publishes_complete_record_and_preserves_existing(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            original_link = os.link

            def inspect_link(source, target):
                self.assertFalse(target.exists())
                self.assertGreater(Path(source).stat().st_size, 0)
                return original_link(source, target)

            with patch("gpu_link_network_pin.os.link", side_effect=inspect_link) as link:
                store.save(record)
            link.assert_called_once()
            self.assertEqual(store.load(record.pin), record)
            with self.assertRaises(PairingStoreError):
                store.save(record)
            self.assertEqual(store.load(record.pin), record)

    def test_interrupted_save_does_not_publish_record(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            def interrupt_sync(_fd):
                self.assertFalse(store._record_path(record.pin).exists())
                self.assertIsNone(store.load(record.pin))
                raise OSError("interrupted")

            with patch("gpu_link_network_pin.os.fsync", side_effect=interrupt_sync):
                with self.assertRaises(PairingStoreError):
                    store.save(record)
            self.assertIsNone(store.load(record.pin))
            self.assertEqual(list(store.path.iterdir()), [])

    def test_read_failure_is_distinct(self):
        with tempfile.TemporaryDirectory() as directory:
            store = PinKeyStore(Path(directory) / "pairings", PlainTestProtector())
            record = self.record(b"one")
            store.save(record)
            with patch("gpu_link_network_pin.os.fstat", side_effect=OSError("read failed")):
                with self.assertRaisesRegex(PairingStoreError, "Could not read"):
                    store.load(record.pin)

    def test_unavailable_credentials_refuse_work(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(PairingStoreError):
                PinKeyStore(Path(directory) / "pairings").load("0" * 64)

    @staticmethod
    def record(leaf):
        return PairingRecord("instance", hashlib.sha256(leaf).hexdigest(), b"k" * 32, 1)


if __name__ == "__main__":
    unittest.main()
