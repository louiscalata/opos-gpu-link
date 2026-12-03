#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Read existing USB, phone service and companion state; request one disposable completion."""

import datetime
import json
import os
import plistlib
import re
import shlex
import shutil
import subprocess
import sys
import time
from pathlib import Path

PACKAGE = "os.opos.launcher"
JOB = "os.opos.gpulink.companion"


def read(*argv, timeout=5, data=None):
    try:
        result = subprocess.run(argv, input=data, capture_output=True, text=True,
                                errors="replace", timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired):
        return None
    return result.stdout if result.returncode == 0 else None


def number(pattern, value):
    match = re.search(pattern, value or "", re.MULTILINE)
    return int(match[1]) if match else None


def usb_ready(listing, serial):
    return any(parts[:2] == [serial, "device"] and
               any(field.startswith("usb:") for field in parts[2:])
               for parts in map(str.split, (listing or "").splitlines()))


def forward_ports(listing, serial):
    return [int(match[1]) for match in re.finditer(
        rf"^{re.escape(serial)} tcp:(\d+) tcp:8767\s*$", listing or "", re.MULTILINE)]


def build_check(main, commit, expected, installed):
    if not re.fullmatch("[a-f0-9]{40}", commit) or not re.fullmatch("[a-f0-9]{64}", expected):
        return "FAIL", "trusted build commit and APK digest required"
    if installed != expected:
        detail = "installed APK differs from reference" if installed else "installed APK unreadable"
        return "FAIL", detail
    if not re.fullmatch("[a-f0-9]{40}", main):
        return "WARN", f"receipt {commit[:8]} verified; current github/main unavailable"
    if main != commit:
        return "WARN", f"receipt {commit[:8]} verified; main is {main[:8]}"
    return "PASS", f"main {main[:8]} verified"


def crash_grade(log, installed_at=None):
    if log is None:
        return "FAIL", "crash buffer unavailable"
    process = re.compile(r"(?<![\w.])" + re.escape(PACKAGE) + r"(?=[:\s,/]|$)")
    retained = [line for line in log.splitlines() if process.search(line)]
    if not retained:
        return "PASS", "no GPU Link crash retained"
    if installed_at is not None and all(
            (stamp := re.match(r"^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?=\.)", line))
            and stamp[0] < installed_at for line in retained):
        return "WARN", "GPU Link crashes predate the current install"
    return "FAIL", "GPU Link crash retained"


def package_update_time(details):
    match = re.search(r"^\s*lastUpdateTime=(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})\s*$",
                      details or "", re.MULTILINE)
    return match[1] if match else None


def http(port, path, budget=3, payload=None):
    args = ("/usr/bin/curl", "-q", "-fsS", "--noproxy", "*", "--max-time", str(budget),
            "--max-filesize", "262144")
    if payload is not None:
        args += ("-H", "Content-Type: application/json", "--data-binary", "@-")
    return read(*args, f"http://127.0.0.1:{port}{path}",
                timeout=budget + 1, data=json.dumps(payload) if payload is not None else None)


def object_reply(body):
    try:
        value = json.loads(body or "")
    except ValueError:
        return {}
    return value if isinstance(value, dict) else {}


def completion_works(body):
    try:
        message = object_reply(body)["choices"][0]["message"]["content"]
    except (KeyError, IndexError, TypeError):
        return False
    return isinstance(message, str) and bool(message.strip())


def link_identity(body):
    reply = object_reply(body)
    epoch = reply.get("epoch")
    label = reply.get("label")
    version = reply.get("proto")
    # This script also runs standalone over SSH. Match the companion's hello contract.
    if (reply.keys() == {"proto", "epoch", "label"}
            and type(version) is int and version in (1, 2)
            and isinstance(epoch, str) and re.fullmatch("[a-f0-9]{32}", epoch)
            and isinstance(label, str)
            and re.fullmatch("[A-Za-z0-9](?:[A-Za-z0-9 -]{0,22}[A-Za-z0-9])?", label)):
        return version, epoch, label
    return None


def ntp_bounds(output):
    match = re.search(r"^([+-]\d+\.\d+) \+/- (\d+\.\d+) ", output or "", re.MULTILINE)
    return tuple(map(float, match.groups())) if match else None


def extra_pane_status(body):
    models = object_reply(body).get("models")
    if not isinstance(models, list):
        return "phone model inventory unavailable"
    pane = next((item for item in models if isinstance(item, dict) and item.get("pane") == "g1"), None)
    if pane is None:
        return "g1 is missing"
    return "g1 ready" if pane.get("ready") is True else "g1 is unavailable"


def probe_phone(read_adb, forwards, serial, name, build, row, check_extra=False):
    def adb(*args):
        return read_adb("-s", serial, *args)

    def phone_http(port, path, headers_only=False):
        request = f"GET {path} HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nConnection: close\r\n\r\n"
        command = f"printf %s {shlex.quote(request)} | nc -w 2 -W 2 127.0.0.1 {port}"
        if headers_only:
            command += " | head -n 1"
        result = adb("shell", command)
        if not re.match(r"HTTP/1\.[01] 200\b", result or ""):
            return None
        return result.partition("\n\n")[2]

    def phone_models():
        page = "GET /ai HTTP/1.1\r\nHost: 127.0.0.1:8765\r\nConnection: close\r\n\r\n"
        api = ("GET /api/ai HTTP/1.1\r\nHost: 127.0.0.1:8765\r\n"
               "X-OPOS-Token: %s\r\nConnection: close\r\n\r\n")
        token = r's/.*<meta[[:space:]]*name="opos-token"[[:space:]]*content="\([A-Za-z0-9_-]*\)".*/\1/p'
        command = (
            f'token=$(printf %s {shlex.quote(page)} | nc -w 2 -W 2 127.0.0.1 8765'
            f' | sed -n {shlex.quote(token)} | head -n 1); '
            f'[ -n "$token" ] && printf {shlex.quote(api)} "$token" | nc -w 2 -W 2 127.0.0.1 8765'
        )
        result = adb("shell", command)
        if not re.match(r"HTTP/1\.[01] 200\b", result or ""):
            return None
        return result.partition("\n\n")[2]

    def report(check, ok, detail, hint, severity="FAIL"):
        row(f"{name} {check}", "PASS" if ok else severity, detail, hint)

    apk = re.findall(r"^package:(/[^\r\n]+)$",
                     adb("shell", "pm", "path", PACKAGE) or "", re.MULTILINE)
    sha = None
    if len(apk) == 1:
        output = adb("shell", "sha256sum " + shlex.quote(apk[0]))
        match = re.match(r"[a-f0-9]{64}\b", output or "")
        sha = match[0] if match else None
    grade, detail = build_check(*build, sha)
    row(f"{name} build", grade, detail, "Check the trusted APK receipt and review upstream drift.")
    installed_at = package_update_time(adb("shell", "dumpsys", "package", PACKAGE))
    grade, detail = crash_grade(adb("logcat", "-b", "crash", "-d", "-v", "threadtime", "-v", "year"),
                                installed_at)
    row(f"{name} crash", grade, detail, "Review crash time and stack before using this phone.")

    level = number(r"^\s*level:\s*(\d+)\s*$", adb("shell", "dumpsys", "battery"))
    valid_level = level is not None and 0 <= level <= 100
    report("battery", valid_level and level >= 30, f"{level}%" if valid_level else "unknown",
           "Charge to at least 30%.", "WARN")

    settings = adb("shell", "settings get system screen_off_timeout; "
                   "settings get global stay_on_while_plugged_in; settings get global zen_mode; "
                   "settings get global auto_time; date +%s")
    fields = (settings or "").splitlines()
    timeout, stay, zen, automatic, epoch = [
        int(value) if re.fullmatch(r"\d+", value) else None
        for value in (fields + [""] * 5)[:5]
    ]
    report("screen", timeout is not None and timeout >= 600000 and bool((stay or 0) & 3),
           f"timeout {timeout} ms, AC/USB mask {stay}", "Use 10 min and Stay awake on AC/USB.", "WARN")
    report("DND", zen in (1, 2, 3), {0: "off", 1: "priority only", 2: "silence", 3: "alarms only"}.get(zen, "unknown"),
           "Enable DND and preview notification exceptions.", "WARN")
    skew = round(abs(time.time() - epoch)) if epoch is not None else None
    report("clock", skew is not None and skew <= 5 and automatic == 1,
           f"Mac skew {skew} s, automatic {'on' if automatic == 1 else 'off/unknown'}",
           "Verify automatic date/time on the phone and Mac.")

    report("8765", phone_http(8765, "/ai", headers_only=True) is not None, "app API GET /ai",
           "Inspect the Termux app API and phone-service status.")
    if check_extra:
        extra = extra_pane_status(phone_models())
        report("g1", extra == "g1 ready", extra,
               "Check the extra computer model in the phone's Models list.")
    identity = link_identity(phone_http(8767, "/v1/hello"))
    report("8767", bool(identity), "Link GET /v1/hello",
           "Inspect the Termux Link listener.")
    processes = adb("shell", "ps", "-A", "-o", "STAT,NAME") or ""
    alive = bool(re.search(r"^\s*[^ZX\s]\S*\s+llama-server\s*$", processes, re.MULTILINE))
    report("llama-server", alive, "live process" if alive else "live process missing",
           "Review the phone model runtime in Termux.")
    boot = adb("shell", "pm", "path", "com.termux.boot")
    hook = adb("shell", "run-as com.termux test -x files/home/.termux/boot/50-opos-gpu-link && echo present")
    report("boot hook", bool((boot or "").startswith("package:") and (hook or "").strip() == "present"),
           "Termux:Boot + executable hook" if hook else "hook absent or inaccessible",
           "Verify Termux:Boot and the executable hook in Termux.")
    ports = forward_ports(forwards, serial)
    answering = bool(ports and identity) and all(link_identity(http(port, "/v1/hello")) == identity for port in ports)
    report("USB forward", answering, f"{len(ports)} forward(s) to 8767",
           "Check the companion USB connection and forward ownership.")


def listeners(output):
    pid = None
    for line in (output or "").splitlines():
        if re.fullmatch(r"p\d+", line):
            pid = int(line[1:])
        if pid is not None and re.search(r":\d+$", line) and line.startswith("n"):
            yield pid, int(line.rsplit(":", 1)[1])


def process_family(output, root):
    family = {root} if root else set()
    parents = [tuple(map(int, line.split())) for line in (output or "").splitlines()
               if re.fullmatch(r"\s*\d+\s+\d+\s*", line)]
    while True:
        enlarged = family | {pid for pid, parent in parents if parent in family}
        if enlarged == family:
            return family
        family = enlarged


def plist_option(args, name):
    return args[args.index(name) + 1] if name in args and args[-1] != name else None


def phone_targets(args):
    serials = [args[index + 1] for index, flag in enumerate(args[:-1]) if flag == "--serial"]
    if (args[-1:] == ["--serial"] or len(serials) != 2 or len(set(serials)) != 2
            or any(not serial or serial.startswith("-") for serial in serials)):
        return []
    return [(f"Phone {index}", serial) for index, serial in enumerate(serials, 1)]


def listener_uses_model(pid, model_path):
    command = read("/bin/ps", "-ww", "-p", str(pid), "-o", "command=") or ""
    paths = re.findall(r"(?:^|\s)(?:-m|--model)[= \t]+(.+?)(?=[ \t]+-\S|\s*$)", command)
    return paths == [model_path]


def mac_checks(row, budget, allowed_ports, model_path, second_model=""):
    def report(check, ok, detail, hint, severity="FAIL"):
        row(f"Mac {check}", "PASS" if ok else severity, detail, hint)

    job = read("/bin/launchctl", "print", f"gui/{os.getuid()}/{JOB}")
    pid = number(r"^\tpid = (\d+)\s*$", job)
    running = pid is not None and bool(re.search(r"^\tstate = running\s*$", job or "", re.MULTILINE))
    report("launchd", running, "companion running" if running else "companion job unavailable",
           "Check the logged-in GUI user and companion logs.")
    args = re.search(r"^\targuments = \{\n(.*?)^\t\}", job or "", re.MULTILINE | re.DOTALL)
    port_text = plist_option([line.strip() for line in args[1].splitlines()], "--port") if args else None
    port = int(port_text) if port_text and port_text.isdecimal() else 38400
    family = process_family(read("/bin/ps", "-axo", "pid=,ppid="), pid)
    ports = set(listeners(read("/usr/sbin/lsof", "-nP", "-iTCP", "-sTCP:LISTEN", "-Fpfn")))
    if second_model:
        checks = (("gpu", model_path), ("g1", second_model))
        for pane, path in checks:
            candidates = {
                local for _, local in ports
                if path and model_path != second_model and Path(path).is_file()
                and all(owner in family and listener_uses_model(owner, path)
                        for owner, bound in ports if bound == local)
            }
            ready = len(candidates) == 1 and running and bool(
                object_reply(http(next(iter(candidates)), "/health")).get("status") == "ok")
            report(pane, ready, f"healthy configured model: {Path(path).name}" if ready
                   else "configured model has no unique healthy owned listener",
                   "Check the expected model path, process ownership and health.")
        row("Mac completion", "WARN", "verify both computer answers on the presentation phone",
            "Send one question and verify that gpu and g1 both show text and reach Done.")
    else:
        owners = {owner for owner, local in ports if local == port}
        healthy = bool(running and owners and owners <= family and
                       object_reply(http(port, "/health")).get("status") == "ok")
        report("health", healthy, f"companion port {port}", "Check the job owns the port and review its health log.")
        data = object_reply(http(port, "/v1/models")).get("data") if healthy else None
        model = next((item["id"] for item in data if isinstance(item, dict)
                      and isinstance(item.get("id"), str) and item["id"]), None) if isinstance(data, list) else None
        protected = bool(healthy and not isinstance(data, list) and model_path and Path(model_path).is_file()
                         and all(listener_uses_model(owner, model_path) for owner in owners))
        model_detail = "model listed" if model else "no verified loaded model"
        if protected:
            model_detail = f"model {Path(model_path).name} loaded (key-protected server)"
        report("model", bool(model) or protected, model_detail,
               "Check the configured model and wait for ready.")
        if protected:
            row("Mac completion", "WARN", "key-protected server: verify completion on the presentation phone",
                "On the presentation phone, send a short question. Verify that the MacBook row shows answer text and reaches Done.")
        else:
            start = time.monotonic()
            answer = http(port, "/v1/chat/completions", budget, {
                "model": model, "messages": [{"role": "user", "content": "Reply with OK. /no_think"}],
                "max_tokens": 12, "temperature": 0, "stream": False,
                "chat_template_kwargs": {"enable_thinking": False},
            }) if model else None
            elapsed = time.monotonic() - start
            report("completion", completion_works(answer) and elapsed <= budget,
                   f"{elapsed:.1f}s / {budget}s budget" if model else "blocked by model/health",
                   "Check model load and latency, then rerun while idle.")

    battery = read("/usr/bin/pmset", "-g", "batt") or ""
    power = read("/usr/bin/pmset", "-g")
    ac = "Now drawing from 'AC Power'" in battery
    disabled = number(r"^\s*SleepDisabled\s+(\d+)\b", power) == 1
    lid = read("/usr/sbin/ioreg", "-r", "-k", "AppleClamshellState", "-d", "1") or ""
    closed = re.search(r'"AppleClamshellState" = (Yes|No)', lid)
    report("AC", ac, "AC power" if ac else "AC power unverified", "Connect the Mac to AC.")
    report("sleep", disabled, f"SleepDisabled {'1' if disabled else 'off/unknown'}",
           "Check the approved disablesleep setting.")
    report("lid", bool(closed and (closed[1] == "No" or (ac and disabled))),
           ("closed, awake" if closed[1] == "Yes" else "open") if closed else "unknown",
           "Keep the lid open if closed-lid power is unverified.")
    stat = os.statvfs(Path.home())
    gib = stat.f_bavail * stat.f_frsize / 1024**3
    report("disk", gib >= 20, f"{gib:.1f} GiB free", "Make at least 20 GiB available.", "WARN")
    free = number(r"memory free percentage:\s*(\d+)%", read("/usr/bin/memory_pressure", "-Q"))
    report("memory", free is not None and free >= 20, f"{free}% available" if free is not None else "unknown",
           "Close unrelated workloads until available memory is at least 20%.", "WARN")

    focus = object_reply(read("/bin/cat", str(Path.home() / "Library/DoNotDisturb/DB/Assertions.json")))
    records = focus.get("data")
    assertions = records[0].get("storeAssertionRecords", []) if (
        isinstance(records, list) and records and isinstance(records[0], dict)) else None
    report("Focus", bool(assertions), "Focus assertion present" if assertions else (
        "no active assertion found" if assertions == [] else "unknown"),
        "Confirm Do Not Disturb and exceptions in Control Center.", "WARN")
    # Query only. Neither of sntp's clock-setting options is used.
    bounds = ntp_bounds(read("/usr/bin/sntp", "-t", "2", "time.apple.com", timeout=3))
    wall = datetime.datetime.now().astimezone().strftime("%Y-%m-%d %H:%M:%S %Z")
    if bounds is None:
        row("Mac clock", "WARN", f"{wall}, NTP unavailable",
            "Compare wall clock and time zone with an independent clock.")
    else:
        offset, uncertainty = bounds
        grade = "PASS" if abs(offset) + uncertainty <= 5 else (
            "FAIL" if abs(offset) - uncertainty > 5 else "WARN")
        row("Mac clock", grade, f"{wall}, offset {offset:+.2f}s",
            "Verify automatic date/time and the expected time zone.")
    row("Wi-Fi / Bluetooth", "PASS", "USB transport only", "—")

    suspects = set()
    for owner, local in ports:
        if local < 1024 or local in allowed_ports or owner in family:
            continue
        command = read("/bin/ps", "-p", str(owner), "-o", "command=") or ""
        if re.search(r"llama-server|mlx_lm\.server|http\.server|gpu_link_(?:health|e2e|validate)|"
                     r"vite|uvicorn|/tmp/[^ ]*(?:server|proxy)", command):
            suspects.add(local)
    report("temp servers", bool(ports) and not suspects,
           "review ports " + ", ".join(map(str, sorted(suspects))) if suspects else (
               "no matching listeners" if ports else "listener inventory unavailable"),
           "Identify the owner and approve only intentional listeners.", "WARN")


def main(main_commit, commit, digest, adb, allow, seconds, second_model=""):
    if not re.fullmatch(r"[1-9]\d?", seconds) or (
            allow and not re.fullmatch(r"\d{1,5}(,\d{1,5})*", allow)):
        print("FAIL  configuration  Check the completion budget and allowed ports.\nNOT READY")
        return 1

    rows = []

    def row(check, grade, detail, hint):
        rows.append((check, grade, detail, "—" if grade == "PASS" else hint))

    if sys.platform != "darwin":
        row("Host", "FAIL", "macOS required", "Run on the Mac or use --ssh.")
    else:
        try:
            with (Path.home() / "Library/LaunchAgents" / f"{JOB}.plist").open("rb") as f:
                agent = plistlib.load(f).get("ProgramArguments", [])
        except (OSError, ValueError, plistlib.InvalidFileException):
            agent = []
        adb = adb or plist_option(agent, "--adb") or "adb"
        # Only use a matching executable behind the existing server. -H/-P explicitly
        # address that server and do not auto-start a local server if it disappears.
        binary = shutil.which(adb)
        server = read("/usr/sbin/lsof", "-nP", "-iTCP:5037", "-sTCP:LISTEN", "-t")
        pids = set((server or "").split())
        executable = read("/usr/sbin/lsof", "-a", "-p", pids.pop(), "-d", "txt", "-Fn") if len(pids) == 1 else None
        paths = [line[1:] for line in (executable or "").splitlines() if line.startswith("n")]
        compatible = bool(binary and paths and Path(binary).resolve() == Path(paths[0]).resolve())
        row("ADB server", "PASS" if compatible else "FAIL",
            "existing server, matching executable" if compatible else "existing server or matching adb unverified",
            "Use the companion's exact adb binary with its existing server.")

        def read_adb(*args):
            return read(binary, "-H", "127.0.0.1", "-P", "5037", *args) if compatible else None

        listing = read_adb("devices", "-l")
        forwards = read_adb("forward", "--list")
        phones = phone_targets(agent)
        if not phones:
            row("Phone inventory", "FAIL", "two distinct USB serials required",
                "Check the two --serial arguments in the installed companion LaunchAgent.")
        for name, serial in phones:
            ready = usb_ready(listing, serial)
            row(f"{name} USB", "PASS" if ready else "FAIL", "USB ready" if ready else "USB unavailable",
                "Check the USB data cable and accept the debugging prompt.")
            if ready:
                probe_phone(read_adb, forwards, serial, name, (main_commit, commit, digest), row,
                            check_extra=bool(second_model))
        mac_checks(row, int(seconds), set(map(int, allow.split(","))) if allow else set(),
                   plist_option(agent, "--model-path"), second_model)

    print(f"{'CHECK':<21} {'STATE':<5} {'RESULT':<43} FIX")
    for check, grade, detail, hint in rows:
        print(f"{check:<21} {grade:<5} {detail:<43} {hint}")
    failed = any(grade == "FAIL" for _, grade, _, _ in rows)
    print("NOT READY" if failed else "READY")
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main(*sys.argv[1:]))
