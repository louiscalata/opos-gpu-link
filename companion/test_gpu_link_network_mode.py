# SPDX-License-Identifier: Apache-2.0
import hashlib
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import gpu_link_network_discovery as discovery
import gpu_link_network_mode as mode
import gpu_link_network_pin as pinning
import gpu_link_play_pair as pair
import gpu_link_worker as worker
from opos import gpu_link_proto as proto

SUBNETS = (discovery.LocalSubnet('192.168.4.0/24', 'en0', 'wifi'),)
LEAF = b'phone leaf'
PIN = hashlib.sha256(LEAF).hexdigest()
KEY = bytes(range(32))


class Protector:
    def seal(self, value):
        return value

    def open(self, value):
        return value


class CandidateConnection:
    def version(self):
        return 'TLSv1.3'

    def getpeercert(self, binary_form=False):
        return LEAF

    def close(self):
        pass


class NetworkModeTests(unittest.TestCase):
    def test_multiple_responders_require_owner_selection_and_candidate_pin(self):
        results = (discovery.BrowseResult('phone', {b'v': b'1', b'id': b'claim'},
                                          ('192.168.4.8', '192.168.4.9'), 8767),)
        found = discovery.filter_responders(results, SUBNETS, version_key=b'v',
                                            instance_key=b'id', expected_version=b'1')
        self.assertEqual(len(found), 2)
        chosen = mode.SelectedCandidate(found[1].address, found[1].port, SUBNETS,
                                        lambda *args: CandidateConnection())
        self.assertEqual((chosen.address, chosen.instance_id), ('192.168.4.9', PIN))
        with self.assertRaises(worker.ToolError):
            mode.SelectedCandidate('8.8.8.8', 8767, SUBNETS, lambda *args: CandidateConnection())

    def test_rogue_approval_without_local_match_cannot_save(self):
        with tempfile.TemporaryDirectory() as directory:
            saver = mode.PinStoreSaver(pinning.PinKeyStore(Path(directory), Protector()))
            candidate = mode.SelectedCandidate('192.168.4.8', 8767, SUBNETS,
                                               lambda *args: CandidateConnection())
            client = candidate.enrol(lambda *args: None, saver, b'Studio computer',
                                     token_bytes=lambda size: KEY)
            code, attempt = client.challenge(bytes(range(16)), bytes(range(32, 64)))
            tag = pair.confirm_tag('phone-approved', *client._tag_args())
            client.receive('phone-approved', tag)
            self.assertIsNone(saver.load(PIN, candidate.address, candidate.port))
            client.codes_do_not_match(attempt)
            self.assertIsNone(saver.load(PIN, candidate.address, candidate.port))

    def test_atomic_save_reconnect_and_forget(self):
        with tempfile.TemporaryDirectory() as directory:
            saver = mode.PinStoreSaver(pinning.PinKeyStore(Path(directory), Protector()))
            record = mode.NetworkPairing(PIN, '192.168.4.8', 8767, PIN, proto.pc_id(KEY), PIN)
            saver.save(record, KEY)
            loaded, key = saver.load(PIN, '192.168.4.9', 8767)
            self.assertEqual((loaded.address, key), ('192.168.4.9', KEY))
            self.assertEqual(len(list(Path(directory).glob('*.key'))), 1)
            with self.assertRaises(pinning.PairingStoreError):
                saver.save(record, KEY)
            self.assertTrue(saver.forget(PIN))
            self.assertIsNone(saver.load(PIN, '192.168.4.8', 8767))

    def test_pinned_reconnect_refuses_mismatch(self):
        class Socket:
            def version(self): return 'TLSv1.3'
            def getpeercert(self, binary_form=False): return b'other leaf'
            def close(self): pass
        with self.assertRaises(pinning.PinMismatchError):
            pinning.verify_leaf(Socket(), PIN)

    def test_hello_confirms_before_work(self):
        record = mode.NetworkPairing(PIN, '192.168.4.8', 8767, PIN, proto.pc_id(KEY), PIN)
        pc = mode.NetworkPC(record, KEY, 'Studio computer', SUBNETS)
        calls = []
        def send(method, target, body=b'', signed=True):
            calls.append((method, target, signed))
            if target == '/v1/hello':
                return 200, {'proto': proto.PROTO, 'label': 'Phone',
                             'epoch': bytes(range(proto.EPOCH_BYTES)).hex()}
            return 200, {'proto': proto.PROTO}
        pc.send = send
        pc.hello()
        self.assertEqual(calls[:2], [('GET', '/v1/hello', False), ('POST', '/v1/status', True)])
        self.assertEqual(pc.label_epoch, pc.epoch)
        self.assertEqual(pc.pairing.pin, PIN)

    def test_phone_forgets_computer_requires_pairing_again(self):
        record = mode.NetworkPairing(PIN, '192.168.4.8', 8767, PIN, proto.pc_id(KEY), PIN)
        pc = mode.NetworkPC(record, KEY, 'Studio computer', SUBNETS)
        calls = []
        class Reply:
            status, length = 401, 0
            def __enter__(self): return self
            def __exit__(self, *args): pass
            def getheaders(self): return []
            def getheader(self, key, default=None): return default
            def read(self, limit): return b''
        class Connection:
            def __init__(self, *args): pass
            def request(self, method, target, body=b'', headers=None): calls.append(target)
            def getresponse(self): return Reply()
            def close(self): pass
        pc.connection_factory = Connection
        with self.assertRaises(mode.PairingForgottenError):
            pc.hello()
        self.assertEqual(calls, ['/v1/hello'])
        self.assertEqual(pc.pairing.pin, PIN)

    def test_adb_absent_signed_poll_and_answer(self):  # noqa: C901
        record = mode.NetworkPairing(PIN, '192.168.4.8', 8767, PIN, proto.pc_id(KEY), PIN)
        epoch = bytes(range(proto.EPOCH_BYTES))
        exchanges = []

        class Reply:
            def __init__(self, status, body, mac=None):
                self.status, self.body, self.length = status, body, 0
                self.fields = [('Content-Length', str(len(body)))]
                if mac is not None:
                    self.fields.append(('X-Link-Mac', mac))

            def __enter__(self): return self
            def __exit__(self, *args): pass
            def getheaders(self): return self.fields
            def getheader(self, key, default=None):
                return next((v for k, v in self.fields if k.lower() == key.lower()), default)
            def read(self, limit): return self.body

        class Connection:
            def __init__(self, address, port, pin, timeout):
                self.address, self.port, self.pin = address, port, pin
                self.response_class = None

            def request(self, method, target, body=b'', headers=None):
                self.method, self.target, self.body, self.headers = method, target, body, headers
                exchanges.append((method, target, dict(headers)))

            def getresponse(self):
                if self.target == '/v1/hello':
                    return Reply(200, proto.dumps({'proto': proto.PROTO, 'label': 'Phone', 'epoch': epoch.hex()}))
                nonce = bytes.fromhex(self.headers['X-Link-Nonce'])
                expected = proto.request_mac(KEY, epoch, self.method, self.target, '', nonce, self.body)
                if self.headers['X-Link-Mac'] != expected:
                    raise AssertionError('bad request signature')
                if self.target == '/v1/status':
                    value = {'cancel': None, 'proto': proto.PROTO}
                elif self.target == '/v1/work?wait=0':
                    value = {'lease': '00' * proto.LEASE_BYTES, 'model_sha256': '00' * 32,
                             'question': 'Hi', 'partial': ''}
                else:
                    value = {'acked': 2}
                raw = proto.dumps(value)
                return Reply(200, raw, proto.reply_mac(KEY, nonce, 200, '', raw))

            def close(self): pass

        with patch.dict(os.environ, {'PATH': ''}):
            pc = mode.NetworkPC(record, KEY, 'Studio computer', SUBNETS, connection_factory=Connection)
            pc.hello()
            self.assertEqual(pc.send('GET', '/v1/work?wait=0')[1]['question'], 'Hi')
            self.assertEqual(pc.send('POST', '/v1/runs/' + '00' * proto.LEASE_BYTES + '/text',
                                     proto.dumps({'text': 'OK'}))[1]['acked'], 2)
        self.assertEqual(exchanges[0][2]['X-Link-Pc'], proto.pc_id(KEY))
        self.assertNotIn('X-Link-Mac', exchanges[0][2])
        self.assertEqual([item[1] for item in exchanges],
                         ['/v1/hello', '/v1/status', '/v1/work?wait=0',
                          '/v1/runs/' + '00' * proto.LEASE_BYTES + '/text'])
        self.assertTrue(all(item[2]['Host'] == '192.168.4.8:8767' for item in exchanges))

    def test_ip_literal_host_and_hello_id(self):
        self.assertEqual(mode.host_header('192.168.4.8', 8767), '192.168.4.8:8767')
        self.assertEqual(mode.host_header('fd00::8', 8767), '[fd00::8]:8767')
        record = mode.NetworkPairing(PIN, '192.168.4.8', 8767, PIN, proto.pc_id(KEY), PIN)
        pc = mode.NetworkPC(record, KEY, 'Studio computer', SUBNETS)
        self.assertEqual(pc.pairing.computer_id, proto.pc_id(KEY))


if __name__ == '__main__':
    unittest.main()
