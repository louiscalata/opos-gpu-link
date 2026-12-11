# SPDX-License-Identifier: Apache-2.0
"""Private rewrite state, serialized by the GPU Link service lock."""

from dataclasses import dataclass

from opos import gpu_link_proto as proto

_LIVE_SECONDS = 2.5
_RETAIN_SECONDS = 60
_MAX_JOBS = 256


@dataclass
class _Job:
    deadline: float
    prompt: dict | None
    state: str = "queued"
    lease: str | None = None
    epoch: bytes | None = None
    result: dict | None = None

    def end(self, state: str, result: dict | None = None) -> None:
        self.state, self.result = state, result
        self.prompt = self.lease = self.epoch = None


class RewriteJobs:
    def __init__(self) -> None:
        self.jobs: dict[str, _Job] = {}
        self.last_poll: tuple[bytes, float] | None = None

    def clear(self) -> None:
        self.jobs.clear()
        self.last_poll = None

    def sweep(self, now: float, epoch: bytes) -> None:
        for request_id, job in list(self.jobs.items()):
            if now >= job.deadline + _RETAIN_SECONDS:
                del self.jobs[request_id]
            elif now >= job.deadline and job.state in ("queued", "running", "done"):
                job.end("expired")
            elif job.state == "running" and job.epoch != epoch:
                job.end("failed")

    def action(self, action: str, request_id: str, data: dict, now: float, epoch: bytes) -> dict:
        self.sweep(now, epoch)
        job = self.jobs.get(request_id)
        if job is None and action in ("rewrite_enqueue", "rewrite_cancel") and len(self.jobs) < _MAX_JOBS:
            job = self._new_job(action, data, now, epoch)
            self.jobs[request_id] = job
        if job is None:
            return {"request_id": request_id, "state": "unavailable" if action == "rewrite_enqueue" else "missing"}
        if action == "rewrite_cancel" and job.state in ("queued", "running", "done"):
            job.end("cancelled")
        reply = {"request_id": request_id, "state": job.state}
        if job.result is not None:
            reply["result"] = job.result.copy()
        return reply

    def _new_job(self, action: str, data: dict, now: float, epoch: bytes) -> _Job:
        deadline = now + proto.REWRITE_TIMEOUT_MS / 1000
        if action == "rewrite_cancel":
            return _Job(deadline, None, "cancelled")
        if (self.last_poll is None or self.last_poll[0] != epoch or now - self.last_poll[1] >= _LIVE_SECONDS):
            return _Job(deadline, None, "unavailable")
        return _Job(deadline, proto.rewrite_input(data.get("question"), data.get("context", "")))

    def offer(self, active: list[str], now: float, epoch: bytes, rand) -> dict:
        self.sweep(now, epoch)
        self.last_poll = epoch, now
        leases = {job.lease for job in self.jobs.values() if job.state == "running"}
        reply = {"work": None, "cancel": [lease for lease in active if lease not in leases]}
        if max(len(leases), len(active)) >= proto.REWRITE_SLOTS:
            return reply
        for request_id, job in self.jobs.items():
            if job.state != "queued":
                continue
            remaining_ms = int((job.deadline - now) * 1000)
            if remaining_ms <= 0:
                job.end("expired")
                continue
            job.state, job.lease, job.epoch = "running", rand(proto.LEASE_BYTES).hex(), epoch
            reply["work"] = dict(job.prompt, request_id=request_id, lease=job.lease, remaining_ms=remaining_ms)
            job.prompt = None
            break
        return reply

    def finish(self, request_id: str, lease: str, result: dict | None, now: float, epoch: bytes) -> bool:
        self.sweep(now, epoch)
        job = self.jobs.get(request_id)
        if job is None or job.state != "running" or job.lease != lease or job.epoch != epoch:
            return False
        job.end("done" if result is not None else "failed", result)
        return True
