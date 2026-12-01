# SPDX-License-Identifier: Apache-2.0
"""Fast, device-free checks for the multi-phone GPU Link soak."""

from __future__ import annotations

import contextlib
import importlib.util
import io
import os
import socket
import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch


SPEC = importlib.util.spec_from_file_location("gpu_link_soak", Path(__file__).with_name("gpu-link-soak.py"))
assert SPEC is not None and SPEC.loader is not None
soak = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(soak)


class SoakTests(unittest.TestCase):
    def test_defaults_run_at_least_two_hundred_deterministic_rounds(self) -> None:
        args = soak.arguments([])
        self.assertGreaterEqual(args.rounds, 200)
        self.assertEqual(args.seed, 271)

    def test_rounds_below_two_hundred_are_rejected(self) -> None:
        for argv in (["--rounds", "199"], ["--rounds", "0"]):
            with self.subTest(argv=argv), contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit):
                    soak.arguments(argv)

    def test_seeded_two_phone_scenarios_complete_fairly_without_stuck_state(self) -> None:
        first = soak.MultiPhoneSoak(seed=271).run(250)
        second = soak.MultiPhoneSoak(seed=271).run(250)
        self.assertEqual(first["completed"], {"flip": 250, "fold": 250})
        self.assertEqual(first["stuck"], [])
        self.assertEqual(first["stuck"], second["stuck"])
        self.assertGreaterEqual(first["wait_samples"], 500)
        self.assertGreaterEqual(first["p95_wait_seconds"], first["p50_wait_seconds"])

    def test_no_socket_port_or_device_process_access(self) -> None:
        # No socket means no bind or connection to any reserved demo port.
        forbidden = AssertionError("simulator must not access sockets or device commands")
        output = io.StringIO()
        with (patch.object(socket, "socket", side_effect=forbidden),
              patch.object(subprocess, "Popen", side_effect=forbidden),
              patch.object(subprocess, "run", side_effect=forbidden),
              patch.object(os, "system", side_effect=forbidden),
              contextlib.redirect_stdout(output)):
            self.assertEqual(soak.main(["--rounds", "200", "--seed", "2"]), 0)
        self.assertIn("Completed", output.getvalue())


if __name__ == "__main__":
    unittest.main()
