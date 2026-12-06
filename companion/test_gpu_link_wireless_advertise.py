# SPDX-License-Identifier: Apache-2.0
import unittest
from unittest.mock import Mock

from gpu_link_network_discovery import LocalSubnet
from gpu_link_wireless_advertise import SERVICE_TYPE, system_advertiser
from gpu_link_wireless_listener import Binding, WirelessListener
from opos import gpu_link_proto as proto


class AdvertiserTest(unittest.TestCase):
    def test_mac_starts_stops_and_registers_again_when_binding_changes(self):
        first, second = Mock(), Mock()
        first.poll.return_value = second.poll.return_value = None
        runner = Mock(side_effect=[first, second])
        advertiser = system_advertiser("Darwin", runner=runner)
        listener = WirelessListener(Mock(), Mock(), "Studio computer", Mock(), advertiser, port=0, loopback=True)
        self.addCleanup(listener.close)
        initial = Binding("127.0.0.1", LocalSubnet("127.0.0.1/32", "test", "wifi"))
        updated = Binding("127.0.0.1", LocalSubnet("127.0.0.0/8", "test", "wifi"))
        listener.poll(initial)
        first_port = listener.listener.getsockname()[1]
        listener.poll(initial)
        self.assertEqual(runner.call_count, 1)
        listener.poll(updated)
        second_port = listener.listener.getsockname()[1]
        first.terminate.assert_called_once()
        first.wait.assert_called_once()
        calls = [call.args[0] for call in runner.call_args_list]
        self.assertEqual(calls, [
            ["/usr/bin/dns-sd", "-R", "OPOS GPU Link", SERVICE_TYPE, "local.", str(port), f"v={proto.PROTO}"]
            for port in (first_port, second_port)
        ])
        listener.poll(None)
        second.terminate.assert_called_once()
        second.wait.assert_called_once()
        self.assertIsNone(listener.listener)

    def test_linux_avahi_or_manual_address_fallback(self):
        runner = Mock()
        advertiser = system_advertiser("Linux", which=lambda _: "/usr/bin/avahi-publish", runner=runner)
        advertiser.start(47867)
        self.assertEqual(runner.call_args.args[0],
                         ["/usr/bin/avahi-publish", "-s", "OPOS GPU Link", SERVICE_TYPE, "47867", f"v={proto.PROTO}"])
        runner.reset_mock()
        advertiser = system_advertiser("Linux", which=lambda _: None, runner=runner)
        advertiser.start(47867)
        advertiser.stop()
        runner.assert_not_called()
