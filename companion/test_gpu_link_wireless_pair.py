# SPDX-License-Identifier: Apache-2.0
import hmac
import unittest
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch

from gpu_link_wireless_pair import ENROL, PairingLink, PairingWindow, base64url, comparison_code


class PairingWindowTest(unittest.TestCase):
    def setUp(self):
        self.now = 32
        self.window = PairingWindow("192.168.1.2", 47867, "ab" * 32,
                                    clock=lambda: self.now, wall_clock=lambda: 1000)
        self.frame = ENROL + base64url(self.window.link.challenge).encode("ascii") + b"\n"

    def test_expiry(self):
        self.now = self.window.deadline
        self.assertFalse(self.window.open())
        self.assertFalse(self.window.claim(self.frame))

    def test_only_one_connection_can_claim_the_challenge(self):
        with ThreadPoolExecutor(4) as executor:
            self.assertEqual(list(executor.map(self.window.claim, [self.frame] * 4)).count(True), 1)
        self.assertFalse(self.window.open())

    def test_wrong_challenge_uses_constant_time_comparison_and_third_attempt_closes(self):
        wrong = ENROL + b"-" * 22 + b"\n"
        with patch("gpu_link_wireless_pair.hmac.compare_digest", wraps=hmac.compare_digest) as compare:
            for _ in range(2):
                self.assertFalse(self.window.claim(wrong))
                self.assertTrue(self.window.open())
            self.assertFalse(self.window.claim(wrong))
            compare.assert_called_with(wrong, self.frame)
            self.assertEqual(compare.call_count, 3)
        self.assertTrue(self.window.finished.is_set())
        self.assertFalse(self.window.claim(self.frame))

    def test_valid_challenge_after_a_typo(self):
        self.assertFalse(self.window.claim(b"unexpected"))
        self.assertTrue(self.window.claim(self.frame))

    def test_comparison_code_binds_both_certificates_and_the_challenge(self):
        fields = (bytes(range(32)), bytes(range(32, 64)), b"a" * 16)
        self.assertRegex(comparison_code(*fields), r"^[0-9]{6}$")
        self.assertNotEqual(comparison_code(*fields), comparison_code(fields[1], fields[0], fields[2]))
        self.assertNotEqual(comparison_code(*fields), comparison_code(*fields[:2], b"b" * 16))

    def test_link_round_trip_and_wire_format(self):
        for address in ("192.168.1.2", "fd00::5"):
            link = PairingLink(address, 47867, bytes(32), bytes(16), 1120)
            value = (f"opos-gpulink://pair?v=1&h={address}&p=47867"
                     f"&fp={'A' * 43}&c={'A' * 22}&e=1120")
            self.assertEqual(str(link), value)
            self.assertEqual(PairingLink.parse(value), link)
        self.assertEqual(self.window.link.expiry, 1120)

    def test_link_rejects_duplicate_padded_or_out_of_range_fields(self):
        value = str(self.window.link)
        for invalid in (value + "&v=1", value.replace("&c=", "=&c="), value.replace("47867", "65536"),
                        value + "#other", value.replace("&e=1120", "&e=01120")):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                PairingLink.parse(invalid)
