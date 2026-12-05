"""Check the committed Play link vectors are an exact regeneration from phone-service ``LinkApi``."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from gen_play_link_vectors import DEST, SCENARIOS


class PlayLinkVectorGenerationTests(unittest.TestCase):
    def test_fixture_is_exact_regeneration(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "play-link-vectors.tsv"
            subprocess.run(
                [sys.executable, str(Path(__file__).with_name("gen_play_link_vectors.py")), "--output", str(output)],
                check=True,
            )
            self.assertEqual(DEST.read_bytes(), output.read_bytes())

    def test_every_action_is_driven(self):
        actions = {op[1].get("action") for ops in SCENARIOS.values() for op in ops
                   if op[0] == "post" and isinstance(op[1], dict)}
        self.assertTrue({"ask", "cancel", "retry", "allow", "deny", "reopen", "forget", "control_check"} <= actions)


if __name__ == "__main__":
    unittest.main()
