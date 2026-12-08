"""Standalone Jev checks and a CLI for evaluating saved questions and answers."""

import argparse
import http.client
import io
import json
import os
import socket
import ssl
import stat
import threading
import time
from concurrent.futures import Future
from dataclasses import dataclass
from datetime import date
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, HTTPSHandler, Request, build_opener

MODEL = "jev-1.14.0"
ENDPOINT = "https://api.typesafe.ai/v1/systemone"
CALL_SECONDS = 10
MAX_RESOLVER_THREADS = 4
MAX_RESPONSE_BYTES = 64 * 1024
REPETITIVE_THRESHOLD = 0.5


@dataclass(frozen=True)
class Unchecked:
    reason: str


@dataclass(frozen=True)
class Checked:
    answers: dict


@dataclass(frozen=True, repr=False)
class _Key:
    value: str

    def __repr__(self):
        return "JevKey(<masked>)"


def load_key():
    """Return a masked key or an unchecked result when no usable key is configured."""
    try:
        value = os.environ.get("OPOS_JEV_KEY")
        if value is None:
            path = Path.home() / ".config" / "opos-gpu-link" / "jev-key"
            flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_NONBLOCK", 0)
            with os.fdopen(os.open(path, flags), encoding="utf-8") as file:
                mode = os.fstat(file.fileno()).st_mode
                if not stat.S_ISREG(mode) or stat.S_IMODE(mode) != 0o600:
                    return Unchecked("nokey")
                value = file.read()
        value = value.strip()
        if value and value.isascii() and value.isprintable() and " " not in value:
            return _Key(value)
    except (OSError, RuntimeError, UnicodeError):
        pass
    return Unchecked("nokey")


def pre_questions():
    return {
        "p_loop_risk": {
            "type": "noul",
            "instructions": (
                "Does `question` ask for long, list-like or patterned output (enumerate many items, count, "
                "repeat a phrase, continue a sequence, write a long story) where a small local model is likely "
                "to repeat itself or never stop?"
            ),
            "criteria": {
                "true": "Repetition or a runaway answer is likely.",
                "false": "A short, bounded answer is expected.",
            },
        },
        "p_plan": {
            "type": "choice",
            "instructions": "How much working-through does a careful model need to answer `question` correctly?",
            "criteria": {
                "direct": "A single lookup, definition, rewrite or short explanation; the answer follows directly.",
                "reason": (
                    "Several dependent steps, exact arithmetic, dates, ordering rules or edge cases that are easy "
                    "to get wrong without working through them."
                ),
            },
        },
    }


def post_questions():
    return {
        "a_correct": {
            "type": "noul",
            "instructions": (
                "Does `answer` correctly and completely answer `question`, with no factual or reasoning error "
                "and respecting every stated constraint (language, length, format)?"
            ),
            "criteria": {
                "true": "Correct and complete.",
                "false": "Wrong, incomplete, or ignores a constraint.",
            },
        },
        "a_repetitive": {
            "type": "noul",
            "instructions": (
                "Does `answer` repeat the same sentence, list item or idea in different words, or keep going "
                "without adding new information?"
            ),
            "criteria": {"true": "It loops or pads.", "false": "Each part adds something."},
        },
    }


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _time_left(deadline):
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        raise TimeoutError
    return remaining


_resolver_lock = threading.Lock()
_resolver_lookups = {}
_resolver_threads = []


def _run_lookup(address, lookup):
    try:
        addresses, error = socket.getaddrinfo(*address, 0, socket.SOCK_STREAM), None
    except Exception as failure:
        addresses, error = None, failure
    with _resolver_lock:
        del _resolver_lookups[address]
    if error is None:
        lookup.set_result(addresses)
    else:
        lookup.set_exception(error)


def _resolve_addresses(address, deadline):
    """Share an in-flight lookup for each host and port."""
    if not _resolver_lock.acquire(timeout=_time_left(deadline)):
        raise TimeoutError
    try:
        _time_left(deadline)
        lookup = _resolver_lookups.get(address)
        if lookup is None:
            # System DNS has no per-lookup timeout, so a stuck worker keeps its slot until it exits.
            _resolver_threads[:] = [worker for worker in _resolver_threads if worker.is_alive()]
            if len(_resolver_threads) >= MAX_RESOLVER_THREADS:
                raise TimeoutError("Jev resolver is busy")
            lookup = Future()
            worker = threading.Thread(target=_run_lookup, args=(address, lookup), daemon=True)
            worker.start()
            _resolver_lookups[address] = lookup
            _resolver_threads.append(worker)
    finally:
        _resolver_lock.release()
    return lookup.result(timeout=_time_left(deadline))


class _DeadlineReader(io.RawIOBase):
    """Keep buffered HTTP parsing within the deadline on each raw read."""

    def __init__(self, sock, deadline):
        self.sock = sock
        self.deadline = deadline
        self.stream = sock.makefile("rb", buffering=0)

    def makefile(self, mode):
        return io.BufferedReader(self)

    def readable(self):
        return True

    def readinto(self, buffer):
        self.sock.settimeout(_time_left(self.deadline))
        count = self.stream.readinto(buffer)
        _time_left(self.deadline)
        return count

    def close(self):
        self.stream.close()
        super().close()


class _DeadlineHTTPSConnection(http.client.HTTPSConnection):
    def __init__(self, host, *, deadline, **kwargs):
        super().__init__(host, **kwargs)
        self.deadline = deadline
        self._create_connection = self._connect_socket
        self.response_class = lambda sock, **kw: http.client.HTTPResponse(_DeadlineReader(sock, deadline), **kw)

    def _connect_socket(self, address, _timeout, source_address):
        addresses = _resolve_addresses(address, self.deadline)
        last_error = OSError("No addresses for Jev")
        for family, kind, protocol, _, target in addresses:
            sock = None
            try:
                remaining = _time_left(self.deadline)
                sock = socket.socket(family, kind, protocol)
                sock.settimeout(remaining)
                if source_address:
                    sock.bind(source_address)
                sock.connect(target)
                sock.settimeout(_time_left(self.deadline))
                return sock
            except OSError as error:
                last_error = error
                if sock is not None:
                    sock.close()
        _time_left(self.deadline)
        raise last_error

    def _tunnel(self):
        super()._tunnel()
        self.sock.settimeout(_time_left(self.deadline))

    def connect(self):
        super().connect()
        self.sock.settimeout(_time_left(self.deadline))

    def send(self, data):
        if self.sock is not None:
            self.sock.settimeout(_time_left(self.deadline))
        super().send(data)


class _DeadlineHTTPSHandler(HTTPSHandler):
    def __init__(self, deadline):
        super().__init__(context=ssl.create_default_context())
        self.deadline = deadline

    def https_open(self, request):
        return self.do_open(_DeadlineHTTPSConnection, request, deadline=self.deadline, context=self._context)


def _urllib_transport(request, deadline):
    opener = build_opener(_NoRedirect, _DeadlineHTTPSHandler(deadline))
    try:
        with opener.open(request, timeout=_time_left(deadline)) as response:
            body = response.read(MAX_RESPONSE_BYTES + 1)
            return response.status, body
    except HTTPError as error:
        error.close()
        return error.code, b""


def _is_probability(value):
    return type(value) in (int, float) and 0 <= value <= 1


def _answer_value(question, answer):
    kind = question["type"]
    if answer["type"] != kind:
        raise ValueError("Incorrect Jev answer type")
    if kind == "noul" and _is_probability(answer["noul"]):
        return {"noul": answer["noul"]}
    if kind == "choice" and answer["choice"] in question["criteria"]:
        value = {"choice": answer["choice"]}
        probabilities = answer.get("probabilities")
        if probabilities is not None:
            if not isinstance(probabilities, dict) or not all(
                label in question["criteria"] and _is_probability(probability)
                for label, probability in probabilities.items()
            ):
                raise ValueError("Invalid Jev choice probabilities")
            value["probabilities"] = probabilities
        return value
    raise ValueError("Invalid Jev answer")


def _decode(body, questions):
    if len(body) > MAX_RESPONSE_BYTES:
        return Unchecked("error")
    response = json.loads(body)
    answers = response["answers"]
    if response["model"] != MODEL or not isinstance(answers, dict) or answers.keys() != questions.keys():
        return Unchecked("error")
    return Checked({name: _answer_value(question, answers[name]) for name, question in questions.items()})


def _exchange(request, questions, transport, deadline, stop):
    for attempt in range(2):
        if stop is not None and stop.is_set():
            return Unchecked("stopped")
        remaining = _time_left(deadline)
        if transport is None:
            status, body = _urllib_transport(request, deadline)
        else:
            status, body = transport(request, remaining)
        if stop is not None and stop.is_set():
            return Unchecked("stopped")
        if time.monotonic() >= deadline:
            return Unchecked("slow")
        if status == 200:
            return _decode(body, questions)
        if attempt or status not in (429, 529):
            break
    return Unchecked("error")


def call(state, questions, transport=None, timeout=CALL_SECONDS, stop=None):
    """Check one batch. A transport accepts (urllib Request, seconds) and returns (status, body)."""
    try:
        if stop is not None and stop.is_set():
            return Unchecked("stopped")
        deadline = time.monotonic() + min(timeout, CALL_SECONDS)
        key = load_key()
        if isinstance(key, Unchecked):
            return key
        body = json.dumps({"model": MODEL, "state": state, "questions": questions}, allow_nan=False).encode()
        request = Request(ENDPOINT, data=body, headers={
            "Authorization": f"Bearer {key.value}", "Content-Type": "application/json",
        })
        return _exchange(request, questions, transport, deadline, stop)
    except Exception as error:
        if stop is not None and stop.is_set():
            return Unchecked("stopped")
        url_error = isinstance(error, URLError) and not isinstance(error, HTTPError)
        if url_error:
            error = error.reason
        if isinstance(error, TimeoutError):
            return Unchecked("slow")
        if isinstance(error, (HTTPError, ssl.SSLError)):
            return Unchecked("error")
        if url_error or isinstance(error, OSError):
            return Unchecked("offline")
        return Unchecked("error")


@dataclass(frozen=True)
class Plan:
    max_tokens: int
    safe: bool


def plan_from_pre(result):
    if isinstance(result, Unchecked):
        return result
    max_tokens = 1024 if result.answers["p_plan"]["choice"] == "direct" else 4096
    return Plan(max_tokens, result.answers["p_loop_risk"]["noul"] >= 0.5)


def score_post(p_correct, p_repetitive):
    return p_correct - (1 if p_repetitive >= REPETITIVE_THRESHOLD else 0)


def is_flagged(p_correct, p_repetitive):
    return p_correct < 0.3 or p_repetitive >= REPETITIVE_THRESHOLD


def choose(original, revision):
    """Choose between checked post results. An unchecked revision keeps the original."""
    if isinstance(revision, Unchecked):
        return original
    if isinstance(original, Unchecked):
        return revision
    original_score = score_post(*_post_probabilities(original))
    revision_score = score_post(*_post_probabilities(revision))
    return revision if revision_score > original_score else original


def _post_probabilities(result):
    return result.answers["a_correct"]["noul"], result.answers["a_repetitive"]["noul"]


class Budget:
    """Track time spent in Jev checks, including retries, across one answer."""

    def __init__(self, seconds=45, clock=time.monotonic):
        self.remaining = seconds
        self._clock = clock

    def call(self, state, questions, transport=None, timeout=CALL_SECONDS, stop=None):
        started = self._clock()
        try:
            if stop is not None and stop.is_set():
                return Unchecked("stopped")
            if self.remaining <= 0:
                return Unchecked("slow")
            return call(state, questions, transport, min(timeout, self.remaining), stop)
        finally:
            self.remaining = max(0, self.remaining - (self._clock() - started))


def _print_check(phase, result, elapsed):
    if isinstance(result, Unchecked):
        print(f"{phase}: unchecked ({result.reason}) in {elapsed:.3f} s")
        return
    print(f"{phase}: {json.dumps(result.answers)} in {elapsed:.3f} s")
    if phase == "pre":
        plan = plan_from_pre(result)
        print(f"decision: {plan.max_tokens} tokens, safe sampling {'on' if plan.safe else 'off'}")
        return
    correct, repetitive = _post_probabilities(result)
    if repetitive >= REPETITIVE_THRESHOLD:
        decision = "retry once for repetition"
    elif is_flagged(correct, repetitive):
        decision = "warn that the answer may be wrong"
    else:
        decision = "keep the answer"
    print(f"decision: {decision} (score {score_post(correct, repetitive):.3f})")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--question", type=Path, required=True, help="UTF-8 question file")
    parser.add_argument("--answer", type=Path, help="UTF-8 answer file")
    args = parser.parse_args(argv)
    try:
        question = args.question.read_text(encoding="utf-8")
        answer = args.answer.read_text(encoding="utf-8") if args.answer is not None else None
    except (OSError, UnicodeError):
        parser.error("could not read the question or answer as UTF-8")

    budget = Budget()
    started = time.monotonic()
    pre = budget.call({"question": question, "today": date.today().isoformat()}, pre_questions())
    _print_check("pre", pre, time.monotonic() - started)
    if answer is not None and isinstance(pre, Checked):
        started = time.monotonic()
        post = budget.call({"question": question, "answer": answer, "model": "unknown"}, post_questions())
        _print_check("post", post, time.monotonic() - started)


if __name__ == "__main__":
    main()
