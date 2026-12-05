"""Check the committed Java vectors can be regenerated from Python protocol code."""

from __future__ import annotations

import inspect
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from gen_link_proto_vectors import DEST
from opos import gpu_link_proto as proto


class LinkProtoVectorGenerationTests(unittest.TestCase):
    def test_fixture_is_exact_regeneration_and_covers_public_functions(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "link-proto-vectors.json"
            subprocess.run(
                [sys.executable, str(Path(__file__).with_name("gen_link_proto_vectors.py")), "--output", str(output)],
                check=True,
            )
            self.assertEqual(DEST.read_bytes(), output.read_bytes())
        fixture = json.loads(DEST.read_text(encoding="utf-8"))
        public = {name for name, value in vars(proto).items()
                  if not name.startswith("_") and inspect.isfunction(value) and value.__module__ == proto.__name__}
        constants = {name for name, value in vars(proto).items()
                     if name.isupper() and not name.startswith("_") and isinstance(value, (bytes, int, str, tuple))}
        self.assertEqual(set(fixture) - {"constants"}, public)
        self.assertEqual(set(fixture["constants"]), constants)
        for name, cases in fixture.items():
            if name == "constants":
                continue
            with self.subTest(function=name):
                self.assertGreater(len(cases), 0)
                self.assertTrue(all("input" in case for case in cases))
                self.assertTrue(all(("output" in case) ^ ("error_code" in case) for case in cases))


if __name__ == "__main__":
    unittest.main()
