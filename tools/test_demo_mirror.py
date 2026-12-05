# SPDX-License-Identifier: Apache-2.0
import json
import os
import shlex
import shutil
import signal
import socket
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
IDLE_STATUS = (
    "Phone 1 (unknown model) is not running. Start the launcher to open its mirror.\n"
    "Phone 2 (unknown model) is not running. Start the launcher to open its mirror.\n"
)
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
            self.request.sendall(self.server.response)
        elif service == b"host:devices-l":
            if self.server.stall_inventory.is_set():
                self.server.release_inventory.wait(10)
                return
            inventory = self.server.inventory.read_bytes()
            self.request.sendall(f"OKAY{len(inventory):04x}".encode() + inventory)


@unittest.skipUnless(sys.platform.startswith(("darwin", "linux")), "Requires macOS or Linux")
class MirrorTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory(prefix="mirror tests ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        server = socketserver.TCPServer(("127.0.0.1", 0), FakeServer)
        self.launcher = self.root / LAUNCHER.name
        # Isolate all wire traffic from a real adb listener on the test host.
        original = LAUNCHER.read_text()
        isolated = original.replace("/dev/tcp/127.0.0.1/5037",
                                    f"/dev/tcp/127.0.0.1/{server.server_address[1]}")
        if isolated == original and server.server_address[1] != 5037:
            self.fail("Could not isolate the launcher from the real adb port")
        self.launcher.write_text(isolated)
        self.launcher.chmod(0o755)
        server.inventory = self.root / "inventory"
        server.stall_inventory = threading.Event()
        server.release_inventory = threading.Event()
        server.services = []
        server.response = b"OKAY00040029"
        thread = threading.Thread(target=lambda: server.serve_forever(poll_interval=0.05), daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(thread.join)
        self.addCleanup(server.shutdown)
        self.addCleanup(server.release_inventory.set)
        self.server = server
        self.state = self.root / "Library/Logs/PhoneMirror"
        self.env = {**os.environ, "HOME": str(self.root), "TRACE": str(self.root),
                    "PATH": f"{self.root}:/usr/bin:/bin:/usr/sbin", "DEVICES": TWO}
        for name in ("ADB", "SERVER", "FAIL_MIRROR", "NO_SERVER", "IGNORE_TERM", "EXTRA_SERIAL",
                     "NEW_SERIAL", "BASH_ENV", "START_GATE"):
            self.env.pop(name, None)
        for name, protocol in (("adb", "1.0.41"), ("other adb", "1.0.40"), ("matching adb", "1.0.41")):
            self.fake(name, f"""
import json, os, sys
trace = "scrcpy-adb-calls" if os.getenv("SCRCPY_ADB") else "adb-calls"
with open(os.path.join(os.environ["TRACE"], trace), "a") as out:
    out.write(json.dumps([{name!r}, *sys.argv[1:]]) + "\\n")
with open(os.path.join(os.environ["TRACE"], "adb-env"), "w") as out:
    json.dump(list(os.environ), out)
if sys.argv[1:] == ["version"]:
    print("Android Debug Bridge version {protocol}")
elif os.getenv("SCRCPY_ADB") and (
        sys.argv[1:] == ["start-server"] or sys.argv[1:3] == ["-s", os.environ["CAPTURE_SERIAL"]]
        and sys.argv[3:] == ["shell", "capture"]):
    pass
else:
    sys.exit(4)
""")
        self.fake_scrcpy("""
import json, os, signal, subprocess, sys, time
from pathlib import Path
serial = sys.argv[1].partition("=")[2]
call = dict(args=sys.argv[1:], adb=os.environ["ADB"], pid=os.getppid(), child=os.getpid(), env=list(os.environ))
path = Path(os.environ["TRACE"]) / ("call-" + str(os.getpid()))
pending = path.with_name("." + path.name)
pending.write_text(json.dumps(call))
pending.rename(path)
adb_env = {**os.environ, "SCRCPY_ADB": "1", "CAPTURE_SERIAL": serial}
if os.environ["ADB"] != "unused":
    subprocess.run([os.environ["ADB"], "start-server"], env=adb_env, check=True)
    subprocess.run([os.environ["ADB"], "-s", serial, "shell", "capture"], env=adb_env, check=True)
for arg in sys.argv[1:]:
    if arg.startswith("--record="):
        Path(arg.partition("=")[2]).write_text("recorded")
if os.getenv("IGNORE_TERM"):
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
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
    time.sleep(float(os.getenv("FAIL_DELAY", "0")))
    sys.exit(7)
print("INFO: connected " + serial, flush=True)
time.sleep(60)
""")
        self.fake("lsof", """
import os, sys
args = sys.argv[1:]
server = os.getenv("SERVER", os.path.join(os.environ["TRACE"], "adb"))
if args == ["-nP", "-iTCP@127.0.0.1:5037", "-sTCP:LISTEN", "-t"]:
    if os.getenv("START_GATE"):
        gate = int(os.environ["START_GATE"])
        os.write(gate, b"1")
        os.read(gate, 1)
        os.close(gate)
    if os.getenv("NO_SERVER"):
        sys.exit(1)
    print("42")
elif args == ["-a", "-p", "42", "-d", "txt", "-Fn"] and server:
    print("p42\\nn" + server)
else:
    sys.exit(2)
""")
        sleep = self.root / "sleep"
        sleep.write_text('#!/bin/sh\n[ "$1" != 0.5 ] || [ -n "$REAL_POLL" ] || set -- 0.08\n'
                         'exec /bin/sleep "$@"\n')
        sleep.chmod(0o755)
        self.addCleanup(self.stop_fixtures)

    def fake_scrcpy(self, code):
        script = self.root / "scrcpy-fixture.py"
        script.write_text(code)
        # Keep the native fake's process identity while its Python child simulates scrcpy.
        source = self.root / "scrcpy-fixture.c"
        source.write_text(r"""
#include <signal.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <unistd.h>

static pid_t child;
static void terminate(int sig) { kill(child, sig); }

int main(int argc, char **argv) {
    char *args[argc + 2];
    args[0] = getenv("FIXTURE_PYTHON");
    args[1] = getenv("FIXTURE_SCRIPT");
    for (int i = 1; i <= argc; i++) args[i + 1] = argv[i];
    child = fork();
    if (child == 0) {
        execv(args[0], args);
        _exit(4);
    }
    if (child < 0) return 5;
    signal(SIGTERM, terminate);
    int status;
    while (waitpid(child, &status, 0) == -1) {}
    return WIFEXITED(status) ? WEXITSTATUS(status) : 1;
}
""")
        subprocess.run(["/usr/bin/cc", str(source), "-o", str(self.root / "scrcpy with spaces")],
                       check=True, capture_output=True)
        self.env.update(FIXTURE_PYTHON=sys.executable, FIXTURE_SCRIPT=str(script))

    def fake(self, name, code):
        path = self.root / name
        path.write_text("#!/bin/sh\nexec " + shlex.quote(sys.executable)
                        + " -c " + shlex.quote(code) + ' "$@"\n')
        path.chmod(0o755)

    def run_mirror(self, *args):
        self.server.inventory.write_text(self.env["DEVICES"])
        return subprocess.run([str(self.launcher), *args], env=self.env, text=True,
                              capture_output=True, check=False, timeout=20)

    def launch(self, *args):
        return self.run_mirror("--scrcpy", str(self.root / "scrcpy with spaces"),
                               "--screen", "1500x1000", *args)

    def stop(self):
        self.run_mirror("--stop")

    def stop_fixtures(self):
        try:
            self.stop()
        finally:
            # The native fixture can have a Python child when testing SIGKILL.
            for call in self.calls():
                for pid in (call["child"], call["pid"]):
                    if self.process_running(pid):
                        try:
                            os.kill(pid, signal.SIGKILL)
                        except ProcessLookupError:
                            pass

    @staticmethod
    def process_running(pid):
        result = subprocess.run(["ps", "-p", str(pid), "-o", "stat="],
                                text=True, capture_output=True, check=False)
        return result.returncode == 0 and not result.stdout.lstrip().startswith("Z")

    def assert_process_stopped(self, pid):
        deadline = time.monotonic() + 2
        while self.process_running(pid):
            self.assertLess(time.monotonic(), deadline, f"Fixture process {pid} is still running")
            time.sleep(0.02)

    def calls(self):
        return [json.loads(path.read_text()) for path in self.root.glob("call-*")]

    def adb_calls(self, name="adb-calls"):
        trace = self.root / name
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
        self.assertEqual(self.adb_calls(), [["matching adb", "version"]])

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
        first, second = sorted(call["args"] for call in self.calls())
        for args, serial, model, x, side in (
                (first, FIRST, "Z Model", 0, "left"), (second, SECOND, "A Model", 750, "right")):
            self.assertEqual(args[:-1], self.expected(serial, model, x, 750) + ["--window-borderless"])
            self.assertRegex(args[-1], rf"^--record={records}/mirror-{side}-[0-9]{{8}}-[0-9]{{6}}\.mp4$")

    def test_default_uses_running_server_and_same_protocol_override_is_allowed(self):
        self.env["SERVER"] = str(self.root / "matching adb")
        self.env["ADB"] = str(self.root / "other adb")
        default = self.launch("--dry-run")
        explicit = self.launch("--dry-run", "--adb", str(self.root / "adb"))
        self.assertEqual(default.returncode, 0, default.stderr)
        self.assertEqual(explicit.returncode, 0, explicit.stderr)
        self.assertEqual(self.adb_calls(), [
            ["matching adb", "version"],
            ["adb", "version"],
        ])
        self.assertEqual(self.server.services, [b"host:version", b"host:devices-l"] * 2)

    def test_incompatible_adb_is_rejected_before_device_inventory(self):
        self.env["SERVER"] = str(self.root / "other adb")
        self.server.response = b"OKAY00040028"
        result = self.launch("--adb", str(self.root / "adb"))
        self.assertEqual(result.returncode, 1)
        self.assertIn("versions differ", result.stderr)
        self.assertEqual(self.adb_calls(), [["adb", "version"]])
        self.assertEqual(self.server.services, [b"host:version"])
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
        self.assertEqual(command, [f"ADB={self.root}/adb",
                                   str(self.root / "scrcpy with spaces"),
                                   *expected, command[-1]])
        self.assertRegex(command[-1], r"/mirror-left-[0-9]{8}-[0-9]{6}\.mp4$")
        self.assertEqual(self.calls(), [])
        self.assertFalse(self.state.exists())
        self.assertFalse(record.exists())

    def test_errors_and_log_files_are_redacted(self):
        self.env["FAIL_MIRROR"] = "1"
        self.env["DEVICES"] = f"{FIRST} device model:{FIRST}\n"
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertIn("The <serial> mirror stopped during startup with exit status 7.", result.stderr)
        self.assertIn("Check the USB cable and make sure the phone is unlocked.", result.stderr)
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
        self.assertEqual(self.run_mirror("--status").stdout.splitlines()[0],
                             "Phone 1 (Z_Model) is running. Use --stop to close its mirror.")
        own_pid = self.calls()[0]["pid"]
        with subprocess.Popen([str(self.root / "scrcpy with spaces"), "--serial=fixture:other"],
                              env={**self.env, "ADB": "unused"}, stdout=subprocess.DEVNULL) as other:
            try:
                _, started, path, *_ = (self.state / "phone-1.pid").read_text().splitlines()
                actual = subprocess.check_output(["ps", "-p", str(other.pid), "-o", "lstart="],
                                                 text=True).strip()
                old_start = started.replace(started.strip()[-4:], "1970")
                self.assertNotEqual(actual, old_start)
                (self.state / "phone-2.pid").write_text(f"{other.pid}\n{old_start}\n{path}\n")
                stopped = self.run_mirror("--stop")
                self.assertEqual(stopped.returncode, 0, stopped.stderr)
                self.assertEqual(stopped.stdout, "Phone 1 stopped. Start the launcher to open its mirror again.\n")
                deadline = time.monotonic() + 3
                while self.run_mirror("--status").stdout != IDLE_STATUS:
                    self.assertLess(time.monotonic(), deadline)
                self.assertIsNone(other.poll())
                self.assertNotEqual(own_pid, other.pid)
                self.assertEqual(self.adb_calls(), [["adb", "version"]])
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
            self.assertIn("Phone 1 is still running. Close its mirror window", stopped.stderr)
            os.kill(pid, 0)
            self.assertEqual(self.run_mirror("--status").stdout.splitlines()[0],
                             "Phone 1 (Z_Model) is running. Use --stop to close its mirror.")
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
        self.assertEqual(self.run_mirror("--status").stdout, IDLE_STATUS)

    def test_delayed_startup_failure_leaves_the_other_mirror_running(self):
        self.env.update(FAIL_MIRROR=SECOND, FAIL_DELAY="4", REAL_POLL="1")
        started = time.monotonic()
        result = self.launch()
        self.assertGreaterEqual(time.monotonic() - started, 10)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("The A_Model mirror stopped during startup with exit status 7.", result.stderr)
        self.assertIn("The Z_Model mirror is running and its window should be open.", result.stdout)
        stopped, live = sorted(self.calls(), key=lambda call: call["args"][0], reverse=True)
        self.assert_process_stopped(stopped["pid"])
        self.assertTrue(self.process_running(live["pid"]))
        self.assertFalse((self.state / "phone-1.pid").exists())

    def test_signal_during_launch_cleans_up_mirrors(self):
        self.fake("sleep", """
import os, sys, time
from pathlib import Path
if sys.argv[1] == "0.5":
    root = Path(os.environ["TRACE"])
    (root / "startup-wait").touch()
    deadline = time.monotonic() + 15
    while not (root / "release-startup").exists() and time.monotonic() < deadline:
        time.sleep(0.02)
else:
    time.sleep(float(sys.argv[1]))
""")
        self.server.inventory.write_text(self.env["DEVICES"])
        args = [str(self.launcher), "--scrcpy", str(self.root / "scrcpy with spaces"),
                "--screen", "1500x1000"]
        for sig in (signal.SIGHUP, signal.SIGINT, signal.SIGTERM):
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
                        self.assert_process_stopped(call["pid"])
                    self.assertEqual(list(self.state.glob("*.pid")), [])
                    self.assertFalse((self.state / "start").exists())
                    self.assertEqual(self.run_mirror("--status").stdout, IDLE_STATUS)
                    self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
                finally:
                    self.stop()

    def test_killed_launcher_leaves_only_stoppable_mirrors(self):
        startup = self.root / "bash-env"
        startup.write_text(r"""
printf() {
    if [[ ( $PHASE == before-state && $1 == '%s\n' && $# == 6 && $slot == 1 ) ||
          ( $PHASE == between-mirrors && $1 == '%s\n' && $# == 6 && $slot == 2 ) ||
          ( $PHASE == reporting && $1 == 'Use --status to check the mirrors or --stop to close them.\n' ) ]]; then
        : > "$TRACE/crash-point"
        kill -STOP "$$"
    fi
    builtin printf "$@"
}
mv() {
    if [[ $PHASE == before-release && $slot == 1 ]]; then
        : > "$TRACE/crash-point"
        kill -STOP "$$"
    fi
    command mv "$@"
}
""")
        self.server.inventory.write_text(self.env["DEVICES"])
        args = [str(self.launcher), "--scrcpy", str(self.root / "scrcpy with spaces"),
                "--screen", "1500x1000"]
        for phase, live in (("before-state", 0), ("before-release", 0),
                            ("between-mirrors", 1), ("reporting", 2)):
            with self.subTest(phase=phase):
                marker = self.root / "crash-point"
                marker.unlink(missing_ok=True)
                for path in self.root.glob("call-*"):
                    path.unlink()
                env = {**self.env, "BASH_ENV": str(startup), "PHASE": phase}
                with subprocess.Popen(args, env=env, stdout=subprocess.DEVNULL,
                                      stderr=subprocess.DEVNULL) as launcher:
                    try:
                        deadline = time.monotonic() + 8
                        while not marker.exists() or len(self.calls()) != live:
                            self.assertIsNone(launcher.poll())
                            self.assertLess(time.monotonic(), deadline)
                            time.sleep(0.02)
                    finally:
                        launcher.kill()
                    self.assertEqual(launcher.wait(timeout=3), -signal.SIGKILL)

                if live:
                    self.assertIn("already running", self.launch().stderr)
                    self.assertEqual(len(self.calls()), live)
                    stopped = self.run_mirror("--stop")
                    self.assertEqual(stopped.returncode, 0, stopped.stderr)
                    for call in self.calls():
                        self.assert_process_stopped(call["pid"])
                restarted = self.launch("--serial", FIRST)
                self.assertEqual(restarted.returncode, 0, restarted.stderr)
                self.assertEqual(len(self.calls()), live + 1)
                self.stop()

    def test_failed_startup_report_cleans_up_mirrors(self):
        self.server.inventory.write_text(self.env["DEVICES"])
        args = [str(self.launcher), "--scrcpy", str(self.root / "scrcpy with spaces"),
                "--screen", "1500x1000"]
        with subprocess.Popen(args, env=self.env, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL) as launcher:
            launcher.stdout.close()
            self.assertNotEqual(launcher.wait(timeout=15), 0)
        self.assertEqual(len(self.calls()), 2)
        for call in self.calls():
            self.assert_process_stopped(call["pid"])
        self.assertEqual(list(self.state.glob("*.pid")), [])

    def test_term_during_startup_success_report_stops_mirrors(self):
        startup = self.root / "bash-env"
        startup.write_text(r"""
printf() {
    if [[ $1 == 'Use --status to check the mirrors or --stop to close them.\n' ]]; then kill -TERM "$$"; fi
    builtin printf "$@"
}
""")
        self.env["BASH_ENV"] = str(startup)
        result = self.launch()
        self.assertEqual(result.returncode, 143)
        self.assertEqual(len(self.calls()), 2)
        for call in self.calls():
            self.assert_process_stopped(call["pid"])
        self.assertEqual(list(self.state.glob("*.pid")), [])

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
        self.assertEqual(self.launch("--record", str(self.root)).returncode, 0)
        self.assertEqual(existing.read_text(), "keep")
        self.assertEqual(len(self.calls()), 2)

    def test_running_mirror_leaves_state_untouched_on_second_launch(self):
        self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
        # Also leave a stale record before the live slot in scan order.
        (self.state / "phone-1.pid").rename(self.state / "phone-2.pid")
        (self.state / "phone-1.pid").write_text("partial\n")
        state = {p.name: p.read_bytes() for p in self.state.iterdir()}
        calls = self.adb_calls()
        result = self.launch()
        self.assertIn("already running", result.stderr)
        self.assertEqual(result.returncode, 1)
        self.assertEqual({p.name: p.read_bytes() for p in self.state.iterdir()}, state)
        self.assertEqual(self.adb_calls(), calls)
        self.assertEqual(len(self.calls()), 1)

    def test_refuses_inventory_when_the_adb_listener_cannot_be_verified(self):
        self.env["NO_SERVER"] = "1"
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        self.assertIn("existing adb server", result.stderr)
        self.assertEqual(self.adb_calls(), [])
        self.assertEqual(self.calls(), [])
        self.assertEqual(self.server.services, [])

    def test_server_environment_overrides_do_not_reach_adb_or_scrcpy(self):
        names = ("ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_ADDRESS",
                 "ANDROID_ADB_SERVER_PORT", "SCRCPY_SERVER_PATH")
        self.env.update(dict.fromkeys(names, "fixture override"))
        self.assertEqual(self.launch("--serial", FIRST).returncode, 0)
        self.assertTrue(set(self.calls()[0]["env"]).isdisjoint(names))
        invoked = json.loads((self.root / "adb-env").read_text())
        self.assertTrue(set(invoked).isdisjoint(names))

    def test_finder_wrapper_waits_for_return_on_failure(self):
        wrapper = self.root / "demo_mirror.command"
        shutil.copy2(LAUNCHER.with_suffix(".command"), wrapper)
        sibling = self.root / LAUNCHER.name
        sibling.write_text('#!/bin/sh\nprintf "%s\\n" "$@" > "$TRACE/finder-args"\nexit 7\n')
        sibling.chmod(0o755)
        with subprocess.Popen([str(wrapper), "--dry-run"], cwd="/", env=self.env, text=True,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as finder:
            self.assertEqual(finder.stdout.readline(), "\n")
            self.assertEqual(finder.stdout.readline(), "Press Return to close.\n")
            self.assertIsNone(finder.poll())
            finder.communicate("\n", timeout=3)
            self.assertEqual(finder.returncode, 7)
        self.assertEqual((self.root / "finder-args").read_text().splitlines(),
                         ["--model", "SM-F741U1", "--model", "SM-F971U", "--dry-run"])

    def test_finder_wrapper_forwards_arguments(self):
        wrapper = self.root / "demo_mirror.command"
        shutil.copy2(LAUNCHER.with_suffix(".command"), wrapper)
        sibling = self.root / LAUNCHER.name
        sibling.write_text('#!/bin/sh\nprintf "%s\\n" "$@" > "$TRACE/finder-args"\n')
        sibling.chmod(0o755)
        for args, expected in (
                (("--stop",), ["--stop"]),
                (("--status",), ["--status"]),
                (("-h",), ["-h"]),
                (("--help", "extra argument"), ["--help", "extra argument"]),
                ((), ["--model", "SM-F741U1", "--model", "SM-F971U"])):
            with self.subTest(args=args):
                result = subprocess.run([str(wrapper), *args], cwd="/", env=self.env,
                                        stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=3)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual((self.root / "finder-args").read_text().splitlines(), expected)

    def test_stale_state_is_silently_removed(self):
        self.state.mkdir(mode=0o700, parents=True)
        (self.state / "phone-2.pid").write_text("1\nstale start\n/bin/sleep\n")
        (self.state / "phone-1.pid").write_text("partial\n")
        (self.state / "lock").mkdir()
        result = self.launch("--serial", FIRST)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stderr, "")
        self.assertFalse((self.state / "phone-2.pid").exists())
        self.assertEqual(len(self.calls()), 1)

    def test_named_models_ignore_an_unselected_third_phone(self):
        extra = "fixture:extra"
        self.env["DEVICES"] = TWO + f"{extra} device model:Other\n"
        result = self.launch("--model", "z-model", "--model", "a_mOdEl")
        self.assertEqual(result.returncode, 0, result.stderr)
        by_args = sorted(call["args"] for call in self.calls())
        self.assertEqual(by_args[0], self.expected(FIRST, "z-model", 0, 750))
        self.assertEqual(by_args[1], self.expected(SECOND, "a mOdEl", 750, 750))
        self.assertEqual(self.adb_calls(), [["adb", "version"]])
        child_commands = self.adb_calls("scrcpy-adb-calls")
        self.assertCountEqual(child_commands, [
            ["adb", "start-server"], ["adb", "start-server"],
            ["adb", "-s", FIRST, "shell", "capture"], ["adb", "-s", SECOND, "shell", "capture"],
        ])
        self.assertNotIn(extra, result.stdout + result.stderr + repr(self.calls()) + repr(child_commands))
        for path in self.state.iterdir():
            self.assertNotIn(extra, path.name + path.read_text())

    def test_unselected_unauthorized_and_offline_phones_do_not_block(self):
        self.env["DEVICES"] = TWO.splitlines()[0] + f"\n{SECOND} unauthorized\nfixture:extra offline\n"
        for selection in (("--model", "Z_Model"), ("--serial", FIRST)):
            with self.subTest(selection=selection):
                result = self.launch(*selection)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(result.stderr, "")
                self.stop()
        self.assertEqual([call["args"][0] for call in self.calls()], [f"--serial={FIRST}"] * 2)

    def test_late_model_keeps_its_slot_and_leaves_existing_pid_alone(self):
        self.env["DEVICES"] = TWO.splitlines()[1]
        args = ("--model", "Z_Model", "--model", "A_Model")
        result = self.launch(*args)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("Phone 1 (Z_Model) is not connected.", result.stdout)
        call, = self.calls()
        self.assertEqual(call["args"], self.expected(SECOND, "A Model", 750, 750))
        self.assertIn("Phone 1 (Z_Model) is not running.", self.run_mirror("--status").stdout)
        self.env["DEVICES"] = TWO
        self.assertEqual(self.launch(*args).returncode, 0)
        self.assertEqual(len(self.calls()), 2)
        self.assertIn(call, self.calls())
        self.assertTrue(self.process_running(call["pid"]))
        self.assertIn("already running", self.launch(*args).stdout)
        self.assertEqual(len(self.calls()), 2)

    def test_rejects_absent_ambiguous_or_mixed_selection(self):
        for args, message in (
                (("--model", "Missing"), "No connected phones."),
                (("--model", "Z_Model"), "More than one phone matches Z_Model."),
                (("--model", "Z_Model", "--serial", FIRST), "Use --model or --serial on its own.")):
            with self.subTest(args=args):
                self.env["DEVICES"] = TWO + "fixture:extra device model:z-model\n"
                result = self.launch(*args)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(message, result.stderr)
                self.assertEqual(self.calls(), [])
                if args[-1] == "Missing":
                    self.assertEqual(result.stdout, "Phone 1 (Missing) is not connected.\n")

    def test_simultaneous_starts_open_only_one_set_of_mirrors(self):
        self.server.inventory.write_text(TWO)
        args = [str(self.launcher), "--scrcpy", str(self.root / "scrcpy with spaces"),
                "--screen", "1500x1000", "--model", "Z_Model", "--model", "A_Model"]
        message = "Another start is still running. Wait for its windows, then run --status.\n"
        # The first launcher has the claim when its fake lsof reaches this gate.
        test_gate, fixture_gate = socket.socketpair()
        with test_gate, fixture_gate:
            fd = fixture_gate.fileno()
            env = {**self.env, "START_GATE": str(fd)}
            with subprocess.Popen(args, env=env, pass_fds=(fd,), text=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE) as first:
                fixture_gate.close()
                try:
                    test_gate.settimeout(12)
                    self.assertEqual(test_gate.recv(1), b"1")
                    second = subprocess.run(args, env=self.env, text=True, capture_output=True,
                                            check=False, timeout=12)
                    self.assertEqual(second.returncode, 0, second.stderr)
                    self.assertEqual(second.stdout, message)
                finally:
                    test_gate.close()
                stdout, stderr = first.communicate(timeout=12)
                self.assertEqual(first.returncode, 0, (stdout, stderr))
                self.assertNotIn(message, stdout)
        self.assertEqual(len(self.calls()), 2)
        self.assertFalse((self.state / "start").exists())

    def test_dead_and_old_claims_are_taken_over_silently(self):
        claim = self.state / "start"
        self.state.mkdir(mode=0o700, parents=True)
        with subprocess.Popen(["/usr/bin/true"]) as dead:
            dead.wait()
        for owner, age in ((dead.pid, 0), (os.getpid(), 61)):
            with self.subTest(age=age):
                claim.mkdir()
                (claim / str(owner)).touch()
                stamp = time.time() - age
                os.utime(claim, (stamp, stamp))
                result = self.launch("--model", "Z_Model")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertNotIn("Another start", result.stdout)
                self.assertFalse(claim.exists())
                self.stop()

    def test_failed_recording_can_retry_in_the_same_directory(self):
        self.fake("date", """
import sys
print("20261205-091530" if sys.argv[1] == "+%Y%m%d-%H%M%S" else "1796462130")
""")
        self.env.update(FAIL_MIRROR="1", FAIL_DELAY="0.6")
        records = self.root / "recordings"
        result = self.launch("--record", str(records))
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertIn("stopped during startup", result.stderr)
        self.assertTrue((records / "mirror-left-20261205-091530.mp4").exists())
        del self.env["FAIL_MIRROR"]
        result = self.launch("--record", str(records))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("The A_Model mirror is running", result.stdout)
        self.assertIn("The Z_Model mirror is running", result.stdout)
        self.assertEqual(len(list(records.glob("*.mp4"))), 4)
        self.assertTrue((records / "mirror-left-20261205-091530-1.mp4").exists())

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

    def test_recording_accepts_a_symlink_to_a_directory(self):
        target = self.root / "physical recordings"
        target.mkdir()
        alias = self.root / "recordings"
        alias.symlink_to(target, target_is_directory=True)

        result = self.launch("--serial", FIRST, "--record", str(alias))

        self.assertEqual(result.returncode, 0, result.stderr)
        call, = self.calls()
        self.assertEqual(Path(call["args"][-1].removeprefix("--record=")).parent, target)

    def test_recording_creates_a_directory_under_a_symlink(self):
        target = self.root / "physical recordings"
        target.mkdir()
        alias = self.root / "recordings"
        alias.symlink_to(target, target_is_directory=True)
        records = target / "new-folder"

        result = self.launch("--serial", FIRST, "--record", str(alias / "new-folder"))

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(records.is_dir())
        call, = self.calls()
        self.assertEqual(Path(call["args"][-1].removeprefix("--record=")).parent, records)

    def test_recording_rejects_symlinks_to_missing_paths_and_files(self):
        regular_file = self.root / "regular-file"
        regular_file.touch()
        alias = self.root / "recordings"
        for target in (self.root / "missing", regular_file):
            with self.subTest(target=target.name):
                alias.symlink_to(target)
                result = self.launch("--serial", FIRST, "--record", str(alias))
                self.assertEqual(result.returncode, 1, result.stderr)
                self.assertIn("Choose an accessible recording directory.", result.stderr)
                self.assertEqual(self.calls(), [])
                alias.unlink()

    def test_dry_run_accepts_a_recording_directory_symlink(self):
        target = self.root / "physical recordings"
        target.mkdir()
        alias = self.root / "recordings"
        alias.symlink_to(target, target_is_directory=True)

        result = self.launch("--serial", FIRST, "--dry-run", "--record", str(alias))

        self.assertEqual(result.returncode, 0, result.stderr)
        record_arg = shlex.split(result.stdout)[-1]
        self.assertEqual(Path(record_arg.removeprefix("--record=")).parent, target)
        self.assertEqual(list(target.iterdir()), [])
        self.assertEqual(self.calls(), [])
        self.assertFalse(self.state.exists())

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

    def test_inventory_timeout_starts_nothing(self):
        self.server.stall_inventory.set()
        start = time.monotonic()
        result = self.launch()
        self.assertLess(time.monotonic() - start, 6)
        self.assertEqual(result.returncode, 1)
        self.assertIn("Could not list phones", result.stderr)
        self.assertEqual(self.adb_calls(), [["adb", "version"]])
        self.assertEqual(self.server.services, [b"host:version", b"host:devices-l"])
        self.assertEqual(self.calls(), [])

    def test_non_adb_listener_is_rejected_before_any_client_executes(self):
        self.server.response = b"HTTP error"
        result = self.launch()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.adb_calls(), [])
        self.assertEqual(self.calls(), [])

    def test_matching_start_time_with_another_command_is_not_signaled(self):
        self.state.mkdir(mode=0o700, parents=True)
        with subprocess.Popen(["/bin/sleep", "60"]) as unrelated:
            try:
                started = subprocess.check_output(
                    ["ps", "-p", str(unrelated.pid), "-o", "lstart="],
                    text=True, env={**self.env, "LC_ALL": "C"},
                )
                (self.state / "phone-1.pid").write_text(
                    f"{unrelated.pid}\n{started}{self.root / 'scrcpy with spaces'}\n"
                )
                self.run_mirror("--stop")
                self.assertIsNone(unrelated.poll())
            finally:
                if unrelated.poll() is None:
                    unrelated.terminate()

    def test_scrcpy_inventory_does_not_leak_a_newly_attached_serial(self):
        new_serial = "fixture:new"
        self.env.update(FAIL_MIRROR="1", DEVICES=f"{FIRST} device model:Z_Model\n",
                        NEW_SERIAL=new_serial)
        result = self.launch()
        self.assertEqual(result.returncode, 1)
        log = (self.state / "phone-1.log").read_text()
        self.assertNotIn("ERROR:", log)
        self.assertNotIn(new_serial, result.stdout + result.stderr)
        self.assertNotIn(new_serial, log)
        self.assertEqual(log, "INFO: 20 fps (+2 frames skipped)\n")
