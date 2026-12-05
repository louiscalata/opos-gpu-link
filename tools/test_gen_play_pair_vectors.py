"""Check the committed Play pairing vectors are an exact regeneration and cover every operation."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from gen_play_pair_vectors import DEST


class PlayPairVectorGenerationTests(unittest.TestCase):
    def test_fixture_is_exact_regeneration(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "play-pair-vectors.tsv"
            subprocess.run(
                [sys.executable, str(Path(__file__).with_name("gen_play_pair_vectors.py")), "--output", str(output)],
                check=True,
            )
            self.assertEqual(DEST.read_bytes(), output.read_bytes())

    def test_fixture_covers_every_operation_and_the_required_cases(self):
        rows = [line.split("\t") for line in DEST.read_text(encoding="utf-8").splitlines() if not line.startswith("#")]
        operations = {row[0] for row in rows}
        self.assertEqual(operations, {"frame", "cert_fingerprint", "check_label", "commitment", "verify_commitment",
                                      "code_hash", "display_code", "confirm_tag", "verify_confirm_tag"})
        codes = [row[-1].removeprefix("out=") for row in rows if row[0] == "display_code" and "out=" in row[-1]]
        self.assertTrue(any(code.startswith("0") for code in codes))
        highs = [row[1] for row in rows if row[0] == "display_code" and "out=" in row[-1]]
        self.assertTrue(any(int(value.removeprefix("h=")[:2], 16) >= 0x80 for value in highs))
        steps = {field.removeprefix("step=") for row in rows if row[0] == "confirm_tag" for field in row
                 if field.startswith("step=")}
        self.assertLessEqual({"phone-approved", "phone-declined", "companion-confirm", "phone-confirm",
                              "companion-saved", "phone-ready"}, steps)
        errors = {row[-1] for row in rows if row[-1].startswith("error=")}
        self.assertLessEqual({"error=label", "error=key", "error=nc", "error=np", "error=cert_fp", "error=request_id",
                              "error=c", "error=tag", "error=h", "error=step", "error=certificate"}, errors)


if __name__ == "__main__":
    unittest.main()
