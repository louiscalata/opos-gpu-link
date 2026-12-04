# SPDX-License-Identifier: Apache-2.0
import json
import os
import shlex
import subprocess
import sys
import time
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

LAUNCHER = Path(__file__).with_name("demo_mirror.sh")
FIRST = "fixture:first"
SECOND = "fixture:second"
TWO = f"{FIRST} device model:Z_Model\n{SECOND} device model:A_Model\n"


@unittest.skipUnless(sys.platform.startswith(("darwin", "linux")), "Requires macOS or Linux")
class MirrorTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory(prefix="mirror tests ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.state = self.root / "Library/Logs/PhoneMirror"
        self.env = {**os.environ, "HOME": str(self.root), "TRACE": str(self.root),
                    "PATH": f"{self.root}:/usr/bin:/bin:/usr/sbin", "DEVICES": TWO}
        for name in ("ADB", "SERVER", "FAIL_MIRROR"):
            self.env.pop(name, None)
        for name, protocol in (("adb", "1.0.41"), ("other adb", "1.0.40"), ("matching adb", "1.0.41")):
            self.fake(name, f"""
import json, os, sys
with open(os.path.join(os.environ["TRACE"], "adb-calls"), "a") as out:
    out.write(json.dumps([{name!r}, *sys.argv[1:]]) + "\\n")
if sys.argv[1:] == ["version"]:
    print("Android Debug Bridge version {protocol}")
elif sys.argv[1:] == ["devices", "-l"]:
    print("List of devices attached")
    print(os.environ["DEVICES"])
else:
    sys.exit(4)
""")
        self.fake("scrcpy with spaces", """
import json, os, sys, time
from pathlib import Path
serial = sys.argv[1].partition("=")[2]
call = dict(args=sys.argv[1:], adb=os.environ["ADB"], pid=os.getpid())
path = Path(os.environ["TRACE"]) / ("call-" + str(os.getpid()))
path.write_text(json.dumps(call))
if os.getenv("FAIL_MIRROR"):
    print("INFO: startup", flush=True)
    print("ERROR: could not show " + serial, flush=True)
    print("ERROR: second failure", flush=True)
    sys.exit(1)
print("INFO: connected " + serial, flush=True)
time.sleep(30)
""")
        self.fake("lsof", """
import os, sys
args = sys.argv[1:]
server = os.getenv("SERVER")
if args == ["-nP", "-iTCP:5037", "-sTCP:LISTEN", "-t"]:
    if not server:
        sys.exit(1)
    print("42")
elif args == ["-a", "-p", "42", "-d", "txt", "-Fn"] and server:
    print("p42\\nn" + server)
elif sys.platform == "darwin":
    os.execv("/usr/sbin/lsof", ["lsof", *args])
elif len(args) == 6 and args[0:2] == ["-a", "-p"] and args[3:] == ["-d", "1", "-Fn"]:
    try:
        path = os.readlink("/proc/" + args[2] + "/fd/1")
    except OSError:
        sys.exit(1)
    print("p" + args[2] + "\\nf1\\nn" + path)
else:
    sys.exit(2)
""")
        sleep = self.root / "sleep"
        sleep.write_text("#!/bin/sh\nexec /bin/sleep 0.35\n")
        sleep.chmod(0o755)
        self.addCleanup(self.stop)

    def fake(self, name, code):
        path = self.root / name
        path.write_text("#!/bin/sh\nexec " + shlex.quote(sys.executable)
                        + " -c " + shlex.quote(code) + ' "$@"\n')
        path.chmod(0o755)

    def run_mirror(self, *args):
        return subprocess.run([str(LAUNCHER), *args], env=self.env, text=True,
                              capture_output=True, check=False, timeout=8)

    def launch(self, *args):
        return self.run_mirror("--scrcpy", str(self.root / "scrcpy with spaces"),
                               "--screen", "1500x1000", *args)

    def stop(self):
        self.run_mirror("--stop")

    def calls(self):
        return [json.loads(path.read_text()) for path in self.root.glob("call-*")]

    def adb_calls(self):
        trace = self.root / "adb-calls"
        return [json.loads(line) for line in trace.read_text().splitlines()] if trace.exists() else []

    @staticmethod
    def expected(serial, model, x, width):
        return [
            f"--serial={serial}", "--no-control", "--no-audio", "--no-power-on",
            "--no-terminal-title", "--no-window-aspect-ratio-lock", "--render-fit=letterbox",
            "--background-color=#000000", f"--window-title={model}", f"--window-x={x}",
            "--window-y=48", f"--window-width={width}", "--window-height=888",
            "--max-fps=20", "--video-bit-rate=2M", "--max-size=1280", "--print-fps",
        ]

    def test_one_phone_is_centered_and_uses_same_adb(self):
        self.env["DEVICES"] = TWO.splitlines()[0]
        self.env["ADB"] = str(self.root / "other adb")
        result = self.launch("--adb", str(self.root / "matching adb"))
        self.assertEqual(result.returncode, 0, result.stderr)
        call, = self.calls()
        self.assertEqual(call["args"], self.expected(FIRST, "Z Model", 250, 1000))
        self.assertEqual(call["adb"], str(self.root / "matching adb"))
        self.assertEqual(self.adb_calls(), [["matching adb", "devices", "-l"]])

    def test_two_phones_are_sorted_by_model_and_split_into_slots(self):
        result = self.launch("--split", "40")
        self.assertEqual(result.returncode, 0, result.stderr)
        by_args = sorted(call["args"] for call in self.calls())
        self.assertEqual(by_args, [
            self.expected(FIRST, "Z Model", 600, 900),
            self.expected(SECOND, "A Model", 0, 600),
        ])

    def test_explicit_order_and_recording_paths_with_spaces(self):
        records = self.root / "room recordings"
        result = self.launch("--serial", FIRST, "--serial", SECOND, "--borderless",
                             "--record", str(records))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(records.is_dir())
        self.assertEqual(sorted(call["args"] for call in self.calls()), [
            self.expected(FIRST, "Z Model", 0, 750)
            + ["--window-borderless", f"--record={records}/phone-1.mkv"],
            self.expected(SECOND, "A Model", 750, 750)
            + ["--window-borderless", f"--record={records}/phone-2.mkv"],
        ])

    def test_default_uses_running_server_and_same_protocol_override_is_allowed(self):
        self.env["SERVER"] = str(self.root / "matching adb")
        default = self.launch("--dry-run")
        explicit = self.launch("--dry-run", "--adb", str(self.root / "adb"))
        self.assertEqual(default.returncode, 0, default.stderr)
        self.assertEqual(explicit.returncode, 0, explicit.stderr)
        self.assertEqual(self.adb_calls(), [
            ["matching adb", "devices", "-l"], ["matching adb", "version"],
            ["adb", "version"], ["adb", "devices", "-l"],
        ])

    def test_incompatible_adb_is_rejected_before_device_inventory(self):
        self.env["SERVER"] = str(self.root / "other adb")
        result = self.launch("--adb", str(self.root / "adb"))
        self.assertEqual(result.returncode, 1)
        self.assertIn("could drop the phone link", result.stderr)
        self.assertEqual(self.adb_calls(), [["other adb", "version"], ["adb", "version"]])
        self.assertEqual(self.calls(), [])

    def test_rejects_unavailable_absent_and_excess_phones(self):
        for devices, message in (
            (TWO + "fixture:extra unauthorized\n", "Phone 3 is unauthorized."),
            (TWO + "fixture:extra offline\n", "Phone 3 is offline."),
            ("", "No connected phones."),
            (TWO + "fixture:extra device\n", "More than two phones are connected."),
        ):
            with self.subTest(message=message):
                self.env["DEVICES"] = devices
                result = self.launch()
                self.assertEqual(result.returncode, 1)
                self.assertIn(message, result.stderr)
                self.assertNotIn("fixture:", result.stderr)
                self.assertEqual(self.calls(), [])

    def test_invalid_serial_and_forbidden_flags_are_rejected_before_adb(self):
        for args in (("--serial", "invalid;serial"), *[(flag,) for flag in (
            "--stay-awake", "--show-touches", "--turn-screen-off", "--power-off-on-close",
            "--keep-active", "--kill-adb-on-close", "--tcpip", "--otg", "--", "-w",
        )]):
            with self.subTest(args=args):
                result = self.launch(*args)
                self.assertEqual(result.returncode, 1)
                self.assertNotIn("invalid;serial", result.stderr)
                self.assertEqual(self.adb_calls(), [])
                self.assertEqual(self.calls(), [])

    def test_dry_run_shows_masked_commands_and_starts_nothing(self):
        self.env["DEVICES"] = f"{FIRST} device model:{FIRST}\n"
        record = self.root / "recording space"
        result = self.launch("--dry-run", "--record", str(record), "--render-fit", "unscaled",
                             "--lock-aspect", "--max-fps", "12", "--video-bit-rate", "800K",
                             "--max-size", "960")
        self.assertEqual(result.returncode, 0, result.stderr)
        command = shlex.split(result.stdout)
        expected = self.expected("<serial>", "<serial>", 250, 1000)
        expected.remove("--no-window-aspect-ratio-lock")
        for old, new in (("letterbox", "unscaled"), ("20", "12"), ("2M", "800K"), ("1280", "960")):
            expected = [arg.replace("=" + old, "=" + new) for arg in expected]
        self.assertEqual(command, [f"ADB={self.root}/adb", str(self.root / "scrcpy with spaces"),
                                   *expected, f"--record={record}/phone-1.mkv"])
        self.assertEqual(self.calls(), [])
        self.assertFalse(self.state.exists())
        self.assertFalse(record.exists())

    def test_errors_and_log_files_are_redacted(self):
        self.env["FAIL_MIRROR"] = "1"
        self.env["DEVICES"] = f"{FIRST} device model:{FIRST}\n"
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stderr, "Phone 1: ERROR: could not show <serial>\n")
        self.assertEqual(self.calls()[0]["args"][8], "--window-title=<serial>")
        self.assertEqual((self.state / "phone-1.log").read_text(),
                         "INFO: startup\nERROR: could not show <serial>\nERROR: second failure\n")
        for path in self.state.iterdir():
            self.assertNotIn(FIRST, path.name)
            if path.is_file():
                self.assertNotIn(FIRST, path.read_text())

    def test_status_and_stop_ignore_reused_pid_even_with_same_executable(self):
        result = self.launch("--serial", FIRST)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.run_mirror("--status").stdout, "Phone 1: running\n")
        own_pid = self.calls()[0]["pid"]
        with subprocess.Popen([str(self.root / "scrcpy with spaces"), "--serial=fixture:other"],
                              env={**self.env, "ADB": "unused"}, stdout=subprocess.DEVNULL) as other:
            try:
                (self.state / "phone-2.pid").write_text(f"{other.pid}\n")
                os.mkfifo(self.state / "phone-2.pipe")
                stopped = self.run_mirror("--stop")
                self.assertEqual(stopped.returncode, 0, stopped.stderr)
                self.assertEqual(stopped.stdout, "Phone 1: stop requested\n")
                deadline = time.monotonic() + 3
                while self.run_mirror("--status").stdout != "No mirrors running.\n":
                    self.assertLess(time.monotonic(), deadline)
                self.assertIsNone(other.poll())
                self.assertNotEqual(own_pid, other.pid)
                self.assertEqual(self.adb_calls(), [["adb", "devices", "-l"]])
            finally:
                other.terminate()
