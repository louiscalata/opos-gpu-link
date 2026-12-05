"""Check the committed answer text vectors are an exact regeneration from Python."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from gen_answer_text_vectors import DEST, SENTENCES, digit_ranges


class AnswerTextVectorGenerationTests(unittest.TestCase):
    def test_fixture_is_exact_regeneration(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "answer-text-vectors.tsv"
            subprocess.run(
                [sys.executable, str(Path(__file__).with_name("gen_answer_text_vectors.py")), "--output", str(output)],
                check=True,
            )
            self.assertEqual(DEST.read_bytes(), output.read_bytes())

    def test_every_operation_is_covered(self):
        ops = {line.split("\t", 1)[0] for line in DEST.read_text(encoding="utf-8").splitlines()
               if line and not line.startswith("#")}
        self.assertEqual(ops, {"text_ok", "clean", "valid_request_id", "complete_sentences", "constant", "digit_ranges"})
        self.assertGreater(len(SENTENCES), 50)

    def test_digit_table_is_pythons_backslash_d(self):
        import re
        for first, last in digit_ranges():
            for cp in (first, last):
                self.assertIsNotNone(re.fullmatch(r"\d", chr(cp)))
            self.assertIsNone(re.fullmatch(r"\d", chr(last + 1)))


if __name__ == "__main__":
    unittest.main()
