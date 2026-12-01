# SPDX-License-Identifier: Apache-2.0
"""Simulate four-lane GPU Link soak pacing without accessing a device or companion."""

from __future__ import annotations

import argparse
import json
import math
import time
from collections.abc import Callable
from typing import Any


PANES = ("gpu", "g1", "g2", "g3")  # phone-service/src/opos/ai_answers.py


class SimulatedPhoneService:
    """Stand in for the phone service's POST /api/ai ask and snapshot shape."""

    def __init__(self) -> None:
        self.requests: list[dict[str, Any]] = []

    def post(self, data: dict[str, Any]) -> tuple[int, dict[str, Any]]:
        if (data.get("action") != "ask" or data.get("panes") != list(PANES)
                or not isinstance(data.get("question"), str) or not data["question"].strip()):
            return 400, {"error": "invalid simulated ask"}
        self.requests.append(data.copy())
        def answer(pane):
            return {"pane": pane, "question": data["question"], "state": "done"}
        return 200, {
            "gpu": {"answer": answer("gpu")},
            "models": [{"pane": pane, "answer": answer(pane)} for pane in PANES[1:]],
        }


def _all_done(snapshot: dict[str, Any]) -> bool:
    answers = {"gpu": snapshot.get("gpu", {}).get("answer")}
    answers.update({item.get("pane"): item.get("answer") for item in snapshot.get("models", [])})
    return all(isinstance(answers.get(pane), dict)
               and answers[pane].get("state") == "done" for pane in PANES)


def validate_schedule(duration: float, gap: float, cooldown: float, cooldown_every: int) -> None:
    if any(not math.isfinite(value) or value <= 0 for value in (duration, gap, cooldown)):
        raise ValueError("duration, gap and cooldown must be finite positive seconds")
    if cooldown < gap:
        raise ValueError("cooldown must be at least as long as gap")
    if cooldown_every < 1:
        raise ValueError("cooldown-every must be a positive question count")


def run_soak(*, duration: float, gap: float, cooldown: float, cooldown_every: int,
             service: SimulatedPhoneService, clock: Callable[[], float] = time.monotonic,
             sleep: Callable[[float], None] = time.sleep,
             emit: Callable[[str], None] = print) -> dict[str, float | int]:
    """Ask four fake lanes, then wait after each answer until the duration ends."""
    validate_schedule(duration, gap, cooldown, cooldown_every)
    started = clock()
    deadline = started + duration
    questions = 0
    full_cooldowns = 0
    while clock() < deadline:
        question = f"Simulated GPU Link check {questions + 1}."
        status, snapshot = service.post({"action": "ask", "question": question, "panes": list(PANES)})
        if status != 200 or not _all_done(snapshot):
            raise RuntimeError(f"simulated four-lane ask failed at question {questions + 1}")
        questions += 1
        emit(f"Question {questions}: 4/4 simulated Done")

        cooling = questions % cooldown_every == 0
        pause = cooldown if cooling else gap
        remaining = deadline - clock()
        if remaining <= 0:
            break
        waited = min(pause, remaining)
        sleep(waited)
        if cooling and waited == pause:
            full_cooldowns += 1
    return {"questions": questions, "full_cooldowns": full_cooldowns,
            "elapsed_seconds": clock() - started}


def _positive_seconds(raw: str) -> float:
    try:
        value = float(raw)
    except ValueError as exc:
        raise argparse.ArgumentTypeError("use a number of seconds") from exc
    if not math.isfinite(value) or value <= 0:
        raise argparse.ArgumentTypeError("use finite positive seconds")
    return value


def _positive_count(raw: str) -> int:
    try:
        value = int(raw)
    except ValueError as exc:
        raise argparse.ArgumentTypeError("use a positive question count") from exc
    if value < 1:
        raise argparse.ArgumentTypeError("use a positive question count")
    return value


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


def _real_round(number, phones, lane, queue, source_type, backend):
    sources = []
    completed = cancels = cable_pulls = 0
    waits, stuck = [], []
    try:
        for index in range(phones):
            event = ("cancel" if index == 0 and number % 10 == 0 else
                     "cable" if index == 1 and number % 12 == 0 else "answer")
            question = ("Write 100 short numbered sentences, each ending with a period."
                        if event != "answer" else "Reply with one short sentence about a computer.")
            job = {"question": question, "partial": "", "lease": f"{number}:{index}"}
            source = source_type(job, lane["url"], lane["id"], scheduler=queue,
                                 phone=f"sim-phone-{index + 1}", backend=backend)
            sources.append((event, source))
        for index, (event, source) in enumerate(sources):
            if event == "answer":
                source.worker.join(20)
                if source.worker.is_alive() or source.error or not source.data:
                    stuck.append(f"round {number} phone {index + 1}: answer incomplete")
                else:
                    completed += 1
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
    return completed, cancels, cable_pulls, waits, stuck


def run_real_mlx_soak(*, mlx_python: str, mlx_model: str, rounds: int, phones: int,
                      emit: Callable[[str], None] = print) -> dict[str, Any]:
    """Exercise the owned MLX runtime and shared turn queue with simulated phone identities."""
    import os
    import sys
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
            self.first_text_at = None
            super().__init__(*args, **kwargs)

        def _event(self, value):
            if self.first_text_at is None and any(choice.get("delta", {}).get("content")
                                                  for choice in value.get("choices", [])):
                self.first_text_at = time.monotonic()
            return super()._event(value)

    selected_port = setup.choose_port(start=38400)
    args = setup.arguments(["--backend", "mlx", "--mlx-python", mlx_python,
                            "--mlx-model", mlx_model, "--port", str(selected_port),
                            "--no-phone", "--offline", "--no-download"])
    started = time.monotonic()
    runtime = setup.start_runtime(args, setup.plan(args))
    queue = TimedQueue()
    first_text_waits: list[float] = []
    stuck: list[str] = []
    completed = cancels = cable_pulls = 0
    try:
        lane = runtime.lanes[0]
        if not MLX.ready(runtime.servers[0], timeout=5):
            raise RuntimeError("owned MLX runtime lost readiness before soak")
        with patch.dict(os.environ, {"OPOS_GPU_LINK_GUARD": "0", "OPOS_GPU_LINK_SYSTEM_PROMPT": "0"}):
            for number in range(1, rounds + 1):
                done, cancelled, pulled, waits, failures = _real_round(number, phones, lane, queue,
                                                                       TimedSource, MLX)
                completed += done
                cancels += cancelled
                cable_pulls += pulled
                first_text_waits.extend(waits)
                stuck.extend(failures)
                if number % 10 == 0:
                    emit(f"Real MLX soak: {number}/{rounds} rounds")
                if stuck:
                    break
    finally:
        runtime.stop()
    return {"backend": "mlx", "rounds_requested": rounds, "rounds_completed": number,
            "phones": phones, "answers_completed": completed, "cancels": cancels,
            "cable_pulls": cable_pulls, "stuck_states": stuck,
            "wait_samples": len(first_text_waits),
            "wait_p50_s": round(_percentile(first_text_waits, 0.50), 3) if first_text_waits else None,
            "wait_p95_s": round(_percentile(first_text_waits, 0.95), 3) if first_text_waits else None,
            "queue_wait_p50_s": round(_percentile(queue.waits, 0.50), 3) if queue.waits else None,
            "queue_wait_p95_s": round(_percentile(queue.waits, 0.95), 3) if queue.waits else None,
            "elapsed_s": round(time.monotonic() - started, 2),
            "server_stopped": all(server.process.poll() is not None for server in runtime.servers)}


def arguments(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n", 1)[0])
    parser.add_argument("--duration", type=_positive_seconds, default=300.0,
                        help="total simulated run time in seconds (default: 300)")
    parser.add_argument("--gap", type=_positive_seconds, default=30.0,
                        help="seconds after a question that is not a cool-down (default: 30; replaced by --cooldown, not added to it)")
    parser.add_argument("--cooldown", type=_positive_seconds, default=120.0,
                        help="longer pause in seconds (default: 120)")
    parser.add_argument("--cooldown-every", type=_positive_count, default=2,
                        help="take a cooldown after this many questions (default: 2)")
    parser.add_argument("--real-mlx", action="store_true", help="run owned MLX with simulated phones")
    parser.add_argument("--mlx-python", help="existing local MLX venv Python")
    parser.add_argument("--mlx-model", help="existing local MLX model directory")
    parser.add_argument("--rounds", type=_positive_count, default=50)
    parser.add_argument("--phones", type=_positive_count, default=2)
    args = parser.parse_args(argv)
    if args.cooldown < args.gap:
        parser.error("--cooldown must be at least --gap")
    if args.real_mlx and (not args.mlx_python or not args.mlx_model or args.phones != 2):
        parser.error("--real-mlx requires --mlx-python, --mlx-model and --phones 2")
    if not args.real_mlx and (args.mlx_python or args.mlx_model):
        parser.error("MLX paths require --real-mlx")
    return args


def main(argv: list[str] | None = None) -> int:
    args = arguments(argv)
    if args.real_mlx:
        stats = run_real_mlx_soak(mlx_python=args.mlx_python, mlx_model=args.mlx_model,
                                  rounds=args.rounds, phones=args.phones)
        print("REAL_MLX_SOAK=" + json.dumps(stats, sort_keys=True))
        return 0 if not stats["stuck_states"] and stats["rounds_completed"] == args.rounds else 1
    print("Simulated phone-service /api/ai: four fake lanes; no device connection.")
    stats = run_soak(duration=args.duration, gap=args.gap, cooldown=args.cooldown,
                     cooldown_every=args.cooldown_every, service=SimulatedPhoneService())
    questions = stats["questions"]
    cooldowns = stats["full_cooldowns"]
    question_word = "question" if questions == 1 else "questions"
    cooldown_word = "cool-down gap" if cooldowns == 1 else "cool-down gaps"
    print(f"Completed {questions} simulated {question_word} with "
          f"{cooldowns} full {cooldown_word} in {stats['elapsed_seconds']:.1f}s.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
