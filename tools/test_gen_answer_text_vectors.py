"""Check the committed answer text vectors are an exact regeneration from Python."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from gen_answer_text_vectors import DEST, SENTENCES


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
        self.assertEqual(ops, {"text_ok", "clean", "valid_request_id", "complete_sentences", "constant"})
        self.assertGreater(len(SENTENCES), 50)


if __name__ == "__main__":
    unittest.main()
