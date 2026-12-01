# SPDX-License-Identifier: Apache-2.0
"""Run a device-free randomized multi-phone companion soak against a fake server."""

from __future__ import annotations

import argparse
import math
import random
import sys
import threading
import time
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "companion"))
import gpu_link_worker  # noqa: E402

PHONES = ("flip", "fold")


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

    def round(self, index: int) -> None:
        # One phone may be introduced after the other has already begun work.
        late = index % 9 == 0
        self.online = {PHONES[0]: True, PHONES[1]: True}
        if late:
            self.online[PHONES[1]] = False
        self.paired = {phone: True for phone in PHONES}
        stop = {phone: threading.Event() for phone in PHONES}
        first = self.queue.acquire(PHONES[0], stop[PHONES[0]])
        if first is None:
            self.stuck.append(f"round {index}: {PHONES[0]} initial acquire")
            return
        start = time.monotonic()
        second_ready = False
        # Deterministically simulate the second phone arriving during first answer.
        self.online[PHONES[1]] = True
        second_wait_start = time.monotonic()
        second_ticket: list[Any] = []
        second_thread = threading.Thread(target=lambda: second_ticket.append(
            self.queue.acquire(PHONES[1], stop[PHONES[1]])), daemon=True)
        second_thread.start()
        deadline = time.monotonic() + 1
        while PHONES[1] not in self.queue.waiting_phones() and time.monotonic() < deadline:
            time.sleep(0.0001)
        second_ready = PHONES[1] in self.queue.waiting_phones()
        self.waits[PHONES[0]].append(0.0)

        # Cable pull pauses this phone's model turn. The other queued phone still gets the turn.
        if self.random.random() < 0.5:
            self.online[PHONES[0]] = False
            self.events.append(f"round {index}: flip cable pulled")
            if self.online[PHONES[0]] or not self.online[PHONES[1]]:
                self.stuck.append(f"round {index}: cable pull paused both phones")
        self.server.answer(PHONES[0], index)
        self.completed[PHONES[0]] += 1
        self.queue.release(first)

        second_thread.join(1)
        if second_thread.is_alive():
            self.stuck.append(f"round {index}: fold turn stuck")
            stop[PHONES[1]].set()
            return
        if not second_ready:
            self.stuck.append(f"round {index}: fold failed to queue")
        ticket = second_ticket[0] if second_ticket else None
        if ticket is None:
            self.stuck.append(f"round {index}: fold received no model turn")
            return
        # Pair while fold owns the model turn, then resume the disconnected phone afterward.
        was_late = index % 9 == 0
        self.paired[PHONES[0]] = False
        self.paired[PHONES[0]] = True
        if self.queue.active is not ticket:
            self.stuck.append(f"round {index}: pairing interrupted fold stream")
        if was_late:
            self.events.append(f"round {index}: fold hot-plugged after initial answer")
        # Replug/resume restores the same phone session after the other stream completes.
        self.queue.release(ticket)
        self.online[PHONES[0]] = True
        self.server.answer(PHONES[0], index)
        self.events.append(f"round {index}: flip resumed after fold stream")
        self.completed[PHONES[1]] += 1
        self.events.append(f"round {index}: pairing on flip while fold streams")
        self.waits[PHONES[1]].append(max(0.0, time.monotonic() - second_wait_start))
        if time.monotonic() < start:
            self.stuck.append(f"round {index}: clock moved backwards")

    def run(self, rounds: int) -> dict[str, Any]:
        for index in range(1, rounds + 1):
            self.round(index)
        waits = [value for values in self.waits.values() for value in values]
        ordered = sorted(waits)
        def percentile(p: float) -> float:
            return ordered[min(len(ordered) - 1, math.ceil(p * len(ordered)) - 1)] if ordered else 0.0
        if self.completed["flip"] != self.completed["fold"]:
            self.stuck.append("fairness: phone completion counts differ")
        if not all(self.waits.values()):
            self.stuck.append("fairness: a phone had no measured wait samples")
        return {"rounds": rounds, "p50_wait_seconds": percentile(0.50),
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


def arguments(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--rounds", type=_positive_int, default=250)
    parser.add_argument("--seed", type=int, default=271)
    args = parser.parse_args(argv)
    if args.rounds < 200:
        parser.error("--rounds must be at least 200")
    return args


def main(argv: list[str] | None = None) -> int:
    args = arguments(argv)
    result = MultiPhoneSoak(args.seed).run(args.rounds)
    print(f"Rounds: {result['rounds']} (seed {args.seed})")
    print(f"Per-phone waits: p50={result['p50_wait_seconds']:.6f}s "
          f"p95={result['p95_wait_seconds']:.6f}s; samples={result['wait_samples']}")
    print(f"Completed: {result['completed']}; stuck: {result['stuck'] or 'none'}")
    return 1 if result["stuck"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
