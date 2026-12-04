# SPDX-License-Identifier: Apache-2.0
import io
import os
import plistlib
import subprocess
import unittest
from contextlib import redirect_stderr, redirect_stdout
from decimal import Decimal
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch

from demo_preflight import (
    agent_configuration,
    ask_check,
    build_check,
    cli,
    companion_job,
    completion_works,
    crash_grade,
    forward_ports,
    link_identity,
    listeners,
    mac_checks,
    main,
    mirror_tool,
    ntp_bounds,
    package_update_time,
    path_check,
    phone_settings,
    phone_targets,
    portable_paths,
    print_report,
    probe_phone,
    process_family,
    process_matches,
    usb_ready,
)
from demo_smoke import AskNotSentError


class CompanionReadPrivacyTests(unittest.TestCase):
    def test_companion_sources_keep_credentials_out_of_boundaries_and_reports(self):
        markers = [f"fixture-credential-{index}" for index in range(7)]
        with TemporaryDirectory() as folder:
            home = Path(folder)
            agents = home / "Library/LaunchAgents"
            agents.mkdir(parents=True)
            plist = agents / "os.opos.gpulink.companion.plist"
            model = home / "primary model.gguf"
            model.touch()
            config = {"ProgramArguments": ["companion", "--Api-Key", markers[0],
                                           f"--auth-token={markers[1]}", "--model-path", str(model)],
                      "EnvironmentVariables": {"OPOS_GPU_LINK_HOME": folder, "API_PASSWORD": markers[2]}}
            job = (f"\tstate = running\n\tpid = 15\n\targuments = {{\n"
                   f"\t\t--password\n\t\t{markers[3]}\n\t\t--port\n\t\t38402\n\t}}\n"
                   f"\tenvironment = {{\n\t\tAPI_KEY => {markers[4]}\n\t}}\n")
            command = f"API_TOKEN={markers[6]} llama-server --api-key={markers[5]} --model {model}"
            for grade in ("PASS", "WARN", "FAIL", "exception"):
                with self.subTest(grade=grade):
                    plist.write_bytes(plistlib.dumps(config))
                    reads = {
                        "/bin/launchctl": job,
                        "/usr/sbin/lsof": "p15\nn127.0.0.1:38402\n",
                    }
                    rows = []
                    out, err = io.StringIO(), io.StringIO()

                    def run(argv, *, grade=grade, reads=reads, **kwargs):
                        if grade == "exception":
                            raise subprocess.TimeoutExpired(argv, 5, output=job + command, stderr=markers[4])
                        stdout = command if argv[-1] == "command=" else reads.get(argv[0], "")
                        return subprocess.CompletedProcess(argv, 0, stdout, markers[5])

                    def http(port, path, *args, grade=grade):
                        self.assertEqual(port, 38402)
                        return {
                            "/health": '{"status":"ok"}',
                            "/v1/models": '{"data":[{"id":"public"}]}' if grade == "PASS" else None,
                            "/v1/chat/completions": '{"choices":[{"message":{"content":"OK"}}]}',
                        }[path]

                    with (patch("demo_preflight.Path.home", return_value=home),
                          patch("demo_preflight.subprocess.run", side_effect=run),
                          patch("demo_preflight.http", side_effect=http),
                          redirect_stdout(out), redirect_stderr(err)):
                        if grade == "exception":
                            with patch("demo_preflight.plistlib.load", side_effect=ValueError(str(config))):
                                self.assertEqual(agent_configuration(), ([], None))
                        agent, receipts = agent_configuration()
                        self.assertEqual(agent, ["companion", "--model-path", str(model)])
                        self.assertEqual(receipts, home / "logs")
                        launch = companion_job()
                        exposed = [process_matches(marker, "-p", "15") for marker in markers]
                        if grade != "exception":
                            self.assertEqual(launch, (15, True, 38402))
                            self.assertFalse(any(exposed))
                        mac_checks(lambda *row, rows=rows: rows.append(row), 3, set(),
                                   str(model) if grade != "FAIL" else str(model) + ".missing", day=True)
                        print_report(rows)
                    completion = next(row for row in rows if row[0] == "Mac completion")
                    self.assertEqual(completion[1], "FAIL" if grade == "exception" else grade)
                    for marker in markers:
                        for output in (str(rows), out.getvalue(), err.getvalue(), str(launch), str(exposed)):
                            self.assertNotIn(marker, output)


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
        self.assertEqual(phone_targets(args[:2]), [("Phone 1", "replacement1")])
        for invalid in ([], args[:2] * 2, args + ["--serial"],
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


class MacPreflightTests(unittest.TestCase):
    def setUp(self):
        directory = self.enterContext(TemporaryDirectory())
        self.model = Path(directory) / "configured model.gguf"
        self.model.touch()

    def check_mac(self, command, owner=16, models=None, second=None, second_owner=17, *, day=False, display=0):
        reads = {
            ("/usr/bin/pmset", "-g", "batt"): "Now drawing from 'AC Power'\n",
            ("/usr/bin/pmset", "-g"): " SleepDisabled 1\n",
            ("/usr/bin/pmset", "-g", "custom"):
                f"Battery Power:\n displaysleep 5\nAC Power:\n displaysleep {display}\n",
            ("/usr/sbin/ioreg", "-r", "-k", "AppleClamshellState", "-d", "1"):
                '"AppleClamshellState" = Yes\n',
            ("/usr/bin/sntp", "-t", "2", "time.apple.com"): "+60.000 +/- 0.010 time.apple.com\n",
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
            mac_checks(row, 3, set(), str(self.model),
                       str(expected_second) if second is not None else "", day=day)
            self.assertEqual(any(call.args[0] == "/usr/bin/sntp" for call in read.call_args_list), not day)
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



    def test_day_requires_open_lid_and_ignores_ntp(self):
        command = f"llama-server -m {self.model}"
        regular, _ = self.check_mac(command)
        day, _ = self.check_mac(command, day=True, display=10)
        self.assertEqual(regular["Mac lid"][:2], ("PASS", "closed, awake"))
        self.assertEqual(regular["Mac display sleep"][:2], ("PASS", "AC 0 min"))
        self.assertEqual(regular["Mac clock"][0], "FAIL")
        self.assertEqual(day["Mac lid"][0], "FAIL")
        self.assertEqual(day["Mac display sleep"][:2], ("WARN", "AC 10 min"))
        self.assertEqual(day["Mac clock"][0], "INFO")
        self.assertIn("offline is expected on the day", day["Mac clock"][1])

    def test_paths_follow_symlink_and_use_longest_mount_match(self):
        root = self.model.parent.resolve()
        network = root / "share"
        network.mkdir()
        external = network / "model.gguf"
        external.touch()
        alias = root / "alias.gguf"
        alias.symlink_to(external)
        output = f"/dev/disk1s1 on / (apfs, local)\nserver:/exports on {network} (nfs, nodev)\n"
        row = Mock()
        with patch("demo_preflight.read", return_value=output):
            portable_paths(row, [("Local", self.model, False), ("Link", alias, False),
                                 ("Missing", root / "missing", False)], network)
        self.assertEqual([call.args[:3] for call in row.call_args_list], [
            ("Local", "PASS", str(self.model.resolve())),
            ("Link", "FAIL", str(external)),
            ("Missing", "FAIL", str(root / "missing")),
            ("Mac receipt directory", "FAIL", str(network)),
        ])

    def test_existing_external_volume_is_rejected_regardless_of_case(self):
        row = Mock()
        mounts = [(Path("/"), ["local"]), (Path("/Volumes/External"), ["local"])]
        with patch("demo_preflight.sys.platform", "darwin"), patch.object(Path, "is_file", return_value=True):
            for path in ("/Volumes/External/model.gguf", "/volumes/External/model.gguf"):
                path_check(row, "External", path, mounts)
                self.assertEqual(row.call_args.args[:2], ("External", "FAIL"))

    def test_mixed_case_network_mount_is_rejected(self):
        row = Mock()
        mounts = [(Path("/"), ["local"]), (Path("/Network/Models"), ["nfs"])]
        with patch("demo_preflight.sys.platform", "darwin"), patch.object(Path, "is_file", return_value=True):
            path_check(row, "Network", "/network/models/model.gguf", mounts)
        self.assertEqual(row.call_args.args[:2], ("Network", "FAIL"))


class DayPreflightTests(unittest.TestCase):
    def test_mirror_tool_warns_if_missing_and_reports_matching_adb(self):
        with (
            patch.dict(os.environ, {"ADB": ""}),
            patch("demo_preflight.os.access", return_value=False),
            patch("demo_preflight.shutil.which", side_effect=lambda name: name if name.startswith("/") else None),
            patch("demo_preflight.read", return_value="scrcpy 5.0.1"),
        ):
            self.assertEqual(mirror_tool("/bin/adb"), ("WARN", "scrcpy not found"))
            with patch("demo_preflight.shutil.which",
                       side_effect=lambda name: "/bin/scrcpy" if name == "scrcpy" else name):
                self.assertEqual(mirror_tool("/bin/adb"), ("PASS", "scrcpy 5.0.1, uses the running server's adb"))
                with patch.dict(os.environ, {"ADB": "/other/adb"}):
                    self.assertEqual(mirror_tool("/bin/adb"),
                                     ("PASS", "scrcpy 5.0.1, uses the running server's adb"))

    def test_phone_settings_use_recorded_output(self):
        settings = {
            ("settings", "get", "global", "airplane_mode_on"): "1\n",
            ("settings", "get", "global", "low_power"): "1\n",
            ("settings", "get", "system", "font_scale"): "0.8\n",
            ("dumpsys", "thermalservice"): "Thermal Status: 3\n",
            ("dumpsys", "window", "policy"):
                "  KeyguardServiceDelegate:\n    showing=false\n    screenState=SCREEN_STATE_ON\n"
                "    interactiveState=INTERACTIVE_STATE_AWAKE\n",
            ("cmd", "device_state", "state"):
                "Committed state: DeviceState{identifier=2, name='OPENED'}\n"
                "Base state: DeviceState{identifier=0, name=CLOSED}\n"
                "Override state: DeviceState{identifier=2, name=OPEN}\n",
        }
        row = Mock()

        def adb(_shell, *args):
            return settings[args]

        phone_settings(adb, row, "Phone 1", 0, "  USB powered: true\n", True, Decimal("1.0"))
        self.assertEqual([call.args[:3] for call in row.call_args_list], [
            ("Phone 1 DND", "FAIL", "off"),
            ("Phone 1 airplane mode", "INFO", "on"),
            ("Phone 1 battery saver", "FAIL", "on"),
            ("Phone 1 thermal", "WARN", "status 3"),
            ("Phone 1 USB powered", "PASS", "yes"),
            ("Phone 1 keyguard", "PASS", "screen on; unlocked"),
            ("Phone 1 font scale", "FAIL", "0.8 (expected 1.0)"),
            ("Phone 1 fold posture", "FAIL", "OPENED; override active"),
        ])
        settings[("cmd", "device_state", "state")] = (
            "Committed state: DeviceState{identifier=2, name=OPEN}\nOverride state: (none)\n")
        settings[("settings", "get", "global", "low_power")] = "null\n"
        row.reset_mock()
        phone_settings(adb, row, "Phone 1", 0, "  USB powered: false\n", False, None)
        self.assertEqual([call.args[1] for call in row.call_args_list],
                         ["WARN", "INFO", "PASS", "WARN", "WARN", "PASS", "INFO", "PASS"])

    def test_fold_posture_distinguishes_closed_open_and_unknown(self):
        for state, grade, detail in (
            ("name='CLOSED'", "FAIL", "CLOSED"),
            ("name=HALF_OPENED", "FAIL", "HALF_OPENED"),
            ("name='TENT'", "FAIL", "TENT"),
            ("name='OPENED'", "PASS", "OPENED"),
            ("app_accessible=true", "WARN", "state 2"),
        ):
            with self.subTest(state=state):
                row = Mock()
                output = f"Committed state: DeviceState{{identifier=2, {state}}}\nOverride state: null\n"
                outputs = {("shell", "cmd", "device_state", "state"): output}
                adb = Mock(side_effect=lambda *args, outputs=outputs: outputs.get(args))
                phone_settings(adb, row, "Phone 1", 1, "", True, None)
                self.assertEqual(row.call_args.args[:3], ("Phone 1 fold posture", grade, detail))

    def test_day_build_check_still_requires_a_matching_receipt(self):
        trusted = "a" * 40
        digest = "b" * 64
        for upstream in ("", "c" * 40, trusted):
            self.assertEqual(build_check(upstream, trusted, digest, digest, day=True)[0], "PASS")
            self.assertEqual(build_check(upstream, trusted, digest, "", day=True)[0], "FAIL")

    def test_smoke_times_all_rows_and_removes_its_forward(self):
        for elapsed, error, expected in ((39, None, "PASS"), (41, None, "WARN"), (120, ValueError(), "FAIL")):
            with self.subTest(elapsed=elapsed):
                adb = Mock(side_effect=["51000\n", ""])
                row = Mock()
                check = Mock(side_effect=error)
                ask_check(adb, row, True, check=check, clock=Mock(side_effect=[0, elapsed]))
                phone, panes, prompt, timeout = check.call_args.args
                self.assertEqual(phone.forward_port, 51000)
                self.assertEqual(panes, ["phone", "gpu", "m1", "g1"])
                self.assertEqual(prompt, "What is USB? Reply in one sentence.")
                self.assertEqual(timeout, 120)
                self.assertEqual(row.call_args.args[1], expected)
                self.assertEqual(adb.call_args.args, ("forward", "--remove", "tcp:51000"))

    def test_ask_reports_validation_failure_before_post(self):
        adb = Mock(side_effect=["51000", ""])
        row = Mock()
        ask_check(adb, row, True, check=Mock(side_effect=AskNotSentError("Phone has no valid request epoch")))
        self.assertEqual(row.call_args.args, (
            "Ask", "FAIL", "not sent: Phone has no valid request epoch",
            "Check the phone AI service and confirm that every requested pane is ready.",
        ))
        adb.assert_called_with("forward", "--remove", "tcp:51000")

    def test_verdict_counts_warnings_and_prints_their_hints(self):
        rows = [("Check", "WARN", "warning", "Do this."), ("GitHub", "INFO", "offline", "Use receipt.")]
        for failed in (False, True):
            with self.subTest(failed=failed), redirect_stdout(io.StringIO()) as out:
                report = rows + ([("Other", "FAIL", "error", "Fix this.")] if failed else [])
                self.assertEqual(print_report(report, one_phone=True), int(failed))
                verdict = "NOT READY" if failed else "READY"
                self.assertEqual(out.getvalue().splitlines()[-2:],
                                 [f"{verdict} — ONE PHONE (1 WARN)", "  Check — Do this."])

    def test_cli_one_phone_and_font_expectation_default_to_no_ask(self):
        with patch("demo_preflight.main", return_value=0) as run:
            self.assertEqual(cli(["", "", "", "", "", "12", "", "--day",
                                  "--serial", "<serial>", "--expect-font", "<serial>=0.8"]), 0)
        self.assertEqual(run.call_args.kwargs, {
            "day": True, "ask": False, "serials": ["<serial>"], "expected_fonts": {"<serial>": Decimal("0.8")},
        })

    def test_one_phone_can_be_ready_with_the_other_usb_phone_missing(self):
        first, second = "<serial-1>", "<serial-2>"
        agent = ["--serial", first, "--serial", second, "--model-path", "/models/primary.gguf",
                 "--extra-model-path", "/models/extra.gguf"]
        reads = {
            ("/usr/sbin/lsof", "-nP", "-iTCP:5037", "-sTCP:LISTEN", "-t"): "42\n",
            ("/usr/sbin/lsof", "-a", "-p", "42", "-d", "txt", "-Fn"): "n/usr/bin/adb\n",
            ("/usr/bin/adb", "-H", "127.0.0.1", "-P", "5037", "devices", "-l"):
                f"{first} device usb:1-1\n",
            ("/usr/bin/scrcpy", "--version"): "scrcpy 5.0.1\n",
        }
        with (
            patch("demo_preflight.sys.platform", "darwin"),
            patch("demo_preflight.agent_configuration", return_value=(agent, "/receipts")),
            patch.dict(os.environ, {"ADB": ""}),
            patch("demo_preflight.shutil.which",
                  side_effect=lambda name: "/usr/bin/scrcpy" if name == "scrcpy" else "/usr/bin/adb"),
            patch("demo_preflight.read", side_effect=lambda *args: reads.get(args)),
            patch("demo_preflight.portable_paths") as paths,
            patch("demo_preflight.mac_checks") as mac,
            patch("demo_preflight.probe_phone") as phone,
            patch("demo_preflight.ask_check") as ask,
            redirect_stdout(io.StringIO()) as out,
        ):
            self.assertEqual(main("", "", "", "", "", "12", day=True, serials=[first]), 0)
        self.assertEqual(phone.call_args.args[2:4], (first, "Phone 1"))
        self.assertTrue(phone.call_args.kwargs["check_extra"])
        paths.assert_called_once()
        self.assertEqual(mac.call_args.args[-2:], ("/models/primary.gguf", "/models/extra.gguf"))
        ask.assert_not_called()
        self.assertRegex(out.getvalue(), r"(?m)^Mirror tool +PASS +scrcpy 5\.0\.1")
        self.assertIn("READY — ONE PHONE (0 WARN)", out.getvalue())
        self.assertIn("offline is expected on the day", out.getvalue())
        self.assertNotIn(first, out.getvalue())

    def test_main_requires_primary_path_and_only_asks_on_verified_awake_unlocked_phone(self):
        serial = "<serial>"
        for window, grade in (
            ("", "WARN"),
            ("mScreenOnFully=true mKeyguardLocked=false", "WARN"),
            ("showing=true screenState=SCREEN_STATE_ON interactiveState=INTERACTIVE_STATE_AWAKE", "FAIL"),
            ("showing=false screenState=SCREEN_STATE_OFF interactiveState=INTERACTIVE_STATE_ASLEEP", "FAIL"),
            ("showing=false screenState=SCREEN_STATE_ON interactiveState=INTERACTIVE_STATE_AWAKE", "PASS"),
        ):
            with self.subTest(window=window):
                reads = {
                    ("/usr/sbin/lsof", "-nP", "-iTCP:5037", "-sTCP:LISTEN", "-t"): "42\n",
                    ("/usr/sbin/lsof", "-a", "-p", "42", "-d", "txt", "-Fn"): "n/bin/adb\n",
                    ("/bin/adb", "-H", "127.0.0.1", "-P", "5037", "devices", "-l"): f"{serial} device usb:1-1\n",
                    ("/bin/adb", "-H", "127.0.0.1", "-P", "5037", "-s", serial, "shell",
                     "dumpsys", "window", "policy"): f"KeyguardServiceDelegate:\n  {window}\n",
                }

                with (
                    patch("demo_preflight.sys.platform", "darwin"),
                    patch("demo_preflight.agent_configuration", return_value=(["--serial", serial], "/receipts")),
                    patch("demo_preflight.shutil.which", return_value="/bin/adb"),
                    patch("demo_preflight.read", side_effect=lambda *args, reads=reads: reads.get(args)),
                    patch("demo_preflight.mac_checks"),
                    patch("demo_preflight.ask_check") as ask,
                    redirect_stdout(io.StringIO()) as out,
                ):
                    main("", "", "", "", "", "12", day=True, ask=True)
                self.assertRegex(out.getvalue(), rf"(?m)^Phone 1 keyguard +{grade} ")
                self.assertRegex(out.getvalue(), r"(?m)^Mac primary model path +FAIL +path unconfigured")
                self.assertEqual(ask.called, grade == "PASS")
                if grade != "PASS":
                    self.assertRegex(out.getvalue(), r"(?m)^Ask +FAIL +not sent: presentation phone is asleep")

    def test_day_wrapper_streams_helpers_and_flags_without_git(self):
        with TemporaryDirectory() as directory:
            path = Path(directory)
            git = path / "git"
            marker = path / "git-called"
            git.write_text('#!/bin/sh\ntouch "$PREFLIGHT_TEST_GIT_MARKER"\nexit 1\n')
            ssh = path / "ssh"
            ssh.write_text('#!/bin/bash\nexec sh -c "${!#}"\n')
            git.chmod(0o755)
            ssh.chmod(0o755)
            wrapper = Path(__file__).with_name("demo_preflight.sh")
            result = subprocess.run(["bash", str(wrapper), "--ssh", "<host>", "--day",
                                     "--serial", "<serial>", "--completion-seconds", "0",
                                     "--second-model", "/models/owner's model.gguf"],
                                    env={**os.environ, "PATH": directory + os.pathsep + os.environ["PATH"],
                                         "PREFLIGHT_TEST_GIT_MARKER": str(marker)},
                                    capture_output=True, text=True, check=False)
            self.assertFalse(marker.exists())
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stderr, "")
        self.assertIn("invalid completion budget", result.stdout)
        self.assertIn("NOT READY — ONE PHONE (0 WARN)", result.stdout)


if __name__ == "__main__":
    unittest.main()
