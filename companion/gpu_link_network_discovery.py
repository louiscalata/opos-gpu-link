# SPDX-License-Identifier: Apache-2.0
"""Filter untrusted, already resolved phone discovery hints."""
from __future__ import annotations

import ipaddress
from dataclasses import dataclass

PRIVATE_IPV4 = tuple(map(ipaddress.ip_network,
                         ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")))
ULA = ipaddress.ip_network("fc00::/7")


@dataclass(frozen=True)
class LocalSubnet:
    network: str
    interface: str
    transport: str  # "wifi" or "usb_tether"
    index: int | None = None


@dataclass(frozen=True)
class BrowseResult:
    name: str
    txt: dict[bytes, bytes]
    addresses: tuple[str, ...]
    port: int


@dataclass(frozen=True)
class Responder:
    name: str
    version: bytes
    instance_id: bytes
    address: str
    port: int
    interface: str


def _scope_matches(scope: str | None, local: LocalSubnet) -> bool:
    return scope == local.interface or (local.index is not None and scope == str(local.index))


def eligible_address(value: str, subnets: tuple[LocalSubnet, ...]) -> str | None:
    """Return the matching local interface, or refuse the resolved address."""
    try:
        address = ipaddress.ip_address(value)
    except ValueError:
        return None
    if address.is_unspecified or address.is_multicast or address.is_loopback:
        return None
    if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped:
        return None
    scope = getattr(address, "scope_id", None)
    matches = []
    for local in subnets:
        try:
            network = ipaddress.ip_network(local.network, strict=False)
        except ValueError:
            continue
        if address.version != network.version or address not in network:
            continue
        if address.is_link_local and not _scope_matches(scope, local):
            continue
        matches.append(local)
    if len({local.interface for local in matches}) != 1:
        return None
    for local in matches:
        if address.is_link_local:
            if local.transport == "usb_tether":
                return local.interface
        elif scope is None and local.transport in ("wifi", "usb_tether"):
            if ((address.version == 4 and any(address in block for block in PRIVATE_IPV4))
                    or (address.version == 6 and address in ULA)):
                return local.interface
    return None


def filter_responders(results: tuple[BrowseResult, ...], subnets: tuple[LocalSubnet, ...],
                      *, version_key: bytes, instance_key: bytes,
                      expected_version: bytes) -> list[Responder]:
    """List candidates for owner selection; names are unverified and need safe UI rendering."""
    candidates = []
    seen = set()
    for result in results:
        version = result.txt.get(version_key)
        instance_id = result.txt.get(instance_key)
        if (version != expected_version or not isinstance(instance_id, bytes)
                or not instance_id or len(instance_id) > 255
                or type(result.port) is not int or not 1 <= result.port <= 65535):
            continue
        for address in result.addresses:
            interface = eligible_address(address, subnets)
            if interface is not None:
                candidate = Responder(result.name, version, instance_id,
                                      address, result.port, interface)
                if candidate not in seen:
                    seen.add(candidate)
                    candidates.append(candidate)
    return candidates
