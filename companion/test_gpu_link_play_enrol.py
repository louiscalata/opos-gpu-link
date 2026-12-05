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
TAGS = {
    'phone-approved': 'cf28ef95a24c3d1dd8a41fc4994c4c8f95dfab7697166ce72c89ff6715d89e41',
    'companion-confirm': '02b65832ddeb4603df9c809d574317ee750a6f3b0581b1eb3202ef7998af8c55',
    'phone-confirm': '92057f846fc19c2e9a68d7ca675878995c1c30877d0f6a0c00c9305be20990a9',
    'companion-saved': 'd9d7b2e752c03b77e61d011a31335dd21c613c45a40ee9849903d5e966de355e',
    'phone-ready': 'a12db21769fda020011df6732f56e5862b92596da68cbf23b12e1342024f0605',
}


class EnrolTests(unittest.TestCase):
    def setUp(self):
        self.sent = []
        self.records = {}
        self.client = enrol.Enrolment(lambda step, data: self.sent.append((step, data)),
                                      lambda fp, instance, key, version: self.records.__setitem__(fp, (instance, key, version)))

    def begin(self):
        self.client.start('phone-a', FP, LABEL, key=KEY, nc=NC)
        self.assertEqual(self.sent[-1], ('commit', (LABEL, C)))
        self.assertEqual(self.client.challenge(RID, NP), '591714')
        self.assertEqual(self.sent[-1], ('reveal', (KEY, NC)))

    def tag(self, step):
        return pair.confirm_tag(step, KEY, FP, RID, C, NC, NP, LABEL)

    def test_vector_handshake_and_erasure(self):
        self.begin()
        self.client.codes_match()
        self.assertEqual(len(self.sent), 2)
        self.client.receive('phone-approved', bytes.fromhex(TAGS['phone-approved']))
        self.assertEqual(self.sent[-1], ('companion-confirm', self.tag('companion-confirm')))
        self.assertEqual(self.records, {})
        key_ref = self.client.key
        self.client.receive('phone-confirm', self.tag('phone-confirm'))
        self.assertEqual(self.records[FP], ('phone-a', KEY, 'play-pair-v1'))
        self.assertEqual(self.sent[-1], ('companion-saved', self.tag('companion-saved')))
        self.client.receive('phone-ready', self.tag('phone-ready'))
        self.assertEqual(self.client.state, 'complete')
        self.assertEqual(key_ref, bytearray(32))
        self.assertIsNone(self.client.request_id)

    def test_rogue_approval_waits_for_local_action(self):
        self.begin()
        self.client.receive('phone-approved', self.tag('phone-approved'))
        self.assertEqual(len(self.sent), 2)
        self.assertEqual(self.records, {})
        self.client.codes_do_not_match()
        self.assertEqual(self.records, {})
        self.assertIsNone(self.client.key)

    def test_decline_and_malformed_tags_cancel(self):
        for step, tag in [('phone-declined', self.tag('phone-declined')),
                          ('phone-approved', b'bad'), ('phone-approved', bytes(32))]:
            with self.subTest(step=step, tag=tag):
                self.client.cancel()
                self.sent.clear()
                self.begin()
                if step == 'phone-declined':
                    self.client.receive(step, tag)
                else:
                    with self.assertRaises((pair.PairError, enrol.EnrolmentError)):
                        self.client.receive(step, tag)
                self.assertEqual(self.client.state, 'idle')
                self.assertEqual(self.records, {})

    def test_bad_challenge_and_out_of_order_events_cancel(self):
        self.client.start('phone-a', FP, LABEL, key=KEY, nc=NC)
        with self.assertRaises(pair.PairError):
            self.client.challenge(RID[:-1], NP)
        self.assertIsNone(self.client.key)
        self.begin()
        with self.assertRaises(enrol.EnrolmentError):
            self.client.receive('phone-confirm', self.tag('phone-confirm'))
        self.assertEqual(self.records, {})

    def test_second_phone_keeps_first_record(self):
        self.begin()
        self.client.codes_match()
        self.client.receive('phone-approved', self.tag('phone-approved'))
        self.client.receive('phone-confirm', self.tag('phone-confirm'))
        self.client.receive('phone-ready', self.tag('phone-ready'))
        second = enrol.Enrolment(self.client.send, self.client.save)
        other_fp = bytes(32)
        second.start('phone-b', other_fp, LABEL, key=KEY, nc=NC)
        second.challenge(RID, NP)
        args = (KEY, other_fp, RID, second.c, NC, NP, LABEL)
        second.codes_match()
        second.receive('phone-approved', pair.confirm_tag('phone-approved', *args))
        second.receive('phone-confirm', pair.confirm_tag('phone-confirm', *args))
        second.receive('phone-ready', pair.confirm_tag('phone-ready', *args))
        self.assertEqual(set(self.records), {FP, other_fp})


if __name__ == '__main__':
    unittest.main()
