# SPDX-License-Identifier: Apache-2.0
import unittest

from demo_preflight import (
    build_check,
    completion_works,
    crash_grade,
    forward_ports,
    link_identity,
    listeners,
    ntp_bounds,
    process_family,
    usb_ready,
)


class DemoPreflightParsingTests(unittest.TestCase):
    def test_usb_requires_online_usb_transport(self):
        listing = ("List of devices attached\n"
                   "flip device usb:1 model:SM_F741U1\n"
                   "fold unauthorized usb:2\n"
                   "wifi device model:SM_F971U\n")
        self.assertTrue(usb_ready(listing, "flip"))
        self.assertFalse(usb_ready(listing, "fold"))
        self.assertFalse(usb_ready(listing, "wifi"))
        self.assertFalse(usb_ready(None, "flip"))

    def test_forward_matches_serial_and_destination(self):
        listing = "flip tcp:58253 tcp:8767\nfold tcp:62961 tcp:8767\nflip tcp:23123 tcp:8765\n"
        self.assertEqual(forward_ports(listing, "flip"), [58253])
        self.assertEqual(forward_ports(listing, "fold"), [62961])
        self.assertEqual(forward_ports(listing, "absent"), [])

    def test_build_requires_current_main_and_matching_installed_bytes(self):
        main = "a" * 40
        digest = "b" * 64
        self.assertEqual(build_check(main, main, digest, digest), "main aaaaaaaa verified")
        self.assertIn("unavailable", build_check("", main, digest, digest))
        self.assertIn("required", build_check(main, "", "", digest))
        self.assertIn("differs from main", build_check(main, "c" * 40, digest, digest))
        self.assertIn("differs from reference", build_check(main, main, digest, "d" * 64))
        self.assertIn("unreadable", build_check(main, main, digest, None))

    def test_crash_buffer_targets_gpu_link(self):
        self.assertEqual(crash_grade(None)[0], "FAIL")
        self.assertEqual(crash_grade("Process: os.opos.launcher, PID: 5")[0], "FAIL")
        self.assertEqual(crash_grade(">>> os.opos.launcher:renderer <<<")[0], "FAIL")
        self.assertEqual(crash_grade("Process: os.opos.launcher.dev, PID: 5")[0], "PASS")

    def test_listener_and_process_ownership(self):
        self.assertEqual(list(listeners("p15\nf1\nn127.0.0.1:38400\np21\nf3\nn[::1]:55000\n")),
                         [(15, 38400), (21, 55000)])
        self.assertEqual(process_family(" 16 15\n 15  1\n 21 16\n 31 1\n", 15), {15, 16, 21})

    def test_link_identity_and_completion_require_application_payload(self):
        self.assertIsNone(link_identity('{"status":"ok"}'))
        self.assertEqual(link_identity('{"proto":1,"epoch":"abc","label":"Flip"}'), (1, "abc", "Flip"))
        self.assertTrue(completion_works('{"choices":[{"message":{"content":"OK"}}]}'))
        for body in (None, "[]", '{"choices":[]}', '{"choices":[{"message":{"content":" "}}]}'):
            self.assertFalse(completion_works(body))

    def test_ntp_offset_and_uncertainty(self):
        self.assertEqual(ntp_bounds("+0.001932 +/- 0.015214 server address\n"), (0.001932, 0.015214))
        self.assertEqual(ntp_bounds("-0.50 +/- 0.10 server address\n"), (-0.5, 0.1))
        self.assertIsNone(ntp_bounds("timed out"))


if __name__ == "__main__":
    unittest.main()
