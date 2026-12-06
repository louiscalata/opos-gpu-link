# SPDX-License-Identifier: Apache-2.0
import unittest
from unittest.mock import Mock

from gpu_link_wireless_interfaces import InterfacePoll, linux_addresses, select_binding


class InterfacePollTest(unittest.TestCase):
    def test_mac_uses_only_selected_wifi_and_tracks_renumbering(self):
        runner = Mock()
        runner.side_effect = [
            Mock(stdout="Hardware Port: Wi-Fi\nDevice: en1\n\nHardware Port: Ethernet\nDevice: en0\n"),
            Mock(stdout="en1: flags=8863<UP,RUNNING>\n\tinet 192.168.8.2 netmask 0xffffff00\n"),
            Mock(stdout="Hardware Port: Wi-Fi\nDevice: en1\n"),
            Mock(stdout="en1: flags=8863<UP,RUNNING>\n\tinet 192.168.9.2 netmask 0xffffff00\n"),
            Mock(stdout="Hardware Port: Ethernet\nDevice: en1\n"),
        ]
        poll = InterfacePoll("en1", "Darwin", runner=runner)
        self.assertEqual(poll().address, "192.168.8.2")
        self.assertEqual(poll().address, "192.168.9.2")
        self.assertIsNone(poll())

    def test_linux_overlap_refused_and_ula_selected(self):
        addresses = list(linux_addresses("""[
          {"flags":["UP"],"ifname":"wlan0","addr_info":[
            {"family":"inet","local":"192.168.7.30","prefixlen":24},
            {"family":"inet6","local":"fd00::a","prefixlen":64},
            {"family":"inet6","local":"fe80::a","prefixlen":64}]},
          {"flags":["UP"],"ifname":"vpn0","addr_info":[
            {"family":"inet","local":"192.168.7.1","prefixlen":24}]}]"""))
        self.assertEqual(select_binding("wlan0", addresses).address, "fd00::a")
        self.assertIsNone(select_binding("wlan0", [row for row in addresses if str(row[1].ip) != "fd00::a"]))
