#!/usr/bin/env python3
"""Regenerate Android's answer store vectors by driving phone-service ``opos.ai_answers.AnswerStore``.

Each scenario runs against a fresh store in a temporary directory, with a fixed clock
(1,800,000,000 s plus 1.25 s per step) and answer IDs 000000000001, 000000000002, and so on.
Strings are UTF-16BE hex; appended data is raw bytes hex; floats are their IEEE 754 bits in hex,
so Java and Python never have to agree on decimal formatting. ``fail_write`` makes the next
store write raise OSError. After the result, each row lists every record the store wrote
during the operation, in order, so the Java Sink can be checked field by field.

Start-up scenarios put files in the store directory with ``saved`` rows, then ``load`` builds a
new store over them. ``saved`` rows name what Java's storage would hand the scan: a decoded
record, ``damaged`` (bytes that do not decode to a record, moved aside) or ``unreadable``
(an I/O error; the file stays).
"""

from __future__ import annotations

import argparse
import copy
import json
import struct
import sys
import tempfile
import types
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "phone-service" / "src"))
from opos import ai_answers as a  # noqa: E402
from opos.store import Store  # noqa: E402

DEST = ROOT / "android/tests/fixtures/answer-store-vectors.tsv"
BASE_SECONDS = 1_800_000_000
STEP_SECONDS = 1.25
RID = "0123456789abcdef" * 2
ID1, ID2, ID3, ID4 = (f"{n:012x}" for n in range(1, 5))


def u16(text: str) -> str:
    return text.encode("utf-16-be", errors="surrogatepass").hex()


def scalar(value) -> str:
    if value is None:
        return "null"
    if isinstance(value, bool):
        return str(value).lower()
    if isinstance(value, int):
        return str(value)
    if isinstance(value, float):
        return "f" + struct.pack(">d", value).hex()
    if isinstance(value, str):
        return "s" + u16(value)
    raise TypeError(type(value))


FIELDS = ("id", "pane", "question", "state", "text", "bytes", "model", "where", "tokens", "tps", "finish",
          "error", "asked", "rev")


def answer(value: dict) -> str:
    keys = set(value) - set(FIELDS) - {"request_id", "ended_ms"}
    if keys:
        raise KeyError(keys)
    parts = [f"{key}={scalar(value[key])}" for key in FIELDS]
    for key in ("request_id", "ended_ms"):
        if key in value:
            parts.append(f"{key}={scalar(value[key])}")
    return "{" + ",".join(parts) + "}"


RECORD_KEYS = {"answer", "final_offset", "seq", "extra_model_id"}


def written(record: dict) -> str:
    record = {key: value for key, value in record.items() if key != "schema"}  # Store's file envelope
    keys = set(record) - RECORD_KEYS
    if keys:
        raise KeyError(keys)
    out = f"{answer(record['answer'])};final_offset={scalar(record['final_offset'])};seq={scalar(record['seq'])}"
    if "extra_model_id" in record:
        out += f";extra_model_id={scalar(record['extra_model_id'])}"
    return out


def result(value) -> str:
    if isinstance(value, dict) and "answers" in value:
        return f"snapshot:{value['rev']}:[" + "|".join(answer(row) for row in value["answers"]) + "]"
    if isinstance(value, dict):
        return "answer:" + answer(value)
    return scalar(value)


def error(err: Exception) -> str:
    if isinstance(err, (a.TooLongError, a.OffsetError)):
        return f"error:{type(err).__name__}:{err.stored}"
    if isinstance(err, OSError):
        return "error:OSError:"
    return f"error:{type(err).__name__}:{err.args[0] if err.args else ''}"


def arg(value) -> str:
    if isinstance(value, bytes):
        return "b" + value.hex()
    return scalar(value)


def ask(pane, question="How do GPUs work?", model="Computer model", request_id=None):
    return ("ask", pane, question, model, request_id)


def append(ident, offset, data, done=False, finish=None):
    return ("append", ident, offset, data, done, finish)


def note(ident, model=None, where=None, tokens=None, tps=None):
    return ("note", ident, model, where, tokens, tps)


LONG = (b"A GPU is a specialized processor designed for parallel work. "
        b"2. Rasterization: Converting those 3D vector shapes into a")

def rec(ident, pane, state, *, text="", seq=1, rev=1, finish=None, final_offset=None, **extra):
    """A saved record as the Python store writes it; ``extra`` sets answer fields or record keys."""
    answer = dict(id=ident, pane=pane, question="Saved question", state=state, text=text,
                  bytes=len(text.encode()), model="Computer model", where="", tokens=None, tps=None,
                  finish=finish, error=None, asked=1_700_000_000, rev=rev)
    record = {"answer": answer, "final_offset": final_offset, "seq": seq}
    for key, value in extra.items():
        if key == "extra_model_id":
            record[key] = value
        else:
            answer[key] = value
    return record


ID5, ID6, ID7, ID8 = (f"{n:012x}" for n in range(0xA1, 0xA5))
DONE_HI = dict(text="Hi.", finish="stop", final_offset=3)

BAD = [  # one refused field each, all representable in Java's typed record
    dict(seq=-1), dict(rev=-1), dict(asked=-1), dict(pane="pc"), dict(state="lost"), dict(text="a\x07"),
    dict(text="y" * (a.MAX_ANSWER_BYTES + 1)), dict(model="m" * 65), dict(where="w" * 65), dict(tokens=-1),
    dict(tps=100_001), dict(tps=-0.5), dict(finish="eos"), dict(final_offset=0), dict(question=""),
    dict(question="q" * (a.MAX_QUESTION_BYTES + 1)), dict(state="done", text="Hi.", finish="stop", final_offset=4),
    dict(state="done", text="Hi.", finish="stop", final_offset=-1), dict(finish="stop"),
    dict(state="done", text="Hi.", final_offset=3),
]


def bad_records() -> list:
    rows = []
    for n, change in enumerate(BAD):
        ident = f"{0x100 + n:012x}"
        fields = {"state": "queued", "seq": 10 + n, **change}
        state = fields.pop("state")
        rows.append(("saved", ident, rec(ident, fields.pop("pane", "gpu"), state, **fields)))
    return rows


LOAD_SCENARIOS = {
    "load_empty": [("load",), ("rev",), ask("gpu"), ("rev",)],
    "load_recovery": [
        ("saved", ID1, rec(ID1, "gpu", "loading", seq=1, rev=3)),
        ("saved", ID2, rec(ID2, "gpu", "answering", text="Partial", seq=2, rev=5, extra_model_id="model-a")),
        ("saved", ID3, rec(ID3, "phone", "queued", seq=3, rev=1)),
        ("saved", ID4, rec(ID4, "m1", "paused", text="So far", seq=4, rev=2)),
        ("saved", ID5, rec(ID5, "g1", "waiting", seq=5, rev=4, request_id=RID)),
        ("saved", ID6, rec(ID6, "gpu", "done", seq=6, rev=6, ended_ms=1_700_000_000_123, **DONE_HI)),
        ("saved", ID7, rec(ID7, "g2", "queued", seq=7, rev=2, ended_ms=55)),
        ("saved", ID8, rec(ID8, "m2", "answering", text="Lane", seq=0, rev=1, tps=12.5, tokens=4)),
        ("load",), ("rev",), ("current", "gpu"), ("current", "g1"), ("has_request_id", RID),
        ("begin", ID1, None), ("begin", ID2, "model-b"), ("get", ID2), ("snapshot",),
    ],
    "load_faults": [
        ("saved", ID1, rec(ID1, "g3", "queued", seq=1, rev=2)),
        ("saved", ID2, "damaged"),
        ("saved", ID3, "unreadable"),
        ("saved", ID4, rec(ID4, "gpu", "queued", seq=2, rev=9, bytes=7)),
        ("saved", ID5, rec(ID5, "gpu", "queued", seq=3, rev=9, bytes="0")),
        ("saved", "XYZ", rec("XYZ", "gpu", "queued", seq=4, rev=9)),
        ("saved", ID6, rec(ID7, "gpu", "queued", seq=5, rev=9)),
        ("saved", ID8, rec(ID8, "gpu", "done", seq=6, rev=9, text="Hi.", finish="stop")),
        ("load",), ("rev",), ask("gpu"), ask("phone"), ask("m3"), ("snapshot",),
    ],
    "load_damaged_only": [
        ("saved", ID1, rec(ID1, "g1", "failed", seq=1, rev=3, error="BAD")),
        ("saved", ID2, rec(ID2, "g2", "cancelled", seq=2, rev=4, ended_ms=9)),
        ("saved", ID3, rec(ID3, "g3", "paused", text="Kept", seq=3, rev=5)),
        ("load",), ask("g1"), ask("m2"), ("begin", ID3, None), ("snapshot",),
        ("load",), ask("g1"), ("snapshot",),
    ],
    "load_write_failure": [
        ("saved", ID1, rec(ID1, "gpu", "loading", seq=1, rev=2)),
        ("saved", ID2, rec(ID2, "phone", "answering", text="Half", seq=2, rev=3)),
        ("saved", ID3, rec(ID3, "g1", "paused", seq=3, rev=1)),
        ("fail_write",), ("load",), ("rev",), ("snapshot",),
        ("fail_write",), ask("phone"), ("rev",),
        ask("phone", "Next question"), ("rev",),
        ("load",), ("rev",), ("snapshot",),
    ],
    "load_validation": [
        ("saved", ID1, rec(ID1, "g1", "queued", seq=1, rev=1)), *bad_records(), ("load",), ("rev",), ("snapshot",),
        ("load",), ("snapshot",),
    ],
    "load_recovery_more": [
        ("saved", ID1, rec(ID1, "m3", "queued", seq=1, rev=1)),
        ("saved", ID2, rec(ID2, "phone", "paused", text="Wait", seq=2, rev=2)),
        ("saved", ID3, rec(ID3, "gpu", "paused", seq=4, rev=3)),
        ("saved", ID4, rec(ID4, "gpu", "paused", seq=4, rev=4)),
        ("saved", ID5, rec(ID5, "g2", "done", seq=3, rev=5, ended_ms=-5, **DONE_HI)),
        ("load",), ("rev",), ("current", "gpu"), ("current", "phone"), ("snapshot",),
    ],
    "load_retry_noop": [
        ("saved", ID1, rec(ID1, "gpu", "loading", seq=1, rev=2)),
        ("saved", ID2, rec(ID2, "g1", "answering", text="Half", seq=2, rev=3)),
        ("fail_write",), ("load",), note(ID2, model="Computer model"), ("rev",), note(ID2, model="Computer model"),
    ],
    "load_retry_self": [
        ("saved", ID1, rec(ID1, "gpu", "loading", seq=1, rev=2)),
        ("saved", ID2, rec(ID2, "g1", "answering", text="Half", seq=2, rev=3)),
        ("fail_write",), ("load",), ("begin", ID1, None), ("rev",), note(ID2, model="Computer model"),
        ("load",), ("snapshot",),
    ],
}

SCENARIOS = {
    "basic_flow": [
        ask("gpu", request_id=RID), ("get", ID1), ("current", "gpu"), ("has_request_id", RID),
        ("begin", ID1, None), append(ID1, 0, b"A GPU "), append(ID1, 6, b"has many cores."),
        append(ID1, 21, b"", True, "stop"), append(ID1, 21, b"", True, "stop"),
        append(ID1, 21, b"x", True, "stop"), ("snapshot",), ("rev",), ("latest", "gpu"), ("current", "gpu"),
    ],
    "queue_and_promotion": [
        ask("g1"), ask("g1", "Second question"), ask("g2"), ("get", ID2), ("current", "g1"),
        ("begin", ID2, None), ("begin", ID1, None), ("pause", ID1), ("pause", ID1), ("begin", ID1, None),
        ("cancel", ID1), ("get", ID2), ("current", "g1"), ("cancel", ID1), ("begin", ID2, None),
        ("fail", ID2, "timeout"), ("fail", ID2, "timeout"), ("current", "g1"), ("snapshot",),
    ],
    "append_rules": [
        ask("gpu"), append(ID1, 0, b"early"), ("begin", ID1, None), append(ID1, 0, b""),
        append(ID1, 0, b"\xff"), append(ID1, 0, b"tab\tok\n"), append(ID1, 0, b"tab"), append(ID1, 3, b"\tok"),
        append(ID1, 0, b"tab", True, "stop"), append(ID1, 2, b"x"), append(ID1, 99, b"x"), append(ID1, -1, b"x"),
        append(ID1, 7, b"x", False, "stop"), append(ID1, 7, b"x", True, None), append(ID1, 7, b"x", True, "eos"),
        append(ID1, 7, b"\x00"), append(ID1, 7, "\u00e9\U0001f972".encode()), ("get", ID1),
        append(ID1, 13, b"y" * (a.MAX_ANSWER_BYTES - 13 + 1)), append(ID1, 13, b"y" * (a.MAX_ANSWER_BYTES - 13)),
        append(ID1, a.MAX_ANSWER_BYTES, b"z"), append(ID1, a.MAX_ANSWER_BYTES, b"", True, "length"), ("rev",),
    ],
    "length_cap_view": [
        ask("gpu"), ("begin", ID1, None), append(ID1, 0, LONG), append(ID1, len(LONG), b"", True, "length"),
        ("get", ID1), ("snapshot",), append(ID1, len(LONG), b"", True, "length"),
    ],
    "ask_validation": [
        ask("pc"), ask("phone"), ask("m4"), ask("gpu", ""), ask("gpu", "bell\x07"), ask("gpu", "lone \ud800"),
        ask("gpu", "q" * (a.MAX_QUESTION_BYTES + 1)), ask("gpu", "q" * a.MAX_QUESTION_BYTES),
        ask("gpu", request_id="0" * 31), ask("gpu", request_id=RID.upper()), ask("gpu", model="m" * 65),
        ask("gpu", model="\U0001f972" * 64), ask("gpu", model="\ud800"), ("current", "nope"), ("latest", "nope"),
        ("get", "000000000099"), ("begin", "000000000099", None), ("has_request_id", RID), ("snapshot",),
    ],
    "note_and_metadata": [
        ask("g3"), note(ID1, model="Qwen 2.5", where="Studio", tokens=12, tps=3.5), ("rev",),
        note(ID1, model="Qwen 2.5"), ("rev",), note(ID1, tokens=-1), note(ID1, tps=100_001), note(ID1, tps=12),
        ("rev",), note(ID1, tps=12.0), ("rev",), note(ID1, tps=0.0001),
        note(ID1, tps=float("inf")), note(ID1, where="w" * 65), ("get", ID1),
        ("cancel", ID1), note(ID1, where="after"), ("fail", ID1, "x"), ("get", ID1),
    ],
    "extra_model": [
        ask("g2"), ("begin", ID1, "model-a"), append(ID1, 0, b"partial"), ("pause", ID1),
        ("begin", ID1, "model-b"), ("get", ID1), ask("g2"), ("begin", ID2, "model-a"), ("pause", ID2),
        ("begin", ID2, "model-c"), ("pause", ID2), ("begin", ID2, None), ("fail", ID2, "BAD"),
        ("fail", ID2, "e" * 33), ("fail", ID2, "net_down-1"),
    ],
    "write_failure": [
        ask("gpu"), ("fail_write",), ("begin", ID1, None), ("get", ID1), ("rev",), ("begin", ID1, None),
        ("fail_write",), ask("gpu"), ("snapshot",), ask("gpu"), ("fail_write",), ("cancel", ID1), ("get", ID1),
    ],
    "full_and_trim": [
        *[ask("gpu", f"Question {n}") for n in range(1, 51)], ask("gpu", "One too many"), ("cancel", ID1),
        ("cancel", ID2), ask("g1", "After two finished"), ("get", ID1), ("get", ID2), ("rev",),
        ask("g1", "Second after"), ("get", ID2), ("latest", "g1"), ("current", "gpu"),
    ],
}


def call(store, kind: str, args: list):
    if kind == "ask":
        pane, question, model, request_id = args
        return store.ask(pane, question, model, request_id=request_id)
    if kind == "begin":
        return store.begin(args[0], extra_model_id=args[1])
    if kind == "append":
        return store.append(*args)
    if kind == "note":
        ident, model, where, tokens, tps = args
        return store.note(ident, model=model, where=where, tokens=tokens, tps=tps)
    if kind in ("get", "current", "latest", "has_request_id", "pause", "cancel", "fail"):
        return getattr(store, kind)(*args)
    if kind == "snapshot":
        return store.snapshot()
    if kind == "rev":
        return store.rev
    raise AssertionError(kind)


def saved_line(step: int, ident: str, what) -> str:
    if isinstance(what, str):
        shown = what
    elif type(what["answer"]["bytes"]) is not str:
        shown = "record:" + written(what)
    else:
        shown = "damaged"  # a decoder with typed fields refuses it, as Python's check does
    return f"saved\t{step}\t{scalar(ident)}\t{shown}\t->\tok\t=>\t"


def run(name: str, ops: list) -> list[str]:
    out = [f"scenario\t{name}"]
    step = 0
    counter = 0

    def uuid4():
        nonlocal counter
        counter += 1
        return types.SimpleNamespace(hex=f"{counter:012x}" + "0" * 20)

    with tempfile.TemporaryDirectory() as directory, \
            mock.patch.object(a.time, "time", lambda: BASE_SECONDS + step * STEP_SECONDS), \
            mock.patch.object(a.uuid, "uuid4", uuid4):
        files = Store(Path(directory))
        real_write = files.write_json
        real_read = files.read_json
        failing = {"next": False}
        unreadable: set[str] = set()
        writes: list[str] = []

        def write_json(name, record, *args, **kwargs):
            if failing["next"]:
                failing["next"] = False
                raise OSError("simulated write failure")
            writes.append(written(copy.deepcopy(record)))
            return real_write(name, record, *args, **kwargs)

        def read_json(name, *args, **kwargs):
            if name in unreadable:
                raise OSError("simulated read failure")
            return real_read(name, *args, **kwargs)

        files.read_json = read_json
        store = a.AnswerStore(files)
        files.write_json = write_json
        for op in ops:
            step += 1
            kind, *args = op
            if kind == "saved":
                ident, what = args
                path = Path(directory) / f"ai-answer-{ident}.json"
                if what == "damaged":
                    path.write_bytes(b"{not json")
                else:
                    if what == "unreadable":
                        unreadable.add(path.name)
                        what = rec(ident, "gpu", "queued")
                    # Store refuses names that are not lower case, so a stray name is written directly.
                    path.write_text(json.dumps({**what, "schema": 1}), encoding="utf-8")
                out.append(saved_line(step, ident, args[1]))
                continue
            if kind == "load":
                writes.clear()
                store = a.AnswerStore(files)
                out.append(f"load\t{step}\t->\tloaded:{scalar(store.startup_notice)}:{result(store.snapshot())}"
                           f"\t=>\t" + "|".join(writes))
                continue
            line = f"{kind}\t{step}\t" + "\t".join(arg(value) for value in args)
            if kind == "fail_write":
                failing["next"] = True
                out.append(line + "\t->\tok\t=>\t")
                continue
            writes.clear()
            try:
                shown = result(call(store, kind, args))
            except (a.AnswerError, ValueError, OSError) as err:
                shown = error(err)
            out.append(line + "\t->\t" + shown + "\t=>\t" + "|".join(writes))
    return out


def rows() -> list[str]:
    out = ["# scenario lines start a fresh store; op\\tstep\\targs...\\t->\\tresult\\t=>\\twritten records"]
    for name, ops in {**SCENARIOS, **LOAD_SCENARIOS}.items():
        out += run(name, ops)
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEST)
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text("\n".join(rows()) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
