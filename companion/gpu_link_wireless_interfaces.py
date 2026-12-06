# SPDX-License-Identifier: Apache-2.0
"""Read interface addresses and select a non-overlapping Wi-Fi binding."""

from __future__ import annotations

import ipaddress
import json
import platform
import re
import subprocess
from pathlib import Path

from gpu_link_network_discovery import LocalSubnet
from gpu_link_wireless_listener import Binding


def mac_addresses(output):
    interface = None
    for line in output.splitlines():
        if not line.startswith(("\t", " ")):
            match = re.match(r"([^:]+): flags=\w+<([^>]+)>", line)
            interface = (match[1] if match and "UP" in match[2].split(",")
                         and "LOOPBACK" not in match[2].split(",") else None)
        elif interface:
            fields = line.split()
            if len(fields) >= 4 and fields[0] == "inet" and fields[2] == "netmask":
                mask = str(ipaddress.IPv4Address(int(fields[3], 16)))
                yield interface, ipaddress.ip_interface(f"{fields[1]}/{mask}")
            elif len(fields) >= 4 and fields[0] == "inet6" and fields[2] == "prefixlen":
                yield interface, ipaddress.ip_interface(f"{fields[1].split('%')[0]}/{fields[3]}")


def linux_addresses(output):
    for row in json.loads(output):
        if "UP" in row["flags"] and "LOOPBACK" not in row["flags"]:
            for address in row.get("addr_info", []):
                if address["family"] in ("inet", "inet6"):
                    yield row["ifname"], ipaddress.ip_interface(f"{address['local']}/{address['prefixlen']}")


def select_binding(interface, addresses):
    candidates = []
    addresses = list(addresses)
    for device, address in addresses:
        if device != interface:
            continue
        network = address.network
        if any(other != device and network.version == peer.version and network.overlaps(peer.network)
               for other, peer in addresses):
            continue
        binding = Binding(str(address.ip), LocalSubnet(str(network), interface, "wifi"))
        if binding.eligible():
            candidates.append((network.version, int(address.ip), binding))
    return min(candidates, key=lambda candidate: candidate[:2])[-1] if candidates else None


class InterfacePoll:
    def __init__(self, interface, system=None, runner=subprocess.run, sys_net=Path("/sys/class/net")):
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*", interface):
            raise ValueError("Invalid Wi-Fi interface name")
        self.interface = interface
        self.system = system or platform.system()
        self.runner = runner
        self.sys_net = sys_net
        if self.system not in ("Darwin", "Linux"):
            raise ValueError("Wireless interface selection requires macOS or Linux")

    def _read(self, *command):
        return self.runner(command, capture_output=True, text=True, check=True, timeout=2).stdout

    def __call__(self):
        try:
            if self.system == "Darwin":
                ports = self._read("/usr/sbin/networksetup", "-listallhardwareports")
                wifi = re.findall(r"^Hardware Port: (?:Wi-Fi|AirPort)\nDevice: (\S+)$", ports, re.M)
                if self.interface in wifi:
                    return select_binding(self.interface, mac_addresses(self._read("/sbin/ifconfig", "-a")))
            elif any((self.sys_net / self.interface / flag).is_dir() for flag in ("wireless", "phy80211")):
                return select_binding(self.interface, linux_addresses(self._read("ip", "-j", "address", "show")))
        except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError):
            pass
        return None
