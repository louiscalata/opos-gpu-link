# SPDX-License-Identifier: Apache-2.0
import json
import os
import shlex
import shutil
import signal
import socketserver
import subprocess
import sys
import threading
import time
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

LAUNCHER = Path(__file__).with_name("demo_mirror.sh")
FIRST = "fixture:first"
SECOND = "fixture:second"
TWO = f"{FIRST} device model:Z_Model\n{SECOND} device model:A_Model\n"


class FakeServer(socketserver.BaseRequestHandler):
    def handle(self):
        with self.request.makefile("rb") as stream:
            size = stream.read(4)
            if not size:
                return
            service = stream.read(int(size, 16))
        self.server.services.append(service)
        if service == b"host:version":
            if not self.server.gone.exists():
                self.request.sendall(self.server.response)
        elif service == b"host:devices-l":
            self.request.sendall(b"OKAY0000")


@unittest.skipUnless(sys.platform.startswith(("darwin", "linux")), "Requires macOS or Linux")
class MirrorTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory(prefix="mirror tests ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        server = socketserver.TCPServer(("127.0.0.1", 0), FakeServer)
        server.services = []
        server.gone = self.root / "server-gone"
        server.response = b"OKAY00040029"
        thread = threading.Thread(target=lambda: server.serve_forever(poll_interval=0.05), daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(thread.join)
        self.addCleanup(server.shutdown)
        self.server = server
        self.state = self.root / "Library/Logs/PhoneMirror"
        self.env = {**os.environ, "HOME": str(self.root), "TRACE": str(self.root),
                    "PATH": f"{self.root}:/usr/bin:/bin:/usr/sbin", "DEVICES": TWO}
        self.fake("python3", f"""
import importlib.util, sys
spec = importlib.util.spec_from_file_location("mirror_process_fixture", sys.argv.pop(1))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
module.ADB_ADDRESS = ("127.0.0.1", {server.server_address[1]})
sys.exit(module.main())
""")
        for name in ("ADB", "SERVER", "FAIL_MIRROR", "NO_SERVER", "IGNORE_TERM", "EXTRA_SERIAL",
                     "NEW_SERIAL", "CHECK_PROXY", "DROP_AFTER_INVENTORY", "BASH_ENV"):
            self.env.pop(name, None)
        for name, protocol in (("adb", "1.0.41"), ("other adb", "1.0.40"), ("matching adb", "1.0.41")):
            self.fake(name, f"""
import json, os, socket, sys
with open(os.path.join(os.environ["TRACE"], "adb-calls"), "a") as out:
    out.write(json.dumps([{name!r}, *sys.argv[1:]]) + "\\n")
with open(os.path.join(os.environ["TRACE"], "adb-env"), "w") as out:
    json.dump(list(os.environ), out)
if sys.argv[1:] == ["version"]:
    print("Android Debug Bridge version {protocol}")
elif sys.argv[1:] == ["devices", "-l"]:
    _, host, port = os.environ["ADB_SERVER_SOCKET"].split(":")
    with socket.create_connection((host, int(port)), timeout=2) as server:
        server.sendall(b"000chost:version")
        if server.makefile("rb").read(12) != b"OKAY00040029":
            sys.exit(3)
    print("List of devices attached")
    print(os.environ["DEVICES"])
    if os.getenv("DROP_AFTER_INVENTORY"):
        open(os.path.join(os.environ["TRACE"], "server-gone"), "w").close()
else:
    sys.exit(4)
""")
        self.fake("scrcpy with spaces", """
import json, os, signal, socket, sys, time
from pathlib import Path
serial = sys.argv[1].partition("=")[2]
call = dict(args=sys.argv[1:], adb=os.environ["ADB"], pid=os.getpid(), env=list(os.environ))
path = Path(os.environ["TRACE"]) / ("call-" + str(os.getpid()))
pending = path.with_name("." + path.name)
pending.write_text(json.dumps(call))
pending.rename(path)
if os.getenv("IGNORE_TERM"):
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
if os.getenv("DROP_AFTER_INVENTORY"):
    endpoint = os.environ.get("ADB_SERVER_SOCKET", "")
    if not endpoint.startswith("tcp:127.0.0.1:"):
        (path.parent / "would-start-server").touch()
    else:
        _, host, port = endpoint.split(":")
        with socket.create_connection((host, int(port)), timeout=2) as server:
            server.sendall(b"000chost:version")
            assert server.makefile("rb").read(12) == b""
    sys.exit(3)
if os.getenv("CHECK_PROXY"):
    _, host, port = os.environ["ADB_SERVER_SOCKET"].split(":")
    for request, expected in ((b"0009host:kill", b""), (b"000ehost:devices-l", b"OKAY0000")):
        with socket.create_connection((host, int(port)), timeout=2) as server:
            server.sendall(request)
            assert server.makefile("rb").read(len(expected) or 1) == expected
if os.getenv("FAIL_MIRROR") in ("1", serial):
    print("INFO: 20 fps (+2 frames skipped)", flush=True)
    print("ERROR: could not show " + serial, flush=True)
    print("ERROR: second failure", flush=True)
    if os.getenv("EXTRA_SERIAL"):
        print("ERROR: also listed " + os.environ["EXTRA_SERIAL"], flush=True)
    if os.getenv("NEW_SERIAL"):
        serial = os.environ["NEW_SERIAL"]
        print(f"ERROR:         (usb)  {serial:20}            device  {serial}", flush=True)
        print("ERROR: unexpected device " + serial, flush=True)
        print("ERROR: inventory complete", flush=True)
    sys.exit(1)
print("INFO: connected " + serial, flush=True)
time.sleep(60)
""")
        self.fake("lsof", """
import os, sys
args = sys.argv[1:]
server = os.getenv("SERVER", os.path.join(os.environ["TRACE"], "adb"))
if args == ["-nP", "-iTCP:5037", "-sTCP:LISTEN", "-t"]:
    if os.getenv("NO_SERVER"):
        sys.exit(1)
    print("42")
elif args == ["-a", "-p", "42", "-d", "txt", "-Fn"] and server:
    print("p42\\nn" + server)
else:
    sys.exit(2)
""")
        sleep = self.root / "sleep"
        sleep.write_text('#!/bin/sh\n[ "$1" != 3 ] || set -- 0.6\nexec /bin/sleep "$@"\n')
        sleep.chmod(0o755)
        self.addCleanup(self.stop)

    def fake(self, name, code):
        path = self.root / name
        path.write_text("#!/bin/sh\nexec " + shlex.quote(sys.executable)
                        + " -c " + shlex.quote(code) + ' "$@"\n')
        path.chmod(0o755)

    def run_mirror(self, *args):
        return subprocess.run([str(LAUNCHER), *args], env=self.env, text=True,
                              capture_output=True, check=False, timeout=20)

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
        self.env["SERVER"] = str(self.root / "matching adb")
        result = self.launch("--adb", str(self.root / "matching adb"))
        self.assertEqual(result.returncode, 0, result.stderr)
        call, = self.calls()
        self.assertEqual(call["args"], self.expected(FIRST, "Z Model", 250, 1000))
        self.assertEqual(call["adb"], str(self.root / "matching adb"))
        self.assertEqual(self.adb_calls(), [["matching adb", "version"], ["matching adb", "devices", "-l"]])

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
            ["matching adb", "version"], ["matching adb", "devices", "-l"],
            ["adb", "version"], ["adb", "devices", "-l"],
        ])

    def test_incompatible_adb_is_rejected_before_device_inventory(self):
        self.env["SERVER"] = str(self.root / "other adb")
        self.server.response = b"OKAY00040028"
        result = self.launch("--adb", str(self.root / "adb"))
        self.assertEqual(result.returncode, 1)
        self.assertIn("could drop the phone link", result.stderr)
        self.assertEqual(self.adb_calls(), [["adb", "version"]])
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
        self.assertEqual(command, [f"ADB={self.root}/adb", "ADB_SERVER_SOCKET=tcp:127.0.0.1:<guard-port>",
                                   str(self.root / "scrcpy with spaces"),
                                   *expected, f"--record={record}/phone-1.mkv"])
        self.assertEqual(self.calls(), [])
        self.assertFalse(self.state.exists())
        self.assertFalse(record.exists())

    def test_errors_and_log_files_are_redacted(self):
        self.env["FAIL_MIRROR"] = "1"
        self.env["DEVICES"] = f"{FIRST} device model:{FIRST}\n"
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stderr.splitlines()[0], "Phone 1: mirror exited or could not be verified during startup. Check scrcpy and the companion connection before retrying.")
        self.assertIn("Check scrcpy and the companion connection", result.stderr)
        self.assertEqual(self.calls()[0]["args"][8], "--window-title=<serial>")
        self.assertEqual((self.state / "phone-1.log").read_text(),
                         "INFO: 20 fps (+2 frames skipped)\n")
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
                self.assertEqual(stopped.stdout, "Phone 1: stopped\n")
                deadline = time.monotonic() + 3
                while self.run_mirror("--status").stdout != "No mirrors running.\n":
                    self.assertLess(time.monotonic(), deadline)
                self.assertIsNone(other.poll())
                self.assertNotEqual(own_pid, other.pid)
                self.assertEqual(self.adb_calls(), [["adb", "version"], ["adb", "devices", "-l"]])
            finally:
                other.terminate()

    def test_masks_serial_of_a_phone_in_an_unavailable_inventory_state(self):
        for status in ("authorizing", "recovery", "no permissions"):
            with self.subTest(status=status):
                self.env.update(DEVICES=f"{FIRST} device model:Z_Model\n{SECOND} {status}\n",
                                FAIL_MIRROR="1", EXTRA_SERIAL=SECOND)
                result = self.launch()
                self.assertEqual(result.returncode, 1)
                self.assertNotIn(SECOND, result.stderr)
                log = (self.state / "phone-1.log").read_text()
                self.assertNotIn("also listed", log)
                self.assertNotIn(SECOND, log)

    def test_stop_reports_a_term_resistant_mirror_accurately(self):
        self.env["IGNORE_TERM"] = "1"
        self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
        pid = self.calls()[0]["pid"]
        try:
            stopped = self.run_mirror("--stop")
            self.assertNotEqual(stopped.returncode, 0)
            os.kill(pid, 0)
            self.assertEqual(self.run_mirror("--status").stdout, "Phone 1: running\n")
        finally:
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass

    def test_stop_continues_if_the_first_mirror_exits_during_stop(self):
        self.assertEqual(self.launch().returncode, 0)
        first_pid = next(call["pid"] for call in self.calls()
                         if call["args"][0] == f"--serial={SECOND}")
        os.kill(first_pid, signal.SIGTERM)
        stopped = self.run_mirror("--stop")
        self.assertEqual(stopped.returncode, 0, stopped.stderr)
        self.assertEqual(self.run_mirror("--status").stdout, "No mirrors running.\n")

    def test_partial_startup_failure_stops_the_other_mirror(self):
        self.env["FAIL_MIRROR"] = SECOND
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertIn("Phone 1: mirror exited", result.stderr)
        for call in self.calls():
            with self.assertRaises(ProcessLookupError):
                os.kill(call["pid"], 0)
        self.assertEqual(self.run_mirror("--status").stdout, "No mirrors running.\n")

    def test_signal_during_launch_cleans_up_mirrors_and_lock(self):
        self.fake("sleep", """
import os, sys, time
from pathlib import Path
if sys.argv[1] == "3":
    root = Path(os.environ["TRACE"])
    (root / "startup-wait").touch()
    deadline = time.monotonic() + 15
    while not (root / "release-startup").exists() and time.monotonic() < deadline:
        time.sleep(0.02)
else:
    time.sleep(float(sys.argv[1]))
""")
        args = [str(LAUNCHER), "--scrcpy", str(self.root / "scrcpy with spaces"),
                "--screen", "1500x1000"]
        for sig in (signal.SIGINT, signal.SIGTERM):
            with self.subTest(sig=sig):
                for path in self.root.glob("call-*"):
                    path.unlink()
                waiting = self.root / "startup-wait"
                release = self.root / "release-startup"
                waiting.unlink(missing_ok=True)
                release.unlink(missing_ok=True)
                try:
                    with subprocess.Popen(args, env=self.env, stdout=subprocess.PIPE,
                                          stderr=subprocess.PIPE) as launcher:
                        deadline = time.monotonic() + 12
                        try:
                            while not waiting.exists() or len(self.calls()) != 2:
                                self.assertIsNone(launcher.poll())
                                self.assertLess(time.monotonic(), deadline)
                                time.sleep(0.02)
                            launcher.send_signal(sig)
                        finally:
                            release.touch()
                        launcher.communicate(timeout=15)
                        self.assertEqual(launcher.returncode, 128 + sig)
                    for call in self.calls():
                        with self.assertRaises(ProcessLookupError):
                            os.kill(call["pid"], 0)
                    self.assertFalse((self.state / "lock").exists())
                    self.assertEqual(self.run_mirror("--status").stdout, "No mirrors running.\n")
                finally:
                    self.stop()

    def test_failed_startup_report_cleans_up_mirrors(self):
        args = [str(LAUNCHER), "--scrcpy", str(self.root / "scrcpy with spaces"),
                "--screen", "1500x1000"]
        with subprocess.Popen(args, env=self.env, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL) as launcher:
            launcher.stdout.close()
            self.assertNotEqual(launcher.wait(timeout=15), 0)
        self.assertEqual(len(self.calls()), 2)
        for call in self.calls():
            with self.assertRaises(ProcessLookupError):
                os.kill(call["pid"], 0)
        self.assertFalse((self.state / "lock").exists())

    def test_term_during_startup_success_report_stops_mirrors(self):
        startup = self.root / "bash-env"
        startup.write_text(r"""
printf() {
    if [[ $1 == 'Phone %s: running\n' ]]; then kill -TERM "$$"; fi
    builtin printf "$@"
}
""")
        self.env["BASH_ENV"] = str(startup)
        result = self.launch()
        self.assertEqual(result.returncode, 143)
        self.assertEqual(len(self.calls()), 2)
        for call in self.calls():
            with self.assertRaises(ProcessLookupError):
                os.kill(call["pid"], 0)
        self.assertFalse((self.state / "lock").exists())

    def test_failure_messages_give_a_next_step(self):
        for devices, hint in (("", "Connect a phone"), (f"{FIRST} offline", "USB cable"),
                              (f"{FIRST} unauthorized", "debugging prompt")):
            with self.subTest(devices=devices):
                self.env["DEVICES"] = devices
                result = self.launch()
                self.assertEqual(result.returncode, 1)
                self.assertIn(hint, result.stderr)

    def test_rejects_impossible_layouts_without_starting_mirrors(self):
        for option, values in (("--split", ("0", "100", "150")),
                               ("--screen", ("1512X982", "200x200", "1+2x982"))):
            for value in values:
                with self.subTest(option=option, value=value):
                    self.assertEqual(self.launch(option, value).returncode, 1)
                    self.assertEqual(self.calls(), [])

    def test_requested_slots_fit_both_displays(self):
        for width, height in ((1512, 982), (1920, 1080)):
            for count in (1, 2):
                with self.subTest(width=width, height=height, count=count):
                    self.env["DEVICES"] = "\n".join(TWO.splitlines()[:count])
                    result = self.launch("--screen", f"{width}x{height}", "--dry-run")
                    self.assertEqual(result.returncode, 0, result.stderr)
                    boxes = []
                    for line in result.stdout.splitlines():
                        options = dict(arg.split("=", 1) for arg in shlex.split(line)
                                       if arg.startswith("--window-"))
                        x, y, w, h = (int(options[f"--window-{key}"])
                                      for key in ("x", "y", "width", "height"))
                        self.assertGreaterEqual(x, 0)
                        self.assertGreater(y, 0)
                        self.assertLessEqual(x + w, width)
                        self.assertLessEqual(y + h, height)
                        boxes.append((x, x + w))
                    self.assertEqual(len(boxes), count)
                    if count == 2:
                        self.assertLessEqual(boxes[0][1], boxes[1][0])
                    else:
                        self.assertLessEqual(abs(boxes[0][0] - (width - boxes[0][1])), 1)

    def test_rejects_serial_in_recording_path_and_preserves_existing_recording(self):
        self.assertEqual(self.launch("--record", str(self.root / FIRST)).returncode, 1)
        self.assertFalse((self.root / FIRST).exists())
        existing = self.root / "phone-1.mkv"
        existing.write_text("keep")
        self.assertEqual(self.launch("--record", str(self.root)).returncode, 1)
        self.assertEqual(existing.read_text(), "keep")
        self.assertEqual(self.calls(), [])

    def test_running_mirror_and_state_lock_block_a_second_launch(self):
        self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
        result = self.launch()
        self.assertIn("already running", result.stderr)
        self.assertEqual(result.returncode, 1)
        (self.state / "lock").mkdir()
        try:
            result = self.launch()
            self.assertIn("locked", result.stderr)
            self.assertEqual(result.returncode, 1)
        finally:
            (self.state / "lock").rmdir()
        self.assertEqual(len(self.calls()), 1)

    def test_refuses_inventory_when_the_adb_listener_cannot_be_verified(self):
        self.env["NO_SERVER"] = "1"
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertIn("existing adb server", result.stderr)
        self.assertEqual(self.adb_calls(), [])
        self.assertEqual(self.calls(), [])

    def test_server_environment_overrides_do_not_reach_adb_or_scrcpy(self):
        names = ("ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_ADDRESS",
                 "ANDROID_ADB_SERVER_PORT", "SCRCPY_SERVER_PATH")
        self.env.update(dict.fromkeys(names, "fixture override"))
        self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
        self.assertTrue(set(self.calls()[0]["env"]).isdisjoint(names[1:]))
        invoked = json.loads((self.root / "adb-env").read_text())
        self.assertTrue(set(invoked).isdisjoint(names[1:]))

    def test_finder_wrapper_waits_for_return_on_failure(self):
        wrapper = self.root / "demo_mirror.command"
        shutil.copy2(LAUNCHER.with_suffix(".command"), wrapper)
        sibling = self.root / LAUNCHER.name
        sibling.write_text("#!/bin/sh\nexit 7\n")
        sibling.chmod(0o755)
        with subprocess.Popen([str(wrapper)], cwd="/", env=self.env, text=True,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as finder:
            self.assertEqual(finder.stdout.readline(), "\n")
            self.assertEqual(finder.stdout.readline(), "Press Return to close.\n")
            self.assertIsNone(finder.poll())
            finder.communicate("\n", timeout=3)
            self.assertEqual(finder.returncode, 7)

    def test_stale_socket_cannot_report_success(self):
        self.state.mkdir(mode=0o700, parents=True)
        (self.state / "phone-2.sock").touch()
        self.assertNotEqual(self.launch().returncode, 0)
        self.assertNotEqual(self.run_mirror("--stop").returncode, 0)
        self.assertEqual(self.calls(), [])
        self.assertFalse((self.state / "lock").exists())

    def test_offline_message_avoids_unnecessary_reconnection(self):
        self.env["DEVICES"] = f"{FIRST} offline"
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertIn("USB cable", result.stderr)
        self.assertNotIn("reconnect", result.stderr.lower())

    def test_shell_trace_cannot_leak_a_selected_serial(self):
        self.env["SHELLOPTS"] = "xtrace"
        result = self.launch("--serial", FIRST, "--dry-run")
        self.assertEqual(result.returncode, 0)
        self.assertNotIn(FIRST, result.stderr)
        self.assertNotIn(SECOND, result.stderr)

    def test_recording_rejects_a_symlink_into_a_serial_named_directory(self):
        target = self.root / FIRST
        target.mkdir()
        alias = self.root / "recordings"
        alias.symlink_to(target, target_is_directory=True)
        result = self.launch("--record", str(alias / "subdirectory"))
        self.assertEqual(result.returncode, 1)
        self.assertFalse((target / "subdirectory").exists())
        self.assertEqual(self.calls(), [])

    def test_stop_refuses_state_writable_by_another_user(self):
        result = self.launch("--serial", FIRST)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.state.chmod(0o777)
        try:
            stopped = self.run_mirror("--stop")
            self.assertNotEqual(stopped.returncode, 0)
            os.kill(self.calls()[0]["pid"], 0)
        finally:
            self.state.chmod(0o700)

    def test_disappearing_listener_cannot_trigger_inventory_autostart(self):
        # The first version response is valid, then subsequent connections fail.
        self.server.response = b"OKAY00040029"
        self.fake("adb", """
import os, socket, sys
from pathlib import Path
if sys.argv[1:] == ["version"]:
    print("Android Debug Bridge version 1.0.41")
    (Path(os.environ["TRACE"]) / "server-gone").touch()
else:
    endpoint = os.environ.get("ADB_SERVER_SOCKET", "")
    if not endpoint.startswith("tcp:127.0.0.1:"):
        (Path(os.environ["TRACE"]) / "would-start-server").touch()
    else:
        _, host, port = endpoint.split(":")
        with socket.create_connection((host, int(port)), timeout=2) as server:
            server.sendall(b"000chost:version")
            assert server.recv(12) == b""
    sys.exit(1)
""")
        result = self.launch()
        self.assertNotEqual(result.returncode, 0)
        self.assertTrue(self.server.gone.exists())
        self.assertFalse((self.root / "would-start-server").exists())
        self.assertEqual(self.calls(), [])

    def test_disappearing_listener_cannot_trigger_scrcpy_autostart(self):
        self.env["DROP_AFTER_INVENTORY"] = "1"
        result = self.launch("--serial", FIRST)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.calls()), 1)
        self.assertFalse((self.root / "would-start-server").exists())

    def test_scrcpy_proxy_forwards_queries_and_blocks_server_kill(self):
        self.env["CHECK_PROXY"] = "1"
        result = self.launch("--serial", FIRST)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(b"host:devices-l", self.server.services)
        self.assertNotIn(b"host:kill", self.server.services)

    def test_missing_control_socket_does_not_claim_a_live_mirror_stopped(self):
        self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
        pid = self.calls()[0]["pid"]
        (self.state / "phone-1.sock").unlink()
        try:
            result = self.run_mirror("--stop")
            self.assertNotEqual(result.returncode, 0)
            self.assertNotIn("stopped", result.stdout)
            os.kill(pid, 0)
        finally:
            os.kill(pid, signal.SIGTERM)

    def test_non_adb_listener_is_rejected_before_any_client_executes(self):
        self.server.response = b"HTTP error"
        result = self.launch()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.adb_calls(), [])
        self.assertEqual(self.calls(), [])

    def test_unrelated_fifo_writer_is_not_signaled(self):
        self.state.mkdir(mode=0o700, parents=True)
        fifo = self.state / "phone-1.pipe"
        os.mkfifo(fifo)
        fd = os.open(fifo, os.O_RDWR)
        try:
            with subprocess.Popen(["/bin/sleep", "60"], stdout=fd) as unrelated:
                try:
                    (self.state / "phone-1.pid").write_text(f"{unrelated.pid}\n")
                    self.run_mirror("--stop")
                    self.assertIsNone(unrelated.poll())
                finally:
                    if unrelated.poll() is None:
                        unrelated.terminate()
        finally:
            os.close(fd)

    def test_scrcpy_inventory_does_not_leak_a_newly_attached_serial(self):
        new_serial = "fixture:new"
        self.env.update(FAIL_MIRROR="1", DEVICES=f"{FIRST} device model:Z_Model\n",
                        NEW_SERIAL=new_serial)
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        log = (self.state / "phone-1.log").read_text()
        self.assertNotIn("ERROR:", log)
        self.assertNotIn(new_serial, log)
        self.assertEqual(log, "INFO: 20 fps (+2 frames skipped)\n")
