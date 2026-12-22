# SPDX-License-Identifier: Apache-2.0
"""Run a device-free randomized multi-phone companion soak against a fake server."""

from __future__ import annotations

import argparse
import json
import math
import random
import sys
import threading
import time
from pathlib import Path
from typing import Any
from collections.abc import Callable


ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "companion"))
import gpu_link_worker  # noqa: E402

PHONES = ("flip", "fold")


def _cable_pull_problem(online, waiting_phone, waiting):
    """Why a pull is stuck, or None when the other phone can still take the turn."""
    if not online[waiting_phone] and all(not up for up in online.values()):
        return "cable pull paused both phones"
    if not online[waiting_phone] or waiting_phone not in waiting:
        return "cable pull stopped the waiting phone"
    return None


class FakeModelServer:
    """Deterministic response source; no network or device access."""

    def __init__(self) -> None:
        self.answers: dict[tuple[str, int], str] = {}

    def answer(self, phone: str, request: int) -> str:
        return self.answers.setdefault((phone, request), f"answer {phone} {request}")


class MultiPhoneSoak:
    """Exercise the real fair turn queue with simulated phone events."""

    def __init__(self, seed: int) -> None:
        self.random = random.Random(seed)
        self.queue = gpu_link_worker.ModelTurnQueue()
        self.server = FakeModelServer()
        self.online = {phone: True for phone in PHONES}
        self.paired = {phone: True for phone in PHONES}
        self.waits: dict[str, list[float]] = {phone: [] for phone in PHONES}
        self.completed = {phone: 0 for phone in PHONES}
        self.stuck: list[str] = []
        self.events: list[str] = []

    def _drop_unpaired(self, phone, stop, ticket):
        """An unpaired phone leaves the queue. Another phone's ticket stays active."""
        if self.paired[phone]:
            return
        if ticket is not None and self.queue.active is ticket:
            self.queue.release(ticket)
            return
        if phone in self.queue.waiting_phones():
            stop.set()

    def _answer(self, phone, index, ticket) -> bool:
        """Count a completion only while this paired phone holds the model turn."""
        if not self.paired[phone] or not self.online[phone] or ticket is None or self.queue.active is not ticket:
            self.stuck.append(f"round {index}: {phone} answered without a model turn")
            return False
        self.server.answer(phone, index)
        self.completed[phone] += 1
        return True

    def _acquire(self, phone, stop):
        """Record only the time blocked inside the turn queue."""
        started = time.monotonic()
        ticket = self.queue.acquire(phone, stop)
        if ticket is not None:
            self.waits[phone].append(max(0.0, time.monotonic() - started))
        return ticket

    def _resume_flip(self, index, stop, pulled) -> bool:
        """Take flip's next turn. Return False when fold never releases the model."""
        if not pulled:
            return True
        if stop.is_set():
            resume = None
        else:
            found: list[Any] = []

            def acquire():
                found.append(self._acquire(PHONES[0], stop))

            # Same one-second bound as fold's acquire; a held ticket must not wait forever.
            worker = threading.Thread(target=acquire, daemon=True)
            worker.start()
            worker.join(1)
            if worker.is_alive():
                self.stuck.append(f"round {index}: flip resume turn stuck")
                stop.set()
                worker.join(1)
                return False
            resume = found[0] if found else None
        if not self._answer(PHONES[0], index, resume):
            self.stuck.append(f"round {index}: flip resumed without a model turn")
        if resume is not None:
            self.queue.release(resume)
        return True

    def _queue_fold(self, index, stop, late):
        """Queue fold after it is plugged in. Hot-plug must not enter the queue early."""
        second_ticket: list[Any] = []

        def acquire_second():
            # Stay out of the queue until this phone is plugged in and paired.
            while not (self.online[PHONES[1]] and self.paired[PHONES[1]]):
                if stop[PHONES[1]].is_set():
                    return
                time.sleep(0.05)
            second_ticket.append(self._acquire(PHONES[1], stop[PHONES[1]]))

        second_thread = threading.Thread(target=acquire_second, daemon=True)
        second_thread.start()
        if late:
            time.sleep(0.05)
            if PHONES[1] in self.queue.waiting_phones() or second_ticket:
                self.stuck.append(f"round {index}: fold queued before hot-plug")
            self.online[PHONES[1]] = True
            self.events.append(f"round {index}: fold hot-plugged after initial answer")
        deadline = time.monotonic() + 1
        while PHONES[1] not in self.queue.waiting_phones() and time.monotonic() < deadline:
            time.sleep(0.0001)
        return second_thread, second_ticket, PHONES[1] in self.queue.waiting_phones()

    def round(self, index: int) -> None:
        # One phone may be introduced after the other has already begun work.
        late = index % 9 == 0
        self.online = {PHONES[0]: True, PHONES[1]: not late}
        self.paired = {phone: True for phone in PHONES}
        stop = {phone: threading.Event() for phone in PHONES}
        first = self._acquire(PHONES[0], stop[PHONES[0]])
        if first is None:
            self.stuck.append(f"round {index}: {PHONES[0]} initial acquire")
            return
        start = time.monotonic()
        second_thread, second_ticket, second_ready = self._queue_fold(index, stop, late)

        # A cable pull drops flip. Fold must still be online and waiting, then it takes the turn.
        pulled = self.random.random() < 0.5
        if pulled:
            self.online[PHONES[0]] = False
            self.events.append(f"round {index}: flip cable pulled")
            problem = _cable_pull_problem(self.online, PHONES[1], self.queue.waiting_phones())
            if problem:
                self.stuck.append(f"round {index}: {problem}")
            self.queue.release(first)
        else:
            self._answer(PHONES[0], index, first)
            self.queue.release(first)

        second_thread.join(1)
        if second_thread.is_alive():
            self.stuck.append(f"round {index}: fold turn stuck")
            stop[PHONES[1]].set()
            return
        if not second_ready:
            self.stuck.append(f"round {index}: fold failed to queue")
        ticket = second_ticket[0] if second_ticket else None
        if ticket is None or self.queue.active is not ticket:
            self.stuck.append(f"round {index}: fold received no model turn")
            return
        # Unpair the idle phone while fold holds the turn. That must not drop fold's ticket.
        self.paired[PHONES[0]] = False
        self._drop_unpaired(PHONES[0], stop[PHONES[0]], first)
        if not self._answer(PHONES[1], index, ticket):
            self.stuck.append(f"round {index}: pairing interrupted fold stream")
        self.events.append(f"round {index}: pairing on flip while fold streams")
        self.queue.release(ticket)
        self.paired[PHONES[0]] = True
        self.online[PHONES[0]] = True
        if not self._resume_flip(index, stop[PHONES[0]], pulled):
            return
        self.events.append(f"round {index}: flip resumed after fold stream")
        if time.monotonic() < start:
            self.stuck.append(f"round {index}: clock moved backwards")

    def run(self, rounds: int) -> dict[str, Any]:
        finished = 0
        for index in range(1, rounds + 1):
            self.round(index)
            if self.queue.active is not None or self.queue.waiting_phones():
                self.stuck.append(f"round {index}: the model turn was not released")
            if self.stuck:
                break  # A held ticket would block the next acquire forever.
            finished = index
        waits = [value for values in self.waits.values() for value in values]
        ordered = sorted(waits)
        def percentile(p: float) -> float:
            return ordered[min(len(ordered) - 1, math.ceil(p * len(ordered)) - 1)] if ordered else 0.0
        if self.completed["flip"] != self.completed["fold"]:
            self.stuck.append("fairness: phone completion counts differ")
        if not all(self.waits.values()):
            self.stuck.append("fairness: a phone had no measured wait samples")
        return {"rounds": finished, "p50_wait_seconds": percentile(0.50),
                "p95_wait_seconds": percentile(0.95), "wait_samples": len(waits),
                "completed": self.completed.copy(), "stuck": self.stuck}


def _positive_int(raw: str) -> int:
    try:
        result = int(raw)
    except ValueError as exc:
        raise argparse.ArgumentTypeError("use a positive integer") from exc
    if result < 1:
        raise argparse.ArgumentTypeError("use a positive integer")
    return result


def _percentile(values: list[float], percentile: float) -> float:
    ordered = sorted(values)
    return ordered[max(0, math.ceil(percentile * len(ordered)) - 1)]


def _wait_for_first_text(source, timeout=20):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline and source.worker.is_alive():
        if source.first_text_at is not None:
            return True
        time.sleep(0.005)
    return source.first_text_at is not None and source.worker.is_alive()


def _real_round(number, phones, lane, queue, source_type, backend, long_answers=False):
    sources = []
    completed = cancels = cable_pulls = 0
    waits, durations, lengths, stuck = [], [], [], []
    try:
        for index in range(phones):
            event = ("answer" if long_answers else
                     "cancel" if index == 0 and number % 10 == 0 else
                     "cable" if index == 1 and number % 12 == 0 else "answer")
            if long_answers:
                question = "Write 24 short numbered sentences about how a computer stores data."
            elif event != "answer":
                question = "Write 100 short numbered sentences, each ending with a period."
            else:
                question = "Reply with one short sentence about a computer."
            job = {"question": question, "partial": "", "lease": f"{number}:{index}"}
            source = source_type(job, lane["url"], lane["id"], scheduler=queue,
                                 phone=f"sim-phone-{index + 1}", backend=backend)
            sources.append((event, source))
        if long_answers and not all(source.worker.is_alive() for _, source in sources):
            stuck.append(f"round {number}: requests did not overlap")
        deadline = time.monotonic() + 60
        for index, (event, source) in enumerate(sources):
            if event == "answer":
                source.worker.join(max(0, deadline - time.monotonic()) if long_answers else 20)
                if (source.worker.is_alive() or source.error or not source.data
                        or long_answers and (len(source.data) < 512 or source.first_text_at is None
                                             or source.finish != "stop")):
                    stuck.append(f"round {number} phone {index + 1}: answer incomplete")
                else:
                    completed += 1
                    lengths.append(len(source.data))
                    if source.finished_at is not None:
                        durations.append(source.finished_at - source.started_at)
            elif _wait_for_first_text(source):
                source.close()
                if source.worker.is_alive():
                    stuck.append(f"round {number} phone {index + 1}: {event} did not stop")
                elif event == "cancel":
                    cancels += 1
                else:
                    cable_pulls += 1
            else:
                stuck.append(f"round {number} phone {index + 1}: {event} missed mid-stream")
            if source.first_text_at is not None:
                waits.append(source.first_text_at - source.started_at)
    finally:
        for _event, source in sources:
            source.close()
    if queue.active is not None or queue.waiting_phones():
        stuck.append(f"round {number}: model turn queue did not drain")
    return completed, cancels, cable_pulls, waits, durations, lengths, stuck


def run_real_mlx_soak(*, mlx_python: str, mlx_model: str, rounds: int, phones: int,
                      long_answers: bool = False, emit: Callable[[str], None] = print) -> dict[str, Any]:
    """Exercise the owned MLX runtime and shared turn queue with simulated phone identities."""
    import os
    import sys
    import tempfile
    from pathlib import Path
    from unittest.mock import patch

    companion = Path(__file__).resolve().parents[1] / "companion"
    sys.path.insert(0, str(companion))
    import gpu_link_autosetup as setup
    from gpu_link_backend import MLX
    from gpu_link_worker import ModelTurnQueue, ServerSource

    class TimedQueue(ModelTurnQueue):
        def __init__(self):
            super().__init__()
            self.waits: list[float] = []

        def acquire(self, phone, stop):
            started = time.monotonic()
            ticket = super().acquire(phone, stop)
            if ticket is not None:
                self.waits.append(time.monotonic() - started)
            return ticket

    class TimedSource(ServerSource):
        def __init__(self, *args, **kwargs):
            self.started_at = time.monotonic()
            self.first_text_at = self.finished_at = None
            super().__init__(*args, **kwargs)

        def _run(self):
            try:
                super()._run()
            finally:
                self.finished_at = time.monotonic()

        def _event(self, value):
            if self.first_text_at is None and any(choice.get("delta", {}).get("content")
                                                  for choice in value.get("choices", [])):
                self.first_text_at = time.monotonic()
            return super()._event(value)

    selected_port = setup.choose_port(start=38400)
    scratch = tempfile.TemporaryDirectory(prefix="gpu-link-mlx-soak-")
    started = time.monotonic()
    runtime = None
    queue = TimedQueue()
    first_text_waits: list[float] = []
    completion_waits: list[float] = []
    answer_lengths: list[int] = []
    stuck: list[str] = []
    completed = cancels = cable_pulls = rounds_completed = number = 0
    try:
        args = setup.arguments(["--backend", "mlx", "--mlx-python", mlx_python,
                                "--mlx-model", mlx_model, "--port", str(selected_port),
                                "--data-dir", scratch.name, "--log-dir", scratch.name,
                                "--no-phone", "--offline", "--no-download"])
        runtime = setup.start_runtime(args, setup.plan(args))
        lane = runtime.lanes[0]
        if not MLX.ready(runtime.servers[0], timeout=5):
            raise RuntimeError("owned MLX runtime lost readiness before soak")
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0", "OPOS_GPU_LINK_SYSTEM_PROMPT": "0"}):
            for number in range(1, rounds + 1):
                done, cancelled, pulled, waits, durations, lengths, failures = _real_round(
                    number, phones, lane, queue, TimedSource, MLX, long_answers)
                completed += done
                cancels += cancelled
                cable_pulls += pulled
                first_text_waits.extend(waits)
                completion_waits.extend(durations)
                answer_lengths.extend(lengths)
                stuck.extend(failures)
                if number % 10 == 0:
                    emit(f"Real MLX soak: {number}/{rounds} rounds")
                if stuck:
                    break
                rounds_completed = number
    finally:
        try:
            if runtime is not None:
                runtime.stop()
        finally:
            scratch.cleanup()
    return {"backend": "mlx", "long_answers": long_answers,
            "rounds_requested": rounds, "rounds_completed": rounds_completed,
            "requests": number * phones,
            "phones": phones, "answers_completed": completed, "cancels": cancels,
            "cable_pulls": cable_pulls, "stuck_states": stuck,
            "wait_samples": len(first_text_waits),
            "wait_p50_s": round(_percentile(first_text_waits, 0.50), 3) if first_text_waits else None,
            "wait_p95_s": round(_percentile(first_text_waits, 0.95), 3) if first_text_waits else None,
            "completion_p50_s": round(_percentile(completion_waits, 0.50), 3) if completion_waits else None,
            "completion_p95_s": round(_percentile(completion_waits, 0.95), 3) if completion_waits else None,
            "min_answer_bytes": min(answer_lengths) if answer_lengths else None,
            "queue_wait_p50_s": round(_percentile(queue.waits, 0.50), 3) if queue.waits else None,
            "queue_wait_p95_s": round(_percentile(queue.waits, 0.95), 3) if queue.waits else None,
            "elapsed_s": round(time.monotonic() - started, 2),
            "server_stopped": all(server.process.poll() is not None for server in runtime.servers)}


def arguments(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n", 1)[0])
    parser.add_argument("--rounds", type=_positive_int, default=None,
                        help="simulated rounds (default 250, minimum 200); with --real-mlx, real rounds (default 50)")
    parser.add_argument("--seed", type=int, default=271)
    parser.add_argument("--real-mlx", action="store_true", help="run owned MLX with simulated phones")
    parser.add_argument("--long-answers", action="store_true", help="complete long answers from both simulated phones")
    parser.add_argument("--mlx-python", help="existing local MLX venv Python")
    parser.add_argument("--mlx-model", help="existing local MLX model directory")
    parser.add_argument("--phones", type=_positive_int, default=2)
    args = parser.parse_args(argv)
    if args.real_mlx:
        if not args.mlx_python or not args.mlx_model or args.phones != 2:
            parser.error("--real-mlx requires --mlx-python, --mlx-model and --phones 2")
        if args.rounds is None:
            args.rounds = 50
    else:
        if args.mlx_python or args.mlx_model or args.long_answers:
            parser.error("MLX options require --real-mlx")
        if args.rounds is None:
            args.rounds = 250
        if args.rounds < 200:
            parser.error("--rounds must be at least 200")
    return args


def main(argv: list[str] | None = None) -> int:
    args = arguments(argv)
    if args.real_mlx:
        stats = run_real_mlx_soak(mlx_python=args.mlx_python, mlx_model=args.mlx_model,
                                  rounds=args.rounds, phones=args.phones, long_answers=args.long_answers)
        print("REAL_MLX_SOAK=" + json.dumps(stats, sort_keys=True))
        return 0 if not stats["stuck_states"] and stats["rounds_completed"] == args.rounds else 1
    result = MultiPhoneSoak(args.seed).run(args.rounds)
    print(f"Rounds: {result['rounds']} (seed {args.seed})")
    print(f"Per-phone waits: p50={result['p50_wait_seconds']:.6f}s "
          f"p95={result['p95_wait_seconds']:.6f}s; samples={result['wait_samples']}")
    print(f"Completed: {result['completed']}; stuck: {result['stuck'] or 'none'}")
    return 1 if result["stuck"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
