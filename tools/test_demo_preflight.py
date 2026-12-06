# SPDX-License-Identifier: Apache-2.0
import os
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
    package_update_time,
    phone_targets,
    probe_phone,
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

    def test_phone_targets_follow_the_installed_agent(self):
        args = ["--serial", "replacement1", "--serial", "replacement2"]
        self.assertEqual(phone_targets(args),
                         [("Phone 1", "replacement1"), ("Phone 2", "replacement2")])
        for invalid in ([], args[:2], args[:2] * 2, args + ["--serial"],
                        ["--serial", "--port", "--serial", "replacement2"]):
            self.assertEqual(phone_targets(invalid), [])

    def test_forward_matches_serial_and_destination(self):
        listing = "flip tcp:58253 tcp:8767\nfold tcp:62961 tcp:8767\nflip tcp:23123 tcp:8765\n"
        self.assertEqual(forward_ports(listing, "flip"), [58253])
        self.assertEqual(forward_ports(listing, "fold"), [62961])
        self.assertEqual(forward_ports(listing, "absent"), [])

    def test_build_requires_trusted_receipt_and_matching_installed_bytes(self):
        main = "a" * 40
        digest = "b" * 64
        self.assertEqual(build_check(main, main, digest, digest)[0], "PASS")
        self.assertEqual(build_check("", main, digest, digest)[0], "WARN")
        self.assertEqual(build_check(main, "c" * 40, digest, digest)[0], "WARN")
        for upstream in ("", "c" * 40, main):
            self.assertEqual(build_check(upstream, main, digest, "d" * 64)[0], "FAIL")
            self.assertEqual(build_check(upstream, main, digest, None)[0], "FAIL")
        self.assertEqual(build_check(main, "", "", digest)[0], "FAIL")

    def test_crash_buffer_targets_gpu_link(self):
        self.assertEqual(crash_grade(None)[0], "FAIL")
        self.assertEqual(crash_grade("Process: os.opos.launcher, PID: 5")[0], "FAIL")
        self.assertEqual(crash_grade(">>> os.opos.launcher:renderer <<<")[0], "FAIL")
        self.assertEqual(crash_grade("Process: os.opos.launcher.dev, PID: 5")[0], "PASS")

    def test_only_crashes_before_the_current_install_are_warnings(self):
        installed_at = package_update_time("    lastUpdateTime=2026-12-03 09:17:00\n")
        self.assertEqual(installed_at, "2026-12-03 09:17:00")
        old = "2026-12-02 09:12:11.470 Process: os.opos.launcher, PID: 5"
        new = "2026-12-03 09:17:00.101 Process: os.opos.launcher, PID: 8"
        self.assertEqual(crash_grade(old, installed_at)[0], "WARN")
        self.assertEqual(crash_grade(f"{old}\n{new}", installed_at)[0], "FAIL")
        self.assertEqual(crash_grade("Process: os.opos.launcher, PID: 5", installed_at)[0], "FAIL")
        self.assertEqual(crash_grade(old, None)[0], "FAIL")

    def test_each_phone_must_report_g1_ready_in_two_model_preflight(self):
        snapshots = {
            "FIRST": '{"models":[{"pane":"g1","ready":true}]}',
            "SECOND": '{"models":[{"pane":"g1","ready":false}]}',
        }

        def adb(_flag, serial, *args):
            if "GET /api/ai" in args[-1]:
                return "HTTP/1.1 200 OK\n\n" + snapshots[serial]
            return None

        row = Mock()
        for serial in snapshots:
            probe_phone(adb, "", serial, serial, ("", "", ""), row, check_extra=True)
        reports = {call.args[0]: call.args[1:3] for call in row.call_args_list}
        self.assertEqual(reports["FIRST g1"], ("PASS", "g1 ready"))
        self.assertEqual(reports["SECOND g1"], ("FAIL", "g1 is unavailable"))
        snapshots["SECOND"] = '{"models":[]}'
        row.reset_mock()
        probe_phone(adb, "", "SECOND", "SECOND", ("", "", ""), row, check_extra=True)
        self.assertIn(("SECOND g1", "FAIL", "g1 is missing"),
                      [call.args[:3] for call in row.call_args_list])

    def test_listener_and_process_ownership(self):
        self.assertEqual(list(listeners("p15\nf1\nn127.0.0.1:38400\np21\nf3\nn[::1]:55000\n")),
                         [(15, 38400), (21, 55000)])
        self.assertEqual(process_family(" 16 15\n 15  1\n 21 16\n 31 1\n", 15), {15, 16, 21})

    def test_link_identity_and_completion_require_application_payload(self):
        self.assertIsNone(link_identity('{"status":"ok"}'))
        epoch = "a" * 32
        for version in (1, 2):
            self.assertEqual(link_identity(f'{{"proto":{version},"epoch":"{epoch}","label":"Flip"}}'),
                             (version, epoch, "Flip"))
        self.assertIsNone(link_identity(f'{{"proto":3,"epoch":"{epoch}","label":"Flip"}}'))
        self.assertIsNone(link_identity('{"proto":2,"epoch":"abc","label":"Flip"}'))
        self.assertIsNone(link_identity(f'{{"proto":2,"epoch":"{epoch}","label":""}}'))
        self.assertTrue(completion_works('{"choices":[{"message":{"content":"OK"}}]}'))
        for body in (None, "[]", '{"choices":[]}', '{"choices":[{"message":{"content":" "}}]}'):
            self.assertFalse(completion_works(body))

    def test_ntp_offset_and_uncertainty(self):
        self.assertEqual(ntp_bounds("+0.001932 +/- 0.015214 server address\n"), (0.001932, 0.015214))
        self.assertEqual(ntp_bounds("-0.50 +/- 0.10 server address\n"), (-0.5, 0.1))
        self.assertIsNone(ntp_bounds("timed out"))


@unittest.skipIf(os.name == "nt", "macOS preflight requires POSIX user IDs and filesystem statistics")
class MacPreflightTests(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(TemporaryDirectory())
        self.model = Path(directory) / "configured model.gguf"
        self.model.touch()

    def check_mac(self, command, owner=16, models=None, second=None, second_owner=17):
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
            expected_second = self.model.with_name("bolt.gguf")
            expected_second.touch()
            if second:
                reads[("/bin/ps", "-axo", "pid=,ppid=")] += "17 15\n"
                reads[("/usr/sbin/lsof", "-nP", "-iTCP", "-sTCP:LISTEN", "-Fpfn")] += (
                    f"p{second_owner}\nn127.0.0.1:38402\n")
                reads[("/bin/ps", "-ww", "-p", str(second_owner), "-o", "command=")] = (
                    f"llama-server -m {second}")
            http.side_effect = lambda port, path, *args: replies[path]
            mac_checks(row, 3, set(), str(self.model), str(expected_second) if second is not None else "")
        return {call.args[0]: call.args[1:] for call in row.call_args_list}, http

    def test_protected_model_passes_and_completion_uses_rehearsal(self):
        rows, http = self.check_mac(f"llama-server -m {self.model} --api-key-file /private/key")
        self.assertEqual(rows["Mac model"][:2], ("PASS", f"model {self.model.name} loaded (key-protected server)"))
        self.assertEqual(rows["Mac completion"], (
            "WARN", "key-protected server: verify completion on the presentation phone",
            "On the presentation phone, send a short question. Verify that the MacBook row shows answer text and reaches Done.",
        ))
        self.assertEqual([call.args[1] for call in http.call_args_list], ["/health", "/v1/models"])

    def test_two_lane_check_requires_both_expected_owned_models(self):
        command = f"llama-server -m {self.model}"
        bolt = self.model.with_name("bolt.gguf")
        for second, owner, grade in (("", 17, "FAIL"), (self.model, 17, "FAIL"),
                                     (bolt, 31, "FAIL"), (bolt, 17, "PASS")):
            with self.subTest(second=second, owner=owner):
                rows, http = self.check_mac(command, second=second, second_owner=owner)
                self.assertEqual(rows["Mac g1"][0], grade)
                self.assertIn("Mac AC", rows)
                if grade == "PASS":
                    self.assertEqual(rows["Mac gpu"][0], "PASS")
                    http.assert_any_call(38402, "/health")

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
