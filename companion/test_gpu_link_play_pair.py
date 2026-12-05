# SPDX-License-Identifier: Apache-2.0
import hashlib
import itertools
import unittest

import gpu_link_play_pair as pair

FP = hashlib.sha256(b"certificate").digest()
KEY = bytes(range(32))
NC = bytes(range(32, 64))
NP = bytes(range(64, 96))
RID = bytes(range(16))
LABEL = b"Studio computer"


class PlayPairTests(unittest.TestCase):
    def test_frame_is_length_prefixed(self):
        self.assertEqual(pair.frame(b""), b"\0\0\0\0")
        self.assertEqual(pair.frame(b"ab"), b"\0\0\0\x02ab")

    def test_commitment_opens_only_with_the_committed_values(self):
        c = pair.commitment(FP, KEY, NC, LABEL)
        self.assertTrue(pair.verify_commitment(c, FP, KEY, NC, LABEL))
        other = bytes(32)
        self.assertFalse(pair.verify_commitment(c, other, KEY, NC, LABEL))
        self.assertFalse(pair.verify_commitment(c, FP, other, NC, LABEL))
        self.assertFalse(pair.verify_commitment(c, FP, KEY, other, LABEL))
        self.assertFalse(pair.verify_commitment(c, FP, KEY, NC, b"Other computer"))

    def test_framing_separates_field_boundaries(self):
        self.assertNotEqual(pair.commitment(FP, KEY, NC, b"ab"), pair.commitment(FP, KEY, NC, b"a"))

    def test_code_is_six_digits_and_depends_on_every_input(self):
        base = pair.display_code(pair.code_hash(FP, KEY, NC, NP, LABEL))
        self.assertRegex(base, r"^[0-9]{6}$")
        hashes = {
            pair.code_hash(FP, KEY, NC, NP, LABEL),
            pair.code_hash(bytes(32), KEY, NC, NP, LABEL),
            pair.code_hash(FP, bytes(32), NC, NP, LABEL),
            pair.code_hash(FP, KEY, bytes(32), NP, LABEL),
            pair.code_hash(FP, KEY, NC, bytes(32), LABEL),
            pair.code_hash(FP, KEY, NC, NP, b"Other"),
        }
        self.assertEqual(len(hashes), 6)

    def test_display_code_uses_unsigned_big_endian_and_keeps_leading_zeros(self):
        self.assertEqual(pair.display_code(bytes(32)), "000000")
        h = bytes([0xFF] * 8) + bytes(24)
        self.assertEqual(pair.display_code(h), f"{(2**64 - 1) % 1_000_000:06d}")

    def test_each_step_has_a_distinct_tag(self):
        c = pair.commitment(FP, KEY, NC, LABEL)
        tags = {step: pair.confirm_tag(step, KEY, FP, RID, c, NC, NP, LABEL) for step in pair.STEPS}
        self.assertEqual(len(set(tags.values())), len(pair.STEPS))
        for step, other in itertools.permutations(pair.STEPS, 2):
            self.assertFalse(pair.verify_confirm_tag(tags[step], other, KEY, FP, RID, c, NC, NP, LABEL))
        self.assertTrue(pair.verify_confirm_tag(tags["phone-ready"], "phone-ready", KEY, FP, RID, c, NC, NP, LABEL))
        self.assertFalse(
            pair.verify_confirm_tag(tags["phone-ready"], "phone-ready", KEY, FP, bytes(16), c, NC, NP, LABEL)
        )

    def test_unknown_step_is_rejected(self):
        c = pair.commitment(FP, KEY, NC, LABEL)
        with self.assertRaises(pair.PairError) as raised:
            pair.confirm_tag("approved", KEY, FP, RID, c, NC, NP, LABEL)
        self.assertEqual(raised.exception.code, "step")

    def test_wrong_lengths_name_the_field(self):
        c = pair.commitment(FP, KEY, NC, LABEL)
        cases = {
            "cert_fp": lambda: pair.commitment(FP[:31], KEY, NC, LABEL),
            "key": lambda: pair.commitment(FP, KEY + b"\0", NC, LABEL),
            "nc": lambda: pair.code_hash(FP, KEY, NC[:1], NP, LABEL),
            "np": lambda: pair.code_hash(FP, KEY, NC, NP[:31], LABEL),
            "request_id": lambda: pair.confirm_tag("phone-ready", KEY, FP, RID[:15], c, NC, NP, LABEL),
            "c": lambda: pair.verify_commitment(c[:31], FP, KEY, NC, LABEL),
            "tag": lambda: pair.verify_confirm_tag(b"", "phone-ready", KEY, FP, RID, c, NC, NP, LABEL),
            "h": lambda: pair.display_code(b"\0" * 8),
        }
        for field, call in cases.items():
            with self.subTest(field=field), self.assertRaises(pair.PairError) as raised:
                call()
            self.assertEqual(raised.exception.code, field)

    def test_labels_are_bounded_canonical_and_printable(self):
        self.assertEqual(pair.check_label("Caf\u00e9".encode()), "Caf\u00e9")
        self.assertEqual(pair.check_label(b"x" * 64), "x" * 64)
        for bad in (b"", b"x" * 65, b"\xff", "Cafe\u0301".encode(), b"a\tb", "a\u202eb".encode(),
                    "a\u2028b".encode(), "a\u2029b".encode(), "a\u200bb".encode(),
                    "\u0890".encode()):
            with self.subTest(label=bad), self.assertRaises(pair.PairError):
                pair.check_label(bad)

    def test_labels_use_only_characters_every_android_version_knows(self):
        for newer in ("\U0001f5a5", "\U0001f972", "\u20bf"):
            with self.subTest(char=hex(ord(newer))), self.assertRaises(pair.PairError):
                pair.check_label(f"Desk {newer}".encode())


if __name__ == "__main__":
    unittest.main()
