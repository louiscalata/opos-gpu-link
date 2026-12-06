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
API_ERRORS = (OSError, ValueError, TypeError, KeyError, AttributeError, http.client.HTTPException)


class PhoneReplyError(ValueError):
    pass


class AskNotSentError(ValueError):
    pass


class AskUnconfirmedError(ValueError):
    pass


def pane_views(snapshot):
    return {**{model["pane"]: model for model in snapshot.get("models", [])},
            "phone": snapshot.get("phone") or {}, "gpu": snapshot.get("gpu") or {}}


def missing_ready(snapshot, panes):
    views = pane_views(snapshot)
    return [pane for pane in panes if views.get(pane, {}).get("ready") is not True]


def pending_answers(snapshot, panes, request_id, question, *, receipt=None):
    views = pane_views(snapshot)
    pending = []
    for pane in panes:
        answer = views.get(pane, {}).get("answer") or {}
        same_answer = (answer.get("id") == receipt[pane] if receipt is not None
                       else answer.get("request_id") == request_id)
        if not same_answer or answer.get("question") != question:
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
                raise PhoneReplyError(f"Phone {method} returned HTTP {response.status}")
            data = response.read(MAX_RESPONSE + 1)
            if len(data) > MAX_RESPONSE:
                raise PhoneReplyError("Phone response exceeded the size limit")
            return data
        finally:
            connection.close()

    def unlock(self):
        match = re.search(rb'<meta\s+name="opos-token"\s+content="([A-Za-z0-9_-]+)"',
                          self.request("GET", "/ai"))
        if match is None:
            raise PhoneReplyError("Phone AI token unavailable")
        self.token = match[1].decode("ascii")

    def api(self, body=None):
        return json.loads(self.request("GET" if body is None else "POST", "/api/ai", body))


def legacy_receipt(before, after, panes, question):
    old = pane_views(before)
    new = pane_views(after)
    old_ids = [(view.get("answer") or {}).get("id") for view in old.values()]
    receipt = {}
    for pane in panes:
        answer = new.get(pane, {}).get("answer") or {}
        ident = answer.get("id")
        if (answer.get("request_id") is not None or answer.get("question") != question
                or not isinstance(ident, str) or not ident
                or ident in old_ids or ident in receipt.values()):
            raise AskUnconfirmedError(f"Phone did not return a fresh Ask receipt for {pane}")
        receipt[pane] = ident
    return receipt


def check(phone, panes, question, timeout, *, sleep=time.sleep, monotonic=time.monotonic):
    try:
        phone.unlock()
        before = phone.api()
        missing = missing_ready(before, panes)
    except PhoneReplyError as exc:
        raise AskNotSentError(str(exc)) from None
    except API_ERRORS:
        raise AskNotSentError("Could not read phone AI readiness") from None
    if missing:
        raise AskNotSentError(f"Phone panes are unavailable: {', '.join(missing)}")
    if question is None:
        return
    version = before.get("request_id_version")
    legacy = version is None and before.get("request_id_epoch") is None
    if not legacy and (type(version) is not int or version not in (1, 2)):
        raise AskNotSentError("Phone advertised an unsupported request ID version")
    request_id = uuid.uuid4().hex
    body = {"action": "ask", "question": question, "panes": panes, "request_id": request_id}
    if version == 2:
        epoch = before.get("request_id_epoch")
        if not isinstance(epoch, str) or not re.fullmatch(r"[0-9a-f]{32}", epoch):
            raise AskNotSentError("Phone has no valid request epoch")
        body["request_id_epoch"] = epoch
    deadline = monotonic() + timeout
    try:
        snapshot = phone.api(body)
        receipt = None
        if legacy:
            views = pane_views(snapshot)
            if all((views.get(pane, {}).get("answer") or {}).get("request_id") is None for pane in panes):
                receipt = legacy_receipt(before, snapshot, panes, question)
    except AskUnconfirmedError:
        raise
    except API_ERRORS:
        raise AskUnconfirmedError("Phone did not confirm the Ask submission") from None
    while pending := pending_answers(snapshot, panes, request_id, question, receipt=receipt):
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
    except AskNotSentError as exc:
        error = f"Ask not sent: {exc}" if question is not None else str(exc)
    except (*API_ERRORS, subprocess.SubprocessError) as exc:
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
