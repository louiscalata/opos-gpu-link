# SPDX-License-Identifier: Apache-2.0
"""Publish a wireless listener hint using the platform DNS-SD daemon."""

import platform
import shutil
import subprocess

from gpu_link_worker import proto

SERVICE_TYPE = "_opos-gpulink-pc._tcp"


class Advertiser:
    def __init__(self, command=(), runner=subprocess.Popen):
        self.command = command
        self.runner = runner
        self.process = None

    def start(self, port):
        self.stop()
        if self.command:
            try:
                self.process = self.runner(
                    [*self.command, str(port), f"v={proto.PROTO}"],
                    stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                )
            except OSError:
                pass  # Manual address entry remains available.

    def stop(self):
        process, self.process = self.process, None
        if process is None:
            return
        if process.poll() is None:
            process.terminate()
        try:
            process.wait(timeout=1)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=1)


def system_advertiser(system=None, which=shutil.which, runner=subprocess.Popen):
    system = system or platform.system()
    service = ("OPOS GPU Link", SERVICE_TYPE)
    if system == "Darwin":
        return Advertiser(("/usr/bin/dns-sd", "-R", *service, "local."), runner)
    if system == "Linux" and (avahi := which("avahi-publish")):
        return Advertiser((avahi, "-s", *service), runner)
    return Advertiser(runner=runner)
