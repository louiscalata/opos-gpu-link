# SPDX-License-Identifier: Apache-2.0
import hashlib
import re
import unittest

import gpu_link_qr as qr


class QRTest(unittest.TestCase):
    def test_error_correction_codewords_from_reference(self):
        # Version 1-M, byte-mode "hello", checked against qrcode-terminal's QRCode implementation.
        data = bytes.fromhex("40568656c6c6f0ec11ec11ec11ec11ec")
        self.assertEqual(qr.reed_solomon(data, 10), bytes.fromhex("164fdfd48c11d15c2fb7"))

    def test_format_and_version_bch_words(self):
        self.assertEqual(qr.format_bits(0), 0x5412)
        self.assertEqual(qr.format_bits(5), 0x40CE)
        self.assertEqual(qr.version_bits(7), 0x07C94)
        self.assertEqual(qr.version_bits(10), 0x0A4D3)

    def test_known_answer_matrix(self):
        # Version 1-M, mask 0, byte-mode "hello", from qrcode-terminal's QRCode implementation.
        expected = """\
111111100110001111111
100000101100001000001
101110100101101011101
101110100011001011101
101110101100101011101
100000100000101000001
111111101010101111111
000000000011100000000
101010100101000010010
001011000010001000011
010100101110100011111
110010000000001000010
011010110010101010000
000000001111010100111
111111100011011100111
100000100011110110000
101110101011011100011
101110100100001100110
101110101110100010101
100000100100001010010
111111101110101100011"""
        actual = "\n".join("".join(map(str, row)) for row in qr.encode(b"hello"))
        self.assertEqual(actual, expected)

    def test_version_10_matrix_with_uneven_blocks_and_version_information(self):
        # Byte-mode 181 copies of x, M, mask 2, from the same independent encoder.
        matrix = qr.encode(b"x" * 181)
        self.assertEqual(len(matrix), 57)
        self.assertEqual(hashlib.sha256(b"".join(map(bytes, matrix))).hexdigest(),
                         "ae8d7e1f429f91b1edd3ae70f7ae47ae10570e7ca33b03118612454217851dc7")

    def test_byte_capacity_and_quiet_zone(self):
        for version, size in enumerate((14, 26, 42, 62, 84, 106, 122, 152, 180, 213), 1):
            self.assertEqual(len(qr.encode(b"x" * size)), version * 4 + 17)
        with self.assertRaises(ValueError):
            qr.encode(b"x" * 214)
        rows = qr.render(b"hello").splitlines()
        white = "\x1b[37;47m▀"
        border = white * 29 + "\x1b[0m"
        self.assertEqual(rows[:2], [border] * 2)
        self.assertEqual(rows[-2:], [border] * 2)
        self.assertTrue(rows[2].startswith(white * 4 + "\x1b[30;40m▀"))
        largest = qr.render(b"x" * 213)
        visible = re.sub(r"\x1b\[[0-9;]+m", "", largest)
        self.assertEqual({len(line) for line in visible.splitlines()}, {65})
