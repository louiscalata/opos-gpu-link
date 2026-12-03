#!/usr/bin/env python3
"""Check phone-local AI readiness or submit one identified question and verify every requested answer."""
from __future__ import annotations

import argparse
import http.client
import json
import re
import subprocess
import time
import uuid

PHONE_PORT = 8765
PHONE_HOST = f"127.0.0.1:{PHONE_PORT}"
PANES = ("phone", "gpu", "m1", "m2", "m3", "m4", "g1", "g2", "g3")
MAX_RESPONSE = 8 * 1024 * 1024


def pane_views(snapshot):
    return {**{model["pane"]: model for model in snapshot.get("models", [])},
            "phone": snapshot.get("phone") or {}, "gpu": snapshot.get("gpu") or {}}


def missing_ready(snapshot, panes):
    views = pane_views(snapshot)
    return [pane for pane in panes if views.get(pane, {}).get("ready") is not True]


def pending_answers(snapshot, panes, request_id, question):
    views = pane_views(snapshot)
    pending = []
    for pane in panes:
        answer = views.get(pane, {}).get("answer") or {}
        if answer.get("request_id") != request_id or answer.get("question") != question:
            pending.append(pane)
        elif answer.get("state") in ("failed", "cancelled"):
            raise ValueError(f"{pane} {answer['state']} during smoke question")
        elif answer.get("state") == "done":
            if not isinstance(answer.get("text"), str) or not answer["text"].strip():
                raise ValueError(f"{pane} finished the smoke question with empty text")
        else:
            pending.append(pane)
    return pending


class Phone:
    def __init__(self, forward_port):
        self.forward_port = forward_port
        self.token = None

    def request(self, method, path, body=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.forward_port, timeout=5)
        try:
            headers = {"Host": PHONE_HOST}
            if self.token is not None:
                headers["X-OPOS-Token"] = self.token
            if body is not None:
                headers.update({"Content-Type": "application/json", "Origin": f"http://{PHONE_HOST}"})
            connection.request(method, path, json.dumps(body) if body is not None else None, headers)
            response = connection.getresponse()
            if response.status != 200:
                raise ValueError(f"Phone {method} returned HTTP {response.status}")
            data = response.read(MAX_RESPONSE + 1)
            if len(data) > MAX_RESPONSE:
                raise ValueError("Phone response exceeded the size limit")
            return data
        finally:
            connection.close()

    def unlock(self):
        match = re.search(rb'<meta\s+name="opos-token"\s+content="([A-Za-z0-9_-]+)"',
                          self.request("GET", "/ai"))
        if match is None:
            raise ValueError("Phone AI token unavailable")
        self.token = match[1].decode("ascii")

    def api(self, body=None):
        return json.loads(self.request("GET" if body is None else "POST", "/api/ai", body))


def check(phone, panes, question, timeout, *, sleep=time.sleep, monotonic=time.monotonic):
    phone.unlock()
    snapshot = phone.api()
    if missing := missing_ready(snapshot, panes):
        raise ValueError(f"Phone panes are unavailable: {', '.join(missing)}")
    if question is None:
        return
    version = snapshot.get("request_id_version")
    if version not in (1, 2):
        raise ValueError("Phone does not support identified Ask")
    request_id = uuid.uuid4().hex
    body = {"action": "ask", "question": question, "panes": panes, "request_id": request_id}
    if version == 2:
        epoch = snapshot.get("request_id_epoch")
        if not isinstance(epoch, str) or not re.fullmatch(r"[0-9a-f]{32}", epoch):
            raise ValueError("Phone has no valid request epoch")
        body["request_id_epoch"] = epoch
    deadline = monotonic() + timeout
    snapshot = phone.api(body)
    while pending := pending_answers(snapshot, panes, request_id, question):
        if monotonic() >= deadline:
            raise ValueError(f"Smoke question did not complete on: {', '.join(pending)}")
        sleep(1)
        snapshot = phone.api()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--panes", nargs="+", choices=PANES, required=True)
    parser.add_argument("--question", help="Submit an Ask. Omit to check readiness only.")
    parser.add_argument("--timeout", type=int, default=120)
    args = parser.parse_args(argv)
    if len(args.panes) != len(set(args.panes)) or args.timeout <= 0:
        parser.error("Provide distinct panes and a positive timeout")
    question = args.question.strip() if args.question is not None else None
    if question is not None and (not question or len(question.encode()) > 4096):
        parser.error("A smoke question must contain 1–4096 UTF-8 bytes")
    adb = [args.adb, "-s", args.serial]
    local = None
    error = None
    try:
        result = subprocess.run([*adb, "forward", "tcp:0", f"tcp:{PHONE_PORT}"],
                                check=True, capture_output=True, text=True, timeout=10)
        port = int(result.stdout.strip())
        if not 0 < port < 65536:
            raise ValueError("adb did not allocate a valid forward port")
        local = f"tcp:{port}"
        check(Phone(port), args.panes, question, args.timeout)
    except (OSError, ValueError, TypeError, KeyError, http.client.HTTPException, subprocess.SubprocessError) as exc:
        error = str(exc)
    finally:
        if local is not None:
            try:
                subprocess.run([*adb, "forward", "--remove", local], check=True,
                               capture_output=True, timeout=10)
            except (OSError, subprocess.SubprocessError):
                error = f"{error + '. ' if error else ''}Could not remove the smoke forward"
    if error is not None:
        parser.exit(1, f"{error}\n")
    print(f"{'Completed' if question is not None else 'Ready'}: {', '.join(args.panes)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
