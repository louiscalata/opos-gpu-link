# SPDX-License-Identifier: Apache-2.0
"""Pure byte framing, signatures and message validation for GPU Link."""

from __future__ import annotations

import hashlib
import hmac
import json
import math
import re

LEGACY_PROTO = 1
PROTO = 2
CODE_PREFIX = b"opos-link-v1-code"
REQUEST_PREFIX = b"opos-link-v1"
REPLY_PREFIX = b"opos-link-v1-reply"
KEY_BYTES = 32
NONCE_BYTES = 12
EPOCH_BYTES = 16
LEASE_BYTES = 16
PC_ID_BYTES = 8
ENROL_BODY_LIMIT = 1024
STATUS_BODY_LIMIT = 2048
TEXT_BODY_LIMIT = 8192
WORK_REPLY_LIMIT = 65536
MAX_NOTEBOOK_CONTEXT_BYTES = 6000
NOTEBOOK_CONTEXT_HEADER = "X-Link-Notebook-Context"
MAX_QUESTION_BYTES = 4096
MAX_ANSWER_BYTES = 12288
MAX_WHOLE = 9007199254740991
NONCES_PER_PC = 4096
REWRITE_WORK = "/v1/rewrite/work?active="
REWRITE_RESULT = "/v1/rewrite/result"
REWRITE_TIMEOUT_MS = 8000
REWRITE_SLOTS = 4
REWRITE_BODY_LIMIT = 8192

_LABEL = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9 -]{0,22}[A-Za-z0-9])?")
_HEX = re.compile(r"[0-9a-f]*")
_WORK = re.compile(r"/v1/work\?wait=(0|[1-9]|1[0-9]|20)")
_LANE_WORK = re.compile(r"/v1/lanes/(g[1-3])/work\?wait=(0|[1-9]|1[0-9]|20)")
_LANE_STATUS = re.compile(r"/v1/lanes/(g[1-3])/status")
_TEXT = re.compile(r"/v1/runs/([0-9a-f]{32})/text")
_MODEL = re.compile(r"/v1/models/([0-9a-f]{64})")
_RANGE = re.compile(r"bytes=(0|[1-9][0-9]*)-(0|[1-9][0-9]*)")
_ERROR = re.compile(r"[a-z0-9_-]{1,32}")
_MODEL_ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9._/-]{0,127}")
_INTEGER = re.compile(r"0|[1-9][0-9]{0,15}")
_DECIMAL = re.compile(r"(0|[1-9][0-9]{0,5})\.[0-9]{1,3}")
_STATES = ("idle", "copying", "loading", "ready", "busy", "stopping", "error")
_ERROR_CODES = ("lease", "state", "text", "too_long", "rate", "range", "model", "request")


class ProtoError(ValueError):
    """A refused message, with its wire error code in ``code``."""

    def __init__(self, code: str) -> None:
        super().__init__(code)
        self.code = code


def frame(value: bytes) -> bytes:
    """Prefix a value with its unsigned four-byte big-endian length."""
    return len(value).to_bytes(4, "big") + value


def valid_label(label: object) -> bool:
    """Return whether a label meets the shared screen-label grammar."""
    return isinstance(label, str) and _LABEL.fullmatch(label) is not None


def code(pc_label: str, key: bytes) -> str:
    """Return the six-digit enrolment confirmation code."""
    digest = hashlib.sha256(frame(CODE_PREFIX) + frame(pc_label.encode("utf-8")) + frame(key)).digest()
    return f"{int.from_bytes(digest, 'big') % 1000000:06d}"


def pc_id(key: bytes) -> str:
    """Return the first eight bytes of the key hash as lowercase hex."""
    return hashlib.sha256(key).digest()[:PC_ID_BYTES].hex()


def unhex(value: object, size: int) -> bytes | None:
    """Decode only lowercase hexadecimal text of exactly ``size`` bytes."""
    if not isinstance(value, str) or len(value) != size * 2 or _HEX.fullmatch(value) is None:
        return None
    return bytes.fromhex(value)


def request_mac(key: bytes, epoch: bytes, method: str, target: str, range_value: str, nonce: bytes, body: bytes) -> str:
    """Sign the exact request bytes, including its target and range."""
    if (
        not isinstance(key, bytes)
        or len(key) != KEY_BYTES
        or not isinstance(epoch, bytes)
        or len(epoch) != EPOCH_BYTES
        or not isinstance(nonce, bytes)
        or len(nonce) != NONCE_BYTES
        or not isinstance(method, str)
        or method not in ("GET", "POST")
        or not isinstance(target, str)
        or not target.isascii()
        or not isinstance(range_value, str)
        or not range_value.isascii()
        or not isinstance(body, bytes)
    ):
        raise ProtoError("request")
    values = (
        REQUEST_PREFIX,
        epoch,
        method.encode("ascii"),
        target.encode("ascii"),
        range_value.encode("ascii"),
        nonce,
        hashlib.sha256(body).digest(),
    )
    return hmac.new(key, b"".join(frame(value) for value in values), hashlib.sha256).hexdigest()


def reply_mac(key: bytes, nonce: bytes, status: int, content_range: str, body: bytes | None) -> str:
    """Sign a reply, using an empty hash frame for a model file."""
    if (
        not isinstance(key, bytes)
        or len(key) != KEY_BYTES
        or not isinstance(nonce, bytes)
        or len(nonce) != NONCE_BYTES
        or type(status) is not int
        or not 100 <= status <= 599
        or not isinstance(content_range, str)
        or not content_range.isascii()
        or (body is not None and not isinstance(body, bytes))
        or (body is None and not ((status == 200 and not content_range) or (status == 206 and content_range)))
        or (body is not None and content_range)
    ):
        raise ProtoError("request")
    values = (
        REPLY_PREFIX,
        nonce,
        str(status).encode("ascii"),
        content_range.encode("ascii"),
        b"" if body is None else hashlib.sha256(body).digest(),
    )
    return hmac.new(key, b"".join(frame(value) for value in values), hashlib.sha256).hexdigest()


def same_mac(a: object, b: object) -> bool:
    """Compare two well-formed 64-character lowercase MACs in constant time."""
    if unhex(a, 32) is None or unhex(b, 32) is None:
        return False
    return hmac.compare_digest(a, b)


def dumps(obj: object) -> bytes:
    """Encode compact JSON as UTF-8, retaining non-ASCII characters."""
    pending = [(obj, 0)]
    while pending:
        value, depth = pending.pop()
        if type(value) is str:
            if any(ord(char) < 32 and char not in "\n\t" for char in value):
                raise ProtoError("text")
            try:
                value.encode("utf-8")
            except UnicodeEncodeError as err:
                raise ProtoError("text") from err
        elif type(value) in (dict, list):
            if depth >= 4:
                raise ProtoError("request")
            children = (child for pair in value.items() for child in pair) if type(value) is dict else value
            pending.extend((child, depth + 1) for child in children)
        elif type(value) is int:
            if not 0 <= value <= MAX_WHOLE:
                raise ProtoError("request")
        elif type(value) is float:
            _float(repr(value))
        elif value is not None and type(value) is not bool:
            raise ProtoError("request")
    try:
        return json.dumps(obj, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf-8")
    except (ValueError, TypeError) as err:
        raise ProtoError("request") from err


def _pairs(pairs: list[tuple[str, object]]) -> dict:
    result = {}
    for key, value in pairs:
        if key in result:
            raise ProtoError("request")
        result[key] = value
    return result


def _constant(value: str) -> None:
    raise ProtoError("request")


def _float(value: str) -> float:
    if _DECIMAL.fullmatch(value) is None:
        raise ProtoError("request")
    result = float(value)
    if not math.isfinite(result) or result > 100000:
        raise ProtoError("request")
    return result


def _int(value: str) -> int:
    if _INTEGER.fullmatch(value) is None or (len(value) == 16 and value > "9007199254740991"):
        raise ProtoError("request")
    return int(value)


def loads(raw: bytes, limit: int) -> dict:
    """Decode a size-bounded JSON object, rejecting duplicates and nonfinite numbers."""
    if not isinstance(raw, bytes) or type(limit) is not int or limit < 0:
        raise ProtoError("request")
    if len(raw) > limit:
        raise ProtoError("too_long")
    # Count containers before decoding, without relying on Python's recursion limit.
    depth = 0
    in_string = escaped = False
    for byte in raw:
        if in_string:
            if escaped:
                escaped = False
            elif byte == 92:
                escaped = True
            elif byte == 34:
                in_string = False
        elif byte == 34:
            in_string = True
        elif byte in (123, 91):
            depth += 1
            if depth > 4:
                raise ProtoError("request")
        elif byte in (125, 93):
            depth -= 1
    try:
        obj = json.loads(
            raw.decode("utf-8"), object_pairs_hook=_pairs, parse_constant=_constant, parse_int=_int, parse_float=_float
        )
    except (ValueError, RecursionError) as err:
        raise ProtoError("request") from err
    if not isinstance(obj, dict):
        raise ProtoError("request")
    return obj


def parse_target(method: str, target: str) -> tuple:
    """Validate the method and exact request target, returning its route values."""
    if not isinstance(method, str) or not isinstance(target, str):
        raise ProtoError("request")
    for verb, path, kind in (
        ("GET", "/v1/hello", "hello"),
        ("POST", "/v1/enrol", "enrol"),
        ("POST", "/v1/status", "status"),
        ("POST", "/v1/advertise", "advertise"),
        ("GET", "/v1/app-control", "app_control"),
        ("POST", REWRITE_RESULT, "rewrite_result"),
    ):
        if method == verb and target == path:
            return (kind,)
    if method == "GET":
        if target.startswith(REWRITE_WORK):
            active = target[len(REWRITE_WORK):].split(",") if target != REWRITE_WORK else []
            return ("rewrite_work", rewrite_leases(active))
        match = _LANE_WORK.fullmatch(target)
        if match:
            return ("lane_work", match[1], int(match[2]))
        match = _WORK.fullmatch(target)
        if match:
            return ("work", int(match[1]))
        match = _MODEL.fullmatch(target)
        if match:
            return ("model", match[1])
    if method == "POST":
        match = _LANE_STATUS.fullmatch(target)
        if match:
            return ("lane_status", match[1])
        match = _TEXT.fullmatch(target)
        if match:
            return ("text", bytes.fromhex(match[1]))
    raise ProtoError("request")


def parse_range(value: str, total: int) -> tuple[int, int]:
    """Validate one inclusive byte range against the model's total size."""
    if not isinstance(value, str) or type(total) is not int:
        raise ProtoError("range")
    match = _RANGE.fullmatch(value)
    if match is None:
        raise ProtoError("range")
    try:
        start, end = int(match[1]), int(match[2])
    except ValueError as err:
        raise ProtoError("range") from err
    if not start <= end < total:
        raise ProtoError("range")
    return start, end


def content_range(start: int, end: int, total: int) -> str:
    """Format the Content-Range value for an already validated byte range."""
    return f"bytes {start}-{end}/{total}"


def _keys(obj: dict, keys: tuple[str, ...]) -> None:
    if obj.keys() != set(keys):
        raise ProtoError("request")


def _whole(value: object) -> bool:
    return type(value) is int and 0 <= value <= MAX_WHOLE


def parse_enrol(raw: bytes) -> tuple[str, bytes]:
    """Validate an enrolment body and return its label and binary key."""
    obj = loads(raw, ENROL_BODY_LIMIT)
    _keys(obj, ("pc_label", "key"))
    key = unhex(obj["key"], KEY_BYTES)
    if not valid_label(obj["pc_label"]) or key is None:
        raise ProtoError("request")
    return obj["pc_label"], key


def _gpu(value: object) -> bool:
    if not isinstance(value, dict):
        return False
    _keys(value, ("name", "memory_mb", "driver"))
    for key, limit in (("name", 64), ("driver", 32)):
        text = value[key]
        if not isinstance(text, str) or len(text) > limit or any(not " " <= char <= "~" for char in text):
            return False
    return _whole(value["memory_mb"])


def parse_status(raw: bytes) -> dict:
    """Validate every status field, decoding a non-null lease to bytes."""
    obj = loads(raw, STATUS_BODY_LIMIT)
    fields = ("state", "lease", "copied", "total", "gpu", "tokens", "tps", "error")
    _keys(obj, fields + (("lead_label",) if "lead_label" in obj else ()))
    if obj.get("lead_label") is not None and not valid_model_label(obj["lead_label"]):
        raise ProtoError("request")
    if obj["state"] not in _STATES:
        raise ProtoError("request")
    if obj["lease"] is not None:
        lease = unhex(obj["lease"], LEASE_BYTES)
        if lease is None:
            raise ProtoError("request")
        obj["lease"] = lease
    for field in ("copied", "total", "tokens"):
        if obj[field] is not None and not _whole(obj[field]):
            raise ProtoError("request")
    copied, total = obj["copied"], obj["total"]
    if (copied is None) != (total is None) or (copied is not None and copied > total):
        raise ProtoError("request")
    if obj["gpu"] is not None and not _gpu(obj["gpu"]):
        raise ProtoError("request")
    tps = obj["tps"]
    if tps is not None and (type(tps) not in (int, float) or not 0 <= tps <= 100000):
        raise ProtoError("request")
    error = obj["error"]
    if error is not None and (not isinstance(error, str) or _ERROR.fullmatch(error) is None):
        raise ProtoError("request")
    if (error is not None) != (obj["state"] == "error"):
        raise ProtoError("request")
    return obj


def valid_model_id(value: object) -> bool:
    return isinstance(value, str) and _MODEL_ID.fullmatch(value) is not None


def valid_model_label(value: object) -> bool:
    """Use the advertised-model label grammar, distinct from a PC's label."""
    return (isinstance(value, str) and 1 <= len(value) <= 64
            and all(" " <= char <= "~" for char in value))


def parse_advertise(raw: bytes) -> list[dict]:
    """Validate an ordered, bounded description of additional PC models."""
    obj = loads(raw, STATUS_BODY_LIMIT)
    _keys(obj, ("models",))
    models = obj["models"]
    if not isinstance(models, list) or len(models) > 3:
        raise ProtoError("request")
    seen = set()
    for model in models:
        if not isinstance(model, dict):
            raise ProtoError("request")
        _keys(model, ("id", "label", "maker", "gpu"))
        ident = model["id"]
        if not valid_model_id(ident) or ident in seen:
            raise ProtoError("request")
        seen.add(ident)
        for field, limit in (("label", 64), ("maker", 32)):
            value = model[field]
            if not isinstance(value, str) or not value or len(value) > limit or any(not " " <= char <= "~" for char in value):
                raise ProtoError("request")
        if model["gpu"] is not None and not _gpu(model["gpu"]):
            raise ProtoError("request")
    return models


def parse_text(raw: bytes) -> dict:
    """Validate text-post fields and encode text; leave text policy to its store."""
    obj = loads(raw, TEXT_BODY_LIMIT)
    _keys(obj, ("offset", "text", "done", "finish"))
    if (
        not _whole(obj["offset"])
        or obj["offset"] > MAX_ANSWER_BYTES
        or not isinstance(obj["text"], str)
        or type(obj["done"]) is not bool
    ):
        raise ProtoError("request")
    if (obj["done"] and obj["finish"] not in ("stop", "length")) or (not obj["done"] and obj["finish"] is not None):
        raise ProtoError("request")
    try:
        data = obj["text"].encode("utf-8")
    except UnicodeEncodeError as err:
        raise ProtoError("text") from err
    return {"offset": obj["offset"], "data": data, "done": obj["done"], "finish": obj["finish"]}


def rewrite_leases(active: object) -> list[str]:
    if (not isinstance(active, list) or len(active) > REWRITE_SLOTS
            or any(unhex(lease, LEASE_BYTES) is None for lease in active)
            or len(set(active)) != len(active)):
        raise ProtoError("request")
    return active


def _rewrite_text(value: object, limit: int, *, blank: bool = False) -> str:
    if not isinstance(value, str):
        raise ProtoError("request")
    dumps(value)  # Check controls and valid UTF-8 before trimming.
    if len(value.encode("utf-8")) > limit:
        raise ProtoError("too_long")
    text = value.strip()
    if not text and not blank:
        raise ProtoError("text")
    return text


def rewrite_input(question: object, context: object) -> dict:
    return {
        "question": _rewrite_text(question, MAX_QUESTION_BYTES),
        "context": _rewrite_text(context, MAX_QUESTION_BYTES, blank=True),
    }


def rewrite_output(value: object) -> dict:
    if not isinstance(value, dict):
        raise ProtoError("request")
    _keys(value, ("question", "summary"))
    result = {
        "question": _rewrite_text(value["question"], 1024),
        "summary": _rewrite_text(value["summary"], 3072, blank=True),
    }
    if len(dumps(result)) > MAX_QUESTION_BYTES:
        raise ProtoError("too_long")
    return result


def parse_rewrite_work(value: dict) -> dict:
    _keys(value, ("work", "cancel"))
    rewrite_leases(value["cancel"])
    work = value["work"]
    if work is not None:
        if not isinstance(work, dict):
            raise ProtoError("request")
        _keys(work, ("request_id", "lease", "remaining_ms", "question", "context"))
        if (unhex(work["request_id"], LEASE_BYTES) is None or unhex(work["lease"], LEASE_BYTES) is None
                or not _whole(work["remaining_ms"]) or not 0 < work["remaining_ms"] <= REWRITE_TIMEOUT_MS):
            raise ProtoError("request")
        rewrite_input(work["question"], work["context"])
    return value


def parse_rewrite_result(raw: bytes) -> tuple[str, str, dict | None]:
    value = loads(raw, REWRITE_BODY_LIMIT)
    _keys(value, ("request_id", "lease", "result"))
    request_id, lease, result = value["request_id"], value["lease"], value["result"]
    if unhex(request_id, LEASE_BYTES) is None or unhex(lease, LEASE_BYTES) is None:
        raise ProtoError("request")
    return request_id, lease, None if result is None else rewrite_output(result)


def hello_body(label: str, epoch: bytes, *, proto_version: int = 1) -> bytes:
    """Encode a greeting; legacy callers retain the exact protocol-1 shape."""
    if type(proto_version) is not int or proto_version not in (1, PROTO):
        raise ProtoError("request")
    if not valid_label(label) or not isinstance(epoch, bytes) or len(epoch) != EPOCH_BYTES:
        raise ProtoError("request")
    return dumps({"proto": proto_version, "label": label, "epoch": epoch.hex()})


def app_control_body(key: str) -> bytes:
    """Encode the control key for the signed app-control reply."""
    if unhex(key, KEY_BYTES) is None:
        raise ProtoError("request")
    return dumps({"key": key})


def status_reply(cancel: bytes | None, *, proto_version: int = 1) -> bytes:
    """Include signed capability confirmation only for an opted-in peer."""
    if type(proto_version) is not int or proto_version not in (1, PROTO):
        raise ProtoError("request")
    if cancel is not None and (not isinstance(cancel, bytes) or len(cancel) != LEASE_BYTES):
        raise ProtoError("request")
    obj = {"cancel": None if cancel is None else cancel.hex()}
    if proto_version >= 2:
        obj["proto"] = proto_version
    return dumps(obj)


def _check_work_text(text: str, limit: int) -> None:
    if any(ord(char) < 32 and char not in "\n\t" for char in text):
        raise ProtoError("text")
    try:
        data = text.encode("utf-8")
    except UnicodeEncodeError as err:
        raise ProtoError("text") from err
    if len(data) > limit:
        raise ProtoError("too_long")


def check_notebook_context(context: object) -> None:
    if not isinstance(context, str):
        raise ProtoError("text")
    _check_work_text(context, MAX_NOTEBOOK_CONTEXT_BYTES)


def _encode_work(job: dict, notebook_context: str | None) -> bytes:
    if notebook_context is not None:
        check_notebook_context(notebook_context)
        if notebook_context.strip() and notebook_context != job["question"]:
            job["notebook_context"] = notebook_context
    raw = dumps(job)
    if len(raw) > WORK_REPLY_LIMIT:
        raise ProtoError("too_long")
    return raw


def work_reply(lease: bytes, model_sha256: str, question: str, partial: str,
               *, notebook_context: str | None = None) -> bytes:
    """Encode work, refusing a reply larger than the raw wire limit."""
    if (
        not isinstance(lease, bytes)
        or len(lease) != LEASE_BYTES
        or unhex(model_sha256, 32) is None
        or not isinstance(question, str)
        or not isinstance(partial, str)
    ):
        raise ProtoError("request")
    _check_work_text(question, MAX_QUESTION_BYTES)
    _check_work_text(partial, MAX_ANSWER_BYTES)
    return _encode_work(
        {"lease": lease.hex(), "model_sha256": model_sha256, "question": question, "partial": partial},
        notebook_context,
    )


def extra_work_reply(lease: bytes, model_id: str, question: str, partial: str,
                     *, notebook_context: str | None = None) -> bytes:
    """Offer one additional lane without claiming a phone model-file hash."""
    if not valid_model_id(model_id):
        raise ProtoError("request")
    work_reply(lease, "0" * 64, question, partial)  # Reuse the same text and lease bounds.
    return _encode_work(
        {"lease": lease.hex(), "model_id": model_id, "question": question, "partial": partial},
        notebook_context,
    )


def text_reply(acked: int) -> bytes:
    """Encode the acknowledged answer-byte offset."""
    if not _whole(acked) or acked > MAX_ANSWER_BYTES:
        raise ProtoError("request")
    return dumps({"acked": acked})


def stored_reply(stored: int) -> bytes:
    """Encode the stored answer-byte count after a conflict or overflow."""
    if not _whole(stored) or stored > MAX_ANSWER_BYTES:
        raise ProtoError("request")
    return dumps({"stored": stored})


def error_reply(code: str) -> bytes:
    """Encode a protocol error body."""
    if not isinstance(code, str) or code not in _ERROR_CODES:
        raise ProtoError("request")
    return dumps({"error": code})
