# SPDX-License-Identifier: Apache-2.0
import unittest

import gpu_link_play_enrol as enrol
import gpu_link_play_pair as pair

FP = bytes.fromhex('306f36d3dfba439b8b8edd0e2149017491bce07bde0247e53dfdb0f1abecdc52')
KEY = bytes(range(32))
NC = bytes(range(32, 64))
NP = bytes(range(64, 96))
RID = bytes(range(96, 112))
LABEL = b'Studio computer'
C = bytes.fromhex('e4df4405f3722a0ab6708393d909a3bc3c20d3c0eb437e919bbf44c4057ae846')
# android/tests/fixtures/play-pair-vectors.tsv, confirm_tag rows for this transcript.
TAGS = {name: bytes.fromhex(value) for name, value in {
    'phone-approved': 'cf28ef95a24c3d1dd8a41fc4994c4c8f95dfab7697166ce72c89ff6715d89e41',
    'phone-declined': 'ad427d37ea554a2d911d44d4fe4824ae3266e9f298ac4e987a03ed2f084dd336',
    'companion-confirm': '02b65832ddeb4603df9c809d574317ee750a6f3b0581b1eb3202ef7998af8c55',
    'phone-confirm': '92057f846fc19c2e9a68d7ca675878995c1c30877d0f6a0c00c9305be20990a9',
    'companion-saved': '74311ad56f23a583938a368e631e74e7411ef9959f67dacf897ff4103968412d',
    'phone-ready': '364178d9ee00b37ffaae3051987aae4c34d705dbce76edc444175a85fcf71c89',
}.items()}


class EnrolTests(unittest.TestCase):
    def setUp(self):
        self.sent = []
        self.saved = []
        self.closed = []
        self.secrets = iter((KEY, NC, bytes(reversed(KEY)), bytes(reversed(NC)), KEY, NC))
        self.client = enrol.Enrolment(self.send, self.save, lambda: self.closed.append(True),
                                      token_bytes=lambda size: next(self.secrets))

    def send(self, step, data):
        self.sent.append((step, data))

    def save(self, *record):
        self.saved.append(record)

    def begin(self):
        self.client.start('phone-a', FP, LABEL)
        self.assertEqual(self.sent[-1], ('commit', (LABEL, C)))
        code, attempt = self.client.challenge(RID, NP)
        self.assertEqual(code, '591714')
        self.assertIs(attempt, self.client.attempt)
        self.assertEqual(self.sent[-1], ('reveal', (KEY, NC)))
        return attempt

    def assert_erased(self, refs):
        self.assertEqual(self.client.state, 'idle')
        self.assertIsNone(self.client.request_id)
        for ref in refs:
            self.assertEqual(ref, bytearray(len(ref)))
        self.assertEqual(len(self.closed), 1)

    def test_vector_handshake_and_erasure(self):
        attempt = self.begin()
        self.client.codes_match(attempt)
        self.assertEqual(len(self.sent), 2)
        self.client.receive('phone-approved', TAGS['phone-approved'])
        self.assertEqual(self.sent[-1], ('companion-confirm', TAGS['companion-confirm']))
        self.client.codes_match(attempt)
        self.assertEqual(len(self.sent), 3)
        refs = (self.client.key, self.client.nc, self.client.np)
        self.client.receive('phone-confirm', TAGS['phone-confirm'])
        self.assertEqual(self.saved, [(FP, 'phone-a', KEY, 'play-pair-v1')])
        self.assertEqual(self.sent[-1], ('companion-saved', TAGS['companion-saved']))
        self.client.receive('phone-ready', TAGS['phone-ready'])
        self.assertEqual(self.client.state, 'complete')
        self.assertEqual(self.closed, [])
        for ref in refs:
            self.assertEqual(ref, bytearray(len(ref)))

    def test_approval_first_and_rogue_decline(self):
        attempt = self.begin()
        self.client.receive('phone-approved', TAGS['phone-approved'])
        self.assertEqual(len(self.sent), 2)
        self.assertEqual(self.saved, [])
        refs = (self.client.key, self.client.nc, self.client.np)
        self.client.receive('phone-declined', TAGS['phone-declined'])
        self.assert_erased(refs)
        self.assertEqual(self.saved, [])
        with self.assertRaises(enrol.EnrolmentError):
            self.client.codes_match(attempt)

    def test_approval_first_completes_after_local_match(self):
        attempt = self.begin()
        self.client.receive('phone-approved', TAGS['phone-approved'])
        self.client.codes_match(attempt)
        self.assertEqual(self.sent[-1], ('companion-confirm', TAGS['companion-confirm']))
        self.client.receive('phone-confirm', TAGS['phone-confirm'])
        self.client.receive('phone-ready', TAGS['phone-ready'])
        self.assertEqual(len(self.saved), 1)

    def test_repeated_match_after_save_keeps_connection(self):
        attempt = self.begin()
        self.client.codes_match(attempt)
        self.client.receive('phone-approved', TAGS['phone-approved'])
        self.client.receive('phone-confirm', TAGS['phone-confirm'])
        sent_before = list(self.sent)
        self.client.codes_match(attempt)
        self.assertEqual(self.client.state, 'phone-ready')
        self.assertEqual(self.sent, sent_before)
        self.assertEqual(len(self.saved), 1)
        self.assertEqual(self.closed, [])
        self.client.receive('phone-ready', TAGS['phone-ready'])
        self.client.codes_match(attempt)
        self.assertEqual(self.client.state, 'complete')
        self.assertEqual(len(self.saved), 1)
        self.assertEqual(self.closed, [])

    def test_mismatch_closes_and_erases(self):
        attempt = self.begin()
        refs = (self.client.key, self.client.nc, self.client.np)
        self.client.codes_do_not_match(attempt)
        self.assert_erased(refs)
        self.assertEqual(self.saved, [])

    def test_bad_tags_and_repeated_messages_abort(self):
        cases = [('phone-approved', b'bad'), ('phone-approved', bytes(32)),
                 ('phone-approved', pair.confirm_tag('phone-approved', KEY, bytes(32), RID, C, NC, NP, LABEL)),
                 ('phone-confirm', TAGS['phone-confirm']), ('phone-ready', TAGS['phone-ready'])]
        for step, tag in cases:
            with self.subTest(step=step, tag=tag):
                self.setUp()
                self.begin()
                refs = (self.client.key, self.client.nc, self.client.np)
                with self.assertRaises((pair.PairError, enrol.EnrolmentError)):
                    self.client.receive(step, tag)
                self.assert_erased(refs)
                self.assertEqual(self.saved, [])
        for repeated in ('challenge', 'approval'):
            with self.subTest(repeated=repeated):
                self.setUp()
                self.begin()
                refs = (self.client.key, self.client.nc, self.client.np)
                if repeated == 'approval':
                    self.client.receive('phone-approved', TAGS['phone-approved'])
                with self.assertRaises((pair.PairError, enrol.EnrolmentError)):
                    if repeated == 'challenge':
                        self.client.challenge(RID, NP)
                    else:
                        self.client.receive('phone-approved', TAGS['phone-approved'])
                self.assert_erased(refs)
                self.assertEqual(self.saved, [])

    def test_invalid_late_tags_abort_without_duplicate_save(self):
        for step in ('phone-confirm', 'phone-ready'):
            with self.subTest(step=step):
                self.setUp()
                attempt = self.begin()
                self.client.codes_match(attempt)
                self.client.receive('phone-approved', TAGS['phone-approved'])
                if step == 'phone-ready':
                    self.client.receive('phone-confirm', TAGS['phone-confirm'])
                saved_before = len(self.saved)
                refs = (self.client.key, self.client.nc, self.client.np)
                with self.assertRaises(enrol.EnrolmentError):
                    self.client.receive(step, bytes(32))
                self.assert_erased(refs)
                self.assertEqual(len(self.saved), saved_before)

    def test_bad_challenge_and_invalid_instance(self):
        with self.assertRaises(enrol.EnrolmentError):
            self.client.start(None, FP, LABEL)
        self.assertEqual(self.sent, [])
        self.assertEqual(self.closed, [])
        self.client.start('phone-a', FP, LABEL)
        refs = (self.client.key, self.client.nc)
        with self.assertRaises(pair.PairError):
            self.client.challenge(RID[:-1], NP)
        self.assert_erased(refs)

    def test_stale_local_action_cannot_approve_next_candidate(self):
        old = self.begin()
        self.client.cancel()
        self.sent.clear()
        self.client.start('phone-b', FP, LABEL)
        self.client.challenge(RID, NP)
        self.assertIsNot(old, self.client.attempt)
        with self.assertRaises(enrol.EnrolmentError):
            self.client.codes_match(old)
        self.assertEqual(self.client.state, 'comparison')
        self.assertEqual(len(self.sent), 2)
        self.assertEqual(self.saved, [])

    def test_send_and_save_failures_close(self):
        for failure in ('commit', 'reveal', 'companion-confirm', 'save', 'companion-saved'):
            with self.subTest(failure=failure):
                self.setUp()
                original_send, original_save = self.client.send, self.client.save
                def send(step, data, failure=failure, original_send=original_send):
                    if step == failure:
                        raise OSError(step)
                    original_send(step, data)
                def save(*record, failure=failure, original_save=original_save):
                    if failure == 'save':
                        raise OSError('save')
                    original_save(*record)
                self.client.send, self.client.save = send, save
                if failure == 'commit':
                    with self.assertRaises(OSError):
                        self.client.start('phone-a', FP, LABEL)
                else:
                    self.client.start('phone-a', FP, LABEL)
                    if failure == 'reveal':
                        with self.assertRaises(OSError):
                            self.client.challenge(RID, NP)
                    else:
                        self.client.challenge(RID, NP)
                        attempt = self.client.attempt
                        self.client.codes_match(attempt)
                        if failure == 'companion-confirm':
                            with self.assertRaises(OSError):
                                self.client.receive('phone-approved', TAGS['phone-approved'])
                        else:
                            self.client.receive('phone-approved', TAGS['phone-approved'])
                            with self.assertRaises(OSError):
                                self.client.receive('phone-confirm', TAGS['phone-confirm'])
                self.assertEqual(self.client.state, 'idle')
                self.assertEqual(len(self.closed), 1)
                self.assertIsNone(self.client.key)

    def test_second_phone_preserves_first_record(self):
        first = self.begin()
        self.client.codes_match(first)
        self.client.receive('phone-approved', TAGS['phone-approved'])
        self.client.receive('phone-confirm', TAGS['phone-confirm'])
        self.client.receive('phone-ready', TAGS['phone-ready'])
        other_fp = bytes(32)
        second = enrol.Enrolment(self.send, self.save, lambda: self.closed.append(True),
                                 token_bytes=lambda size: next(self.secrets))
        second.start('phone-b', other_fp, LABEL)
        second.challenge(RID, NP)
        args = (second.key, other_fp, RID, second.c, second.nc, second.np, LABEL)
        token = second.attempt
        second.codes_match(token)
        second.receive('phone-approved', pair.confirm_tag('phone-approved', *args))
        second.receive('phone-confirm', pair.confirm_tag('phone-confirm', *args))
        second.receive('phone-ready', pair.confirm_tag('phone-ready', *args))
        self.assertEqual(len(self.saved), 2)
        self.assertEqual(self.saved[0], (FP, 'phone-a', KEY, 'play-pair-v1'))
        self.assertEqual(self.saved[1][0:2], (other_fp, 'phone-b'))
        self.assertNotEqual(self.saved[0][2], self.saved[1][2])


if __name__ == '__main__':
    unittest.main()
