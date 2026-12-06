# SPDX-License-Identifier: Apache-2.0
import unittest

from gpu_link_network_discovery import BrowseResult, LocalSubnet, Responder, eligible_address, filter_responders

WIFI = LocalSubnet("192.168.4.0/24", "en0", "wifi")
USB = LocalSubnet("fe80::/64", "usb0", "usb_tether", 5)
SUBNETS = (WIFI, USB, LocalSubnet("fd12:3456::/64", "en0", "wifi"),
           LocalSubnet("10.42.0.0/24", "usb0", "usb_tether"))


class NetworkDiscoveryTests(unittest.TestCase):
    def test_private_addresses_require_local_wifi_or_tether_prefix(self):
        for address in ("192.168.4.8", "fd12:3456::8", "10.42.0.1"):
            with self.subTest(address=address):
                self.assertEqual(eligible_address(address, SUBNETS),
                                 "usb0" if address == "10.42.0.1" else "en0")
        for address in ("192.168.5.8", "10.43.0.1", "fd12:3457::8", "172.16.1.1"):
            with self.subTest(address=address):
                self.assertIsNone(eligible_address(address, SUBNETS))

    def test_refuses_non_private_and_invalid_addresses(self):
        for address in ("0.0.0.0", "::", "224.0.0.1", "ff02::1", "127.0.0.1", "::1",
                        "8.8.8.8", "2001:4860::1", "example.local", "::ffff:192.168.4.8"):
            with self.subTest(address=address):
                self.assertIsNone(eligible_address(address, (
                    LocalSubnet("0.0.0.0/0", "en1", "wifi"),
                    LocalSubnet("::/0", "en1", "wifi"))))

    def test_link_local_requires_usb_interface_scope(self):
        overlapping = SUBNETS + (LocalSubnet("fe80::/64", "en0", "wifi", 3),)
        self.assertEqual(eligible_address("fe80::8%usb0", overlapping), "usb0")
        self.assertEqual(eligible_address("fe80::8%5", overlapping), "usb0")
        for address in ("fe80::8", "fe80::8%en0", "fe80::8%3", "fe80::8%6", "169.254.1.2"):
            with self.subTest(address=address):
                self.assertIsNone(eligible_address(address, overlapping))

    def test_disallowed_transports_scopes_and_overlaps(self):
        self.assertIsNone(eligible_address("fe80::8%en0", (
            LocalSubnet("fe80::/64", "en0", "wifi", 3),)))
        self.assertIsNone(eligible_address("192.168.4.8", (
            LocalSubnet("192.168.4.0/24", "tun0", "vpn"),)))
        self.assertIsNone(eligible_address("fd12:3456::8%en0", SUBNETS))
        self.assertIsNone(eligible_address("192.168.4.8", SUBNETS + (
            LocalSubnet("192.168.4.0/24", "usb0", "usb_tether"),)))

    def test_txt_ignores_other_keys_and_lists_all_responders(self):
        records = (BrowseResult("same", {b"v": b"1", b"id": b"same", b"label": b"forged"},
                                ("192.168.4.8",), 8767),
                   BrowseResult("same", {b"v": b"1", b"id": b"same", b"pin": b"forged"},
                                ("192.168.4.9",), 8767))
        found = filter_responders(records, SUBNETS, version_key=b"v", instance_key=b"id",
                                  expected_version=b"1")
        self.assertEqual(found, [Responder("same", b"1", b"same", "192.168.4.8", 8767, "en0"),
                                 Responder("same", b"1", b"same", "192.168.4.9", 8767, "en0")])

    def test_malformed_metadata_and_unsafe_resolutions_are_refused(self):
        records = (BrowseResult("a", {b"v": b"2", b"id": b"x"}, ("192.168.4.8",), 8767),
                   BrowseResult("b", {b"v": b"1"}, ("192.168.4.8",), 8767),
                   BrowseResult("c", {b"v": b"1", b"id": b""}, ("192.168.4.8",), 8767),
                   BrowseResult("d", {b"v": b"1", b"id": b"x"}, ("8.8.8.8",), 8767),
                   BrowseResult("e", {b"v": b"1", b"id": b"x"}, ("192.168.4.8",), 0),
                   BrowseResult("f", {b"v": b"1", b"id": b"x" * 256}, ("192.168.4.8",), 8767),
                   BrowseResult("g", {b"v": b"1", b"id": "x"}, ("192.168.4.8",), 8767),
                   BrowseResult("h", {b"v": b"1", b"id": None}, ("192.168.4.8",), 8767),
                   BrowseResult("i", {b"v": b"1", b"id": b"x"}, ("192.168.4.8",), 65536),
                   BrowseResult("j", {b"v": b"1", b"id": b"x"}, ("192.168.4.8",), "8767"),
                   BrowseResult("k", {b"v": b"1", b"id": b"x"}, ("192.168.4.8",), True))
        self.assertEqual(filter_responders(records, SUBNETS, version_key=b"v",
                                           instance_key=b"id", expected_version=b"1"), [])

    def test_metadata_boundaries_and_mixed_addresses(self):
        records = (BrowseResult("edge", {b"v": b"1", b"id": b"x" * 255},
                                ("8.8.8.8", "192.168.4.8", "192.168.4.8"), 65535),
                   BrowseResult("low", {b"v": b"1", b"id": b"x"},
                                ("10.42.0.1",), 1))
        self.assertEqual(filter_responders(records, SUBNETS, version_key=b"v",
                                           instance_key=b"id", expected_version=b"1"),
                         [Responder("edge", b"1", b"x" * 255, "192.168.4.8", 65535, "en0"),
                          Responder("low", b"1", b"x", "10.42.0.1", 1, "usb0")])
