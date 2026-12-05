"""Check the committed answer store vectors are an exact regeneration from the Python store."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from gen_answer_store_vectors import DEST, SCENARIOS


class AnswerStoreVectorGenerationTests(unittest.TestCase):
    def test_fixture_is_exact_regeneration(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "answer-store-vectors.tsv"
            subprocess.run(
                [sys.executable, str(Path(__file__).with_name("gen_answer_store_vectors.py")), "--output", str(output)],
                check=True,
            )
            self.assertEqual(DEST.read_bytes(), output.read_bytes())

    def test_every_public_operation_is_driven(self):
        driven = {op[0] for ops in SCENARIOS.values() for op in ops}
        self.assertEqual(driven, {"ask", "get", "current", "latest", "snapshot", "has_request_id", "begin", "append",
                                  "pause", "cancel", "fail", "note", "rev", "fail_write"})


if __name__ == "__main__":
    unittest.main()
