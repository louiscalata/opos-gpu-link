#!/usr/bin/env python3
"""Regenerate Android's cross-language GPU Link protocol vectors."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "phone-service" / "src"))
from opos import gpu_link_proto as p  # noqa: E402

DEST = ROOT / "android/tests/fixtures/link-proto-vectors.json"
KEY = bytes(range(32))
EPOCH = bytes(range(16))
NONCE = bytes(range(12))
LEASE = bytes(range(16, 32))
MODEL = "ab" * 32


def wire(value):
    if isinstance(value, bytes):
        return {"$bytes": value.hex()}
    if isinstance(value, tuple):
        return [wire(item) for item in value]
    if isinstance(value, list):
        return [wire(item) for item in value]
    if isinstance(value, dict):
        return {key: wire(item) for key, item in value.items()}
    if isinstance(value, float) and not __import__("math").isfinite(value):
        return {"$float": repr(value)}
    return value


def vectors():
    out = {}

    def add(name, fn, cases):
        rows = []
        for args in cases:
            try:
                result = fn(*args)
                rows.append({"input": wire(args), "output": wire(result)})
            except p.ProtoError as exc:
                rows.append({"input": wire(args), "error_code": exc.code})
        out[name] = rows

    add("frame", p.frame, [(b"",), (b"abc",), (bytes(range(256)),)])
    add("valid_label", p.valid_label, [(x,) for x in ("A", "A" * 24, "a-b c", "", " A", "A ", "a" * 25, "a_b", "é", None, 3)])
    add("code", p.code, [("Computer", KEY), ("A" * 24, bytes([255]) * 32)])
    add("pc_id", p.pc_id, [(KEY,), (bytes([255]) * 32,)])
    add("unhex", p.unhex, [("", 0), ("00ff", 2), ("00FF", 2), ("0", 1), (None, 1), ("00", -1)])
    add("request_mac", p.request_mac, [
        (KEY, EPOCH, "GET", "/v1/hello", "", NONCE, b""),
        (KEY, EPOCH, "POST", "/v1/status", "", NONCE, b"{}"),
        (bytes([1]) + KEY[1:], EPOCH, "GET", "/v1/hello", "", NONCE, b""),
        (KEY, bytes([1]) + EPOCH[1:], "GET", "/v1/hello", "", NONCE, b""),
        (KEY, EPOCH, "POST", "/v1/hello", "", NONCE, b""),
        (KEY, EPOCH, "GET", "/v1/hello?x=1", "", NONCE, b""),
        (KEY, EPOCH, "GET", "/v1/hello", "bytes=0-0", NONCE, b""),
        (KEY, EPOCH, "GET", "/v1/hello", "", bytes([1]) + NONCE[1:], b""),
        (KEY, EPOCH, "GET", "/v1/hello", "", NONCE, b"x"),
        (b"x", EPOCH, "GET", "/v1/hello", "", NONCE, b""),
        (KEY, EPOCH[:-1], "GET", "/v1/hello", "", NONCE, b""),
        (KEY, EPOCH + b"x", "GET", "/v1/hello", "", NONCE, b""),
        (KEY, EPOCH, "GET", "/v1/hello", "", NONCE[:-1], b""),
        (KEY, EPOCH, "GET", "/v1/hello", "", NONCE + b"x", b""),
        (KEY, EPOCH, "HEAD", "/", "", NONCE, b""),
        (KEY, EPOCH, "GET", "/é", "", NONCE, b""),
        (KEY, EPOCH, "GET", "/", "é", NONCE, b""),
        (KEY, EPOCH, "GET", "/", "", NONCE, ""),
    ])
    add("reply_mac", p.reply_mac, [
        (KEY, NONCE, 200, "", b"{}"), (bytes([1]) + KEY[1:], NONCE, 200, "", b"{}"),
        (KEY, bytes([1]) + NONCE[1:], 200, "", b"{}"), (KEY, NONCE, 201, "", b"{}"),
        (KEY, NONCE, 206, "bytes 0-0/1", None), (KEY, NONCE, 200, "", None),
        (KEY, NONCE, 99, "", b""), (KEY, NONCE, 100, "", b""),
        (KEY, NONCE, 599, "", b""), (KEY, NONCE, 600, "", b""),
        (KEY, NONCE[:-1], 200, "", b""), (KEY, NONCE + b"x", 200, "", b""),
        (KEY, NONCE, True, "", b""), (KEY, NONCE, 200, "bad", b"x"),
        (KEY, NONCE, 200, "", "x"),
    ])
    add("same_mac", p.same_mac, [("00" * 32, "00" * 32), ("00" * 32, "01" * 32), ("A" * 64, "A" * 64), (None, "0" * 64)])
    add("dumps", p.dumps, [({},), ({"text": "é\n✓"},), ([1, True, None],), ({"n": 1.25},), ({"bad": "\u0001"},), ([-1, "\u0001"],), (["\u0001", -1],), (float("nan"),), (1 << 53,), ("\ud800",), ([[[[[0]]]]],)])
    add("loads", p.loads, [
        (b"{}", 2), (b'{"x":1, \n "y":2}', 100), (b'{"x":1,"x":2}', 100), (b"[]", 10), (b"{}", 1),
        (b'{"n":NaN}', 100), (b'{"n":01}', 100), (b'{"n":1.5}', 100),
        (b'{"n":1.5e0}', 100), (b'{"n":1.0}', 100),
        (b'{"n":9007199254740991}', 100), (b'{"n":9007199254740992}', 100),
        (b'{"n":100000.000}', 100), (b'{"n":100000.001}', 100),
        (b'{"n":1.123}', 100), (b'{"n":1.1234}', 100),
        (b'{"n":1e2}', 100), (b'{"x":{"x":{"x":{"x":0}}}}', 100),
        (b'{}', -1), ("{}", 2), (b'{}', True),
    ])
    add("parse_target", p.parse_target, [
        ("GET", path) for path in ("/v1/hello", "/v1/app-control", "/v1/work?wait=0", "/v1/work?wait=20", "/v1/work?wait=21", "/v1/work?wait=01", "/v1/models/" + "a" * 31, "/v1/models/" + "a" * 32, "/v1/models/" + "a" * 63, "/v1/models/" + "a" * 64, "/v1/models/" + "a" * 65, "/v1/lanes/g1/work?wait=0", "/v1/lanes/g3/work?wait=20", "/v1/lanes/g4/work?wait=0", "/v1/lanes/g1/work?wait=21", "/v1/lanes/g1/work?wait=01")
    ] + [("POST", path) for path in ("/v1/enrol", "/v1/status", "/v1/advertise", "/v1/lanes/g1/status", "/v1/lanes/g3/status", "/v1/lanes/g4/status", "/v1/runs/" + "a" * 31 + "/text", "/v1/runs/" + "a" * 32 + "/text", "/v1/runs/" + "a" * 33 + "/text", "/v1/runs/" + "A" * 32 + "/text")] + [("HEAD", "/v1/hello"), (None, "/v1/hello")])
    add("parse_range", p.parse_range, [("bytes=0-0", 1), ("bytes=0-9", 10), ("bytes=00-1", 10), ("bytes=0-", 10), ("bytes=1-0", 10), ("bytes=0-10", 10), ("bytes=0-" + "9" * 1000, 10), ("bytes=0-" + "9" * 5000, 10), ("bytes=0-0", True)])
    add("content_range", p.content_range, [(0, 0, 1), (1, 3, 8)])

    good_enrol = b'{"pc_label":"Host A","key":"' + KEY.hex().encode() + b'"}'
    add("parse_enrol", p.parse_enrol, [(good_enrol,), (b'{"pc_label":" A","key":"' + KEY.hex().encode() + b'"}',), (b'{"pc_label":"A","key":"' + KEY.hex().upper().encode() + b'"}',), (b" " * (1024-len(good_enrol)) + good_enrol,), (b" " * (1025-len(good_enrol)) + good_enrol,)])
    add("valid_model_id", p.valid_model_id, [(x,) for x in ("A", "a" * 128, "x/y-z_1.2", "", "a" * 129, "é", "a?b")])
    add("valid_model_label", p.valid_model_label, [(x,) for x in ("A", "a" * 64, "GPU model", "", "a" * 65, "é", "a\n")])
    status = {"state":"idle","lease":None,"copied":None,"total":None,"gpu":None,"tokens":None,"tps":None,"error":None}
    status_raw = p.dumps(status)
    too_large_whole = status_raw.replace(b'"copied":null,"total":null', b'"copied":9007199254740992,"total":9007199254740992')
    gpu = {"name": "N" * 64, "memory_mb": 0, "driver": "D" * 32}
    add("parse_status", p.parse_status, [(status_raw,), (p.dumps({**status,"state":"busy"}),), (p.dumps({**status,"state":"error","error":"bad_code"}),), (p.dumps({**status,"state":"error","error":"e" * 32}),), (p.dumps({**status,"state":"error","error":"e" * 33}),), (p.dumps({**status,"state":"idle","error":"x"}),), (p.dumps({**status,"copied":2,"total":1}),), (p.dumps({**status,"copied":p.MAX_WHOLE,"total":p.MAX_WHOLE,"tokens":p.MAX_WHOLE}),), (too_large_whole,), (p.dumps({**status,"tps":100000}),), (p.dumps({**status,"tps":100001}),), (p.dumps({**status,"lead_label":"Model ✓"}),), (p.dumps({**status,"gpu":gpu}),), (p.dumps({**status,"gpu":{**gpu,"name":"N" * 65}}),), (p.dumps({**status,"gpu":{**gpu,"driver":"D" * 33}}),), (b" " * (2048-len(status_raw)) + status_raw,), (b" " * (2049-len(status_raw)) + status_raw,)])
    add("parse_advertise", p.parse_advertise, [(b'{"models":[]}',), (b'{"models":[{"id":"m1","label":"Model","maker":"Maker","gpu":null}]}',), (b'{"models":[{"id":"m1","label":"Model","maker":"Maker","gpu":null},{"id":"m1","label":"Again","maker":"Maker","gpu":null}]}',), (p.dumps({"models":[{"id":f"m{i}","label":"M","maker":"X","gpu":None} for i in range(4)]}),)])
    text_raw = b'{"offset":0,"text":"\\u2713","done":false,"finish":null}'
    add("parse_text", p.parse_text, [(text_raw,), (b'{"offset":12288,"text":"","done":true,"finish":"stop"}',), (b'{"offset":12289,"text":"","done":true,"finish":"stop"}',), (b'{"offset":0,"text":"x","done":true,"finish":null}',), (b'{"offset":0,"text":"\\ud800","done":false,"finish":null}',), (b" " * (8192-len(text_raw)) + text_raw,), (b" " * (8193-len(text_raw)) + text_raw,)])
    add("hello_body", lambda label, epoch, version: p.hello_body(label, epoch, proto_version=version), [("Host", EPOCH, 1), ("Host", EPOCH, 2), ("Host", EPOCH, 3), (" bad", EPOCH, 1)])
    add("app_control_body", p.app_control_body, [(KEY.hex(),), (KEY.hex().upper(),), ("0" * 63,)])
    add("status_reply", lambda cancel, version: p.status_reply(cancel, proto_version=version), [(None, 1), (LEASE, 1), (LEASE, 2), (LEASE, 9), (None, -4294967295), (b"x", 1)])
    add("work_reply", p.work_reply, [(LEASE, MODEL, "Q?", ""), (LEASE, MODEL, "é" * 2048, "a" * 12288), (LEASE, MODEL, "é" * 2049, ""), (LEASE, MODEL, "Q", "a" * 12289), (b"x", MODEL, "Q", ""), (LEASE, "A" * 64, "Q", "")])
    add("extra_work_reply", p.extra_work_reply, [(LEASE, "model/1", "Q?", ""), (LEASE, "bad?", "Q", ""), (LEASE, "m", "é" * 2049, "")])
    add("text_reply", p.text_reply, [(0,), (12288,), (12289,), (-1,), (True,)])
    add("stored_reply", p.stored_reply, [(0,), (12288,), (12289,), (-1,), (True,)])
    add("error_reply", p.error_reply, [("lease",), ("request",), ("unknown",), (None,)])
    constants = {
        name: wire(value)
        for name, value in vars(p).items()
        if name.isupper() and not name.startswith("_") and isinstance(value, (bytes, int, str, tuple))
    }
    out["constants"] = constants
    return json.dumps(out, ensure_ascii=True, indent=2, separators=(",", ": ")) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEST, help="write the generated fixture to this path")
    args = parser.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(vectors(), encoding="utf-8")
