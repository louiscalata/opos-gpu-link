# SPDX-License-Identifier: Apache-2.0
"""Owner-confirmed Play pairing over an injected, already selected transport."""

import secrets

import gpu_link_play_pair as pair


class EnrolmentError(ValueError):
    pass


class Enrolment:
    """One selected certificate and connection; send and save are injected callables."""

    def __init__(self, send, save):
        self.send = send
        self.save = save
        self.state = "idle"
        self.key = None
        self.nc = None
        self.np = None
        self.request_id = None
        self.local_match = False
        self.approved = False
        self.ready = False

    def start(self, instance_id, cert_fp, label, *, key=None, nc=None):
        if self.state != "idle":
            raise EnrolmentError("attempt active")
        try:
            pair._check("cert_fp", cert_fp, pair.SECRET_BYTES)
            pair.check_label(label)
            key = secrets.token_bytes(pair.SECRET_BYTES) if key is None else key
            nc = secrets.token_bytes(pair.SECRET_BYTES) if nc is None else nc
            c = pair.commitment(cert_fp, key, nc, label)
            self.instance_id = instance_id
            self.cert_fp = bytes(cert_fp)
            self.label = bytes(label)
            self.key = bytearray(key)
            self.nc = bytearray(nc)
            self.c = c
            self.state = "challenge"
            self.send("commit", (self.label, c))
        except Exception:
            self.cancel()
            raise

    def challenge(self, request_id, np):
        try:
            self._require("challenge")
            pair._check("request_id", request_id, pair.REQUEST_ID_BYTES)
            pair._check("np", np, pair.SECRET_BYTES)
            self.request_id = bytes(request_id)
            self.np = bytearray(np)
            self.state = "comparison"
            self.send("reveal", (bytes(self.key), bytes(self.nc)))
            return pair.display_code(pair.code_hash(self.cert_fp, self.key, self.nc, self.np, self.label))
        except Exception:
            self.cancel()
            raise

    def codes_match(self):
        try:
            self._require("comparison")
            self.local_match = True
            self._maybe_confirm()
        except Exception:
            self.cancel()
            raise

    def codes_do_not_match(self):
        self.cancel()

    def receive(self, step, tag):
        try:
            self._require("comparison" if step in ("phone-approved", "phone-declined") else
                          "phone-confirm" if step == "phone-confirm" else
                          "phone-ready" if step == "phone-ready" else "invalid")
            if not pair.verify_confirm_tag(tag, step, *self._tag_args()):
                raise EnrolmentError("tag mismatch")
            if step == "phone-declined":
                self.cancel()
            elif step == "phone-approved":
                if self.approved:
                    raise EnrolmentError("duplicate approval")
                self.approved = True
                self._maybe_confirm()
            elif step == "phone-confirm":
                self.save(self.cert_fp, self.instance_id, bytes(self.key), pair.VERSION.decode("ascii"))
                self.state = "phone-ready"
                self.send("companion-saved", pair.confirm_tag("companion-saved", *self._tag_args()))
            else:
                self.ready = True
                self.state = "complete"
                self._erase()
        except Exception:
            self.cancel()
            raise

    def _tag_args(self):
        return (self.key, self.cert_fp, self.request_id, self.c, self.nc, self.np, self.label)

    def _maybe_confirm(self):
        if self.local_match and self.approved:
            self.state = "phone-confirm"
            self.send("companion-confirm", pair.confirm_tag("companion-confirm", *self._tag_args()))

    def _require(self, state):
        if self.state != state:
            raise EnrolmentError("unexpected event")

    def _erase(self):
        for name in ("key", "nc", "np"):
            value = getattr(self, name)
            if value is not None:
                value[:] = b"\0" * len(value)
                setattr(self, name, None)
        self.request_id = None
        self.local_match = False
        self.approved = False

    def cancel(self):
        self._erase()
        self.ready = False
        self.state = "idle"
