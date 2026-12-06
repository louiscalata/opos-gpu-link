#!/usr/bin/env python3
"""Regenerate the Play app's in-process link vectors by driving phone-service ``opos.link_api.LinkApi``.

The Play app has no computer link and no phone model yet, so ``LinkApi`` runs with ``phone=None`` and
``link`` returning None, over a fresh ``AnswerStore`` per scenario (fixed clock and answer IDs, as in
``gen_answer_store_vectors.py``). ``store`` rows change the store directly; ``snapshot`` and ``post``
rows record what ``LinkApi`` returns. ``damaged`` rows put an undecodable answer file in the store
directory and ``reload`` starts the store over it; they come first in a scenario, before the link reads
the store. Java's snapshots add ``answers_notice`` while a notice shows; the test checks it
separately. Values are canonical JSON: sorted keys, no spaces, ASCII escapes.
The Java test replays each row against ``PlayLink`` and compares the same canonical text.
"""

from __future__ import annotations

import argparse
import json
import sys
import tempfile
import types
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "phone-service" / "src"))
from opos import ai_answers as a  # noqa: E402
from opos import link_api  # noqa: E402
from opos.store import Store  # noqa: E402

DEST = ROOT / "android/tests/fixtures/play-link-vectors.tsv"
BASE_SECONDS = 1_800_000_000
STEP_SECONDS = 1.25
BOOT = "b0070000"
EPOCH = "0123456789abcdef" * 2
RID1, RID2, RID3 = ("1" * 32, "2" * 32, "3" * 32)
ID = [f"{n:012x}" for n in range(0, 12)]


def canon(value) -> str:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=True)


def ask(question="Hi", panes=("gpu",), **extra):
    return ("post", {"action": "ask", "question": question, "panes": list(panes) if panes is not None else None, **extra})


EMPTY = [
    ("snapshot",), ("snapshot",),
    ask(), ask(panes=["phone"]), ask(panes=["gpu", "gpu"]), ask(panes=[]), ("post", {"action": "ask", "question": "Hi", "panes": "gpu"}),
    ask(panes=["x"]), ask(panes=[1]), ask(panes=["m1"]), ask(panes=["g1", "phone"]), ask(panes=None),
    ask(question=""), ask(question=" \u00a0\u3000"), ask(question=5), ask(question="q" * 4097),
    ask(question="\x07\x07"), ask(question="\u00e9" * 2049), ask(question="Hi\x07", panes=["g2"]),
    ask(request_id="abc"), ask(request_id=7),
    ask(request_id=RID1, request_id_epoch=EPOCH), ask(request_id=RID1, request_id_epoch=EPOCH),
    ask(request_id=RID2, request_id_epoch="stale"), ask(request_id=RID3),
    ("post", []), ("post", "ask"), ("post", {}), ("post", {"action": "dance"}), ("post", {"action": None}),
    ("post", {"action": "allow", "code": "123456"}), ("post", {"action": "forget"}), ("post", {"action": "control_check"}),
    ("post", {"action": "reopen"}), ("post", {"action": "deny"}),
    ("post", {"action": "retry", "pane": "gpu"}), ("post", {"action": "retry", "pane": "zz"}), ("post", {"action": "retry"}),
    ("post", {"action": "cancel", "id": "nope"}), ("post", {"action": "cancel"}), ("post", {"action": "cancel", "ids": []}),
    ("post", {"action": "cancel", "ids": ["", "a"]}), ("post", {"action": "cancel", "ids": "a"}),
    ("post", {"action": "cancel", "ids": ["nope"]}), ("post", {"action": "cancel", "id": 3}),
    ("snapshot",),
]

ANSWERS = [
    ("store", "ask", "gpu", "How do GPUs work?", "nemotron-3.5-bolt", None),
    ("store", "begin", ID[1], None),
    ("store", "append", ID[1], 0, "GPUs run many small tasks at once.", True, "stop"),
    ("store", "note", ID[1], None, "Office MacBook Pro", 12, 12.5),
    ("store", "note", ID[1], None, None, None, 12),
    ("store", "ask", "phone", "Local?", "lfm2_350m", None),
    ("store", "ask", "g1", "One", "", None),
    ("store", "note", ID[3], None, "Mac mini", None, None),
    ("store", "ask", "g2", "Two", "qwen3.5-2b (fallback for granite-4.1-3b)", None),
    ("store", "ask", "g3", "Three", "Computer model", RID1),
    ("store", "note", ID[5], None, "Linux tower", None, None),
    ("store", "ask", "m1", "Pool", "lfm2-1.2b", None),
    ("store", "ask", "gpu", "Next", "granite 4_1 3b", None),
    ("snapshot",), ("snapshot",),
    ask(request_id=RID1, request_id_epoch=EPOCH),
    ("post", {"action": "cancel", "id": ID[2]}),
    ("post", {"action": "cancel", "id": ID[2]}),
    ("post", {"action": "cancel", "ids": [ID[3], ID[3], "nope", ID[1]]}),
    ("post", {"action": "retry", "pane": "gpu", "id": ID[1]}),
    ("post", {"action": "retry", "pane": "gpu"}),
    ("post", {"action": "retry", "pane": "g2", "id": "000000000099"}),
    ("post", {"action": "retry", "pane": "g2"}),
    ("post", {"action": "retry", "pane": "phone"}),
    ("post", {"action": "retry", "pane": "g1", "id": ID[3]}),
    ("post", {"action": "retry", "pane": "m1", "id": ID[6]}),
    ("store", "fail", ID[7], "stream_error"),
    ("post", {"action": "retry", "pane": "gpu", "id": ID[7]}),
    ("snapshot",),
]

BLANK = [
    ("store", "ask", "g1", "   ", "Computer model", None),
    ("store", "cancel", ID[1]),
    ("post", {"action": "retry", "pane": "g1", "id": ID[1]}),
    ("store", "ask", "g2", "\u3000x\u3000", "  spaced  ", None),
    ("store", "ask", "g3", "Digits", "lfm2-\u0661b", None),
    ("store", "note", ID[3], None, "my macbook air", None, None),
    ("store", "ask", "gpu", "Desk", "", None),
    ("store", "note", ID[4], None, "IMAC desk", None, None),
    ("snapshot",),
    ("store", "cancel", ID[3]),
    ("store", "ask", "g3", "Mini", "", None),
    ("store", "note", ID[5], None, "Office Macmini", None, None),
    ("store", "ask", "g1", "Again", "", None),
    ("store", "note", ID[6], None, "on the PC's GPU", None, None),
    ("snapshot",),
]

NOTICE = [
    ("damaged", "0000000000aa"),
    ("reload",),
    ("snapshot",),
    ask(request_id=RID1, request_id_epoch=EPOCH),
    ask(panes=["phone"]),
    ("store", "ask", "phone", "Phone still works", "Phone model", None),
    ("store", "ask", "gpu", "Blocked", "Computer model", None),
    ("post", {"action": "cancel", "id": ID[1]}),
    ("snapshot",),
]

SCENARIOS = {"empty": EMPTY, "answers": ANSWERS, "blank": BLANK, "notice": NOTICE}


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
        holder = [a.AnswerStore(files)]
        api = link_api.LinkApi(phone=None, answers=lambda: holder[0], link=lambda: None)
        api.boot = BOOT
        api.request_epoch = EPOCH
        for op in ops:
            step += 1
            kind, *args = op
            store = holder[0]
            if kind == "damaged":
                (Path(directory) / f"ai-answer-{args[0]}.json").write_bytes(b"{not json")
                out.append(f"damaged\t{step}\t{canon(args[0])}\t->\tok")
            elif kind == "reload":
                holder[0] = a.AnswerStore(files)
                out.append(f"reload\t{step}\t->\t{canon(holder[0].startup_notice != '')}")
            elif kind == "store":
                verb, *rest = args
                try:
                    if verb == "ask":
                        pane, question, model, rid = rest
                        store.ask(pane, question, model, request_id=rid)
                    elif verb == "begin":
                        store.begin(rest[0], extra_model_id=rest[1])
                    elif verb == "append":
                        ident, offset, text, done, finish = rest
                        store.append(ident, offset, text.encode("utf-8"), done=done, finish=finish)
                    elif verb == "note":
                        ident, model, where, tokens, tps = rest
                        store.note(ident, model=model, where=where, tokens=tokens, tps=tps)
                    elif verb == "fail":
                        store.fail(*rest)
                    elif verb == "cancel":
                        store.cancel(*rest)
                    else:
                        raise AssertionError(verb)
                    shown = "ok"
                except (a.AnswerError, ValueError, OSError) as err:
                    shown = "error:" + ("OSError" if isinstance(err, OSError) else type(err).__name__)
                out.append(f"store\t{step}\t{canon(args)}\t->\t{shown}")
            elif kind == "snapshot":
                out.append(f"snapshot\t{step}\t->\t{canon(api.snapshot())}")
            elif kind == "post":
                status, body = api.post(args[0])
                out.append(f"post\t{step}\t{canon(args[0])}\t->\t{status}\t{canon(body)}")
            else:
                raise AssertionError(kind)
    return out


def rows() -> list[str]:
    out = ["# scenario lines start a fresh store and link; op\\tstep\\t[args]\\t->\\tresult (canonical JSON)"]
    for name, ops in SCENARIOS.items():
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
