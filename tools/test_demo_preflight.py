# SPDX-License-Identifier: Apache-2.0
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch

from demo_preflight import (
    build_check,
    completion_works,
    crash_grade,
    forward_ports,
    link_identity,
    listeners,
    mac_checks,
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


class MacPreflightTests(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(TemporaryDirectory())
        self.model = Path(directory) / "configured model.gguf"
        self.model.touch()

    def check_mac(self, command, owner=16, models=None):
        reads = {
            ("/bin/ps", "-axo", "pid=,ppid="): "15 1\n16 15\n",
            ("/usr/sbin/lsof", "-nP", "-iTCP", "-sTCP:LISTEN", "-Fpfn"):
                f"p{owner}\nn127.0.0.1:38400\n",
            ("/bin/ps", "-ww", "-p", str(owner), "-o", "command="): command,
        }
        replies = {
            "/health": '{"status":"ok"}',
            "/v1/models": models,
            "/v1/chat/completions": '{"choices":[{"message":{"content":"OK"}}]}',
        }
        row = Mock()
        with patch("demo_preflight.read") as read, patch("demo_preflight.http") as http:
            read.side_effect = lambda *args, **kwargs: (
                "\tstate = running\n\tpid = 15\n" if args[0] == "/bin/launchctl" else reads.get(args))
            http.side_effect = lambda port, path, *args: replies[path]
            mac_checks(row, 3, set(), str(self.model))
        return {call.args[0]: call.args[1:] for call in row.call_args_list}, http

    def test_protected_model_passes_and_completion_uses_rehearsal(self):
        rows, http = self.check_mac(f"llama-server -m {self.model} --api-key-file /private/key")
        self.assertEqual(rows["Mac model"][:2], ("PASS", f"model {self.model.name} loaded (key-protected server)"))
        self.assertEqual(rows["Mac completion"], (
            "WARN", "key-protected server: verify completion on the presentation phone",
            "On the presentation phone, send a short question. Verify that the MacBook row shows answer text and reaches Done.",
        ))
        self.assertEqual([call.args[1] for call in http.call_args_list], ["/health", "/v1/models"])

    def test_mismatched_model_path_fails(self):
        rows, http = self.check_mac(f"llama-server --model {self.model}.other")
        self.assertEqual(rows["Mac model"][:2], ("FAIL", "no verified loaded model"))
        self.assertEqual(rows["Mac completion"][0], "FAIL")
        self.assertEqual([call.args[1] for call in http.call_args_list], ["/health", "/v1/models"])

    def test_non_companion_listener_fails(self):
        rows, http = self.check_mac(f"llama-server -m {self.model}", owner=31)
        self.assertEqual(rows["Mac model"][:2], ("FAIL", "no verified loaded model"))
        self.assertEqual(rows["Mac completion"][0], "FAIL")
        http.assert_not_called()

    def test_listener_credentials_stay_out_of_report(self):
        rows, _ = self.check_mac(f"llama-server --model {self.model} --api-key SECRET123",
                                 models='{"error":"Unauthorized"}')
        self.assertEqual(rows["Mac model"][0], "PASS")
        self.assertNotIn("SECRET123", str(rows))

    def test_missing_model_file_fails(self):
        self.model.unlink()
        rows, _ = self.check_mac(f"llama-server -m {self.model}")
        self.assertEqual(rows["Mac model"][0], "FAIL")

    def test_public_model_still_gets_completion_probe(self):
        rows, http = self.check_mac(f"llama-server -m {self.model}", models='{"data":[{"id":"public"}]}')
        self.assertEqual(rows["Mac model"][:2], ("PASS", "model listed"))
        self.assertEqual(rows["Mac completion"][0], "PASS")
        self.assertEqual(http.call_args.args[1], "/v1/chat/completions")
        self.assertEqual(http.call_args.args[3]["model"], "public")


if __name__ == "__main__":
    unittest.main()
