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

    def test_long_answers_require_real_mlx_and_two_phones(self) -> None:
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            soak.arguments(["--long-answers"])
        args = soak.arguments(["--real-mlx", "--long-answers", "--mlx-python", "python",
                               "--mlx-model", "model", "--rounds", "10", "--phones", "2"])
        self.assertTrue(args.long_answers)
        self.assertEqual(args.rounds * args.phones, 20)

    def test_long_real_round_requires_overlapping_substantial_answers(self) -> None:
        class Worker:
            def __init__(self) -> None:
                self.alive = True

            def is_alive(self) -> bool:
                return self.alive

            def join(self, _timeout: float) -> None:
                self.alive = False

        class Source:
            def __init__(self, job, size):
                self.job = job
                self.data = b"x" * size
                self.error = False
                self.finish = "stop"
                self.started_at, self.first_text_at, self.finished_at = 1.0, 1.1, 2.0
                self.worker = Worker()

            def close(self) -> None:
                pass

        class Queue:
            active = None

            def waiting_phones(self):
                return ()

        made = []

        def source_type(job, _url, _model, **_options):
            source = Source(job, 512)
            made.append(source)
            return source

        result = soak._real_round(1, 2, {"url": "unused", "id": "model"}, Queue(),
                                  source_type, None, long_answers=True)
        self.assertEqual(result[:3], (2, 0, 0))
        self.assertEqual(result[4:6], ([1.0, 1.0], [512, 512]))
        self.assertEqual(len(result[3]), 2)
        self.assertTrue(all(0 < wait < 0.2 for wait in result[3]))
        self.assertEqual(result[-1], [])
        self.assertTrue(all("24 short numbered sentences" in source.job["question"] for source in made))

        made.clear()
        def short_source(job, _url, _model, **_options):
            source = Source(job, 511)
            made.append(source)
            return source
        result = soak._real_round(1, 2, {"url": "unused", "id": "model"}, Queue(),
                                  short_source, None, long_answers=True)
        self.assertEqual(result[0], 0)
        self.assertEqual(len(result[-1]), 2)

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
