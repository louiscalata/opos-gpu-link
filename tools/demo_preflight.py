#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Read existing USB, phone service and companion state; request one disposable completion."""

import argparse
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
from decimal import Decimal
from pathlib import Path
from xml.parsers.expat import ExpatError

import demo_smoke
from show_preflight import flag, screen_state, thermal_state

PACKAGE = "os.opos.launcher"
JOB = "os.opos.gpulink.companion"
OFFLINE = "offline is expected on the day"
ASK_WARN_SECONDS = 40
ASK_TIMEOUT = 120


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


def build_check(main, commit, expected, installed, day=False):
    if not re.fullmatch("[a-f0-9]{40}", commit) or not re.fullmatch("[a-f0-9]{64}", expected):
        return "FAIL", "trusted build commit and APK digest required"
    if installed != expected:
        detail = "installed APK differs from reference" if installed else "installed APK unreadable"
        return "FAIL", detail
    if day:
        return "PASS", f"receipt {commit[:8]} verified"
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


def phone_settings(adb, row, name, zen, battery, day, expected_font):
    def setting(namespace, key):
        return (adb("shell", "settings", "get", namespace, key) or "").strip()

    def switch(value):
        return {"0": "off", "1": "on"}.get(value, "unknown")

    row(f"{name} DND", "PASS" if zen in (1, 2, 3) else "FAIL" if day else "WARN",
        {0: "off", 1: "priority only", 2: "total silence", 3: "alarms only"}.get(zen, "unknown"),
        "Enable DND and preview notification exceptions.")
    row(f"{name} airplane mode", "INFO", switch(setting("global", "airplane_mode_on")),
        "Enable airplane mode for the session.")
    low_power = setting("global", "low_power")
    saver = "off" if low_power == "null" else switch(low_power)
    row(f"{name} battery saver", {"off": "PASS", "on": "FAIL", "unknown": "WARN"}[saver], saver,
        "Turn off Battery Saver and verify its setting.")
    grade, detail = thermal_state(adb("shell", "dumpsys", "thermalservice"))
    row(f"{name} thermal", grade, detail, "Let the phone cool and rerun the check.")
    usb = flag(battery or "", ("USB powered",))
    row(f"{name} USB powered", "PASS" if usb else "WARN",
        "yes" if usb else "no" if usb is False else "unknown", "Check USB power and the cable.")
    keyguard_grade, screen, locked = screen_state(adb("shell", "dumpsys", "window", "policy"),
                                                 require_ready=True)
    row(f"{name} keyguard", keyguard_grade, f"screen {screen}; {locked}", "Wake and unlock the phone.")

    value = setting("system", "font_scale")
    scale = Decimal("1.0") if value == "null" else font_scale(value)
    grade = "INFO" if expected_font is None else "PASS" if scale == expected_font else "FAIL"
    detail = str(scale) if scale is not None else "unknown"
    if expected_font is not None:
        detail += f" (expected {expected_font})"
    row(f"{name} font scale", grade, detail, "Set the expected font size in Display settings.")

    output = adb("shell", "cmd", "device_state", "state") or ""
    override_state = re.search(r"^Override state:[ \t]*(.*)$", output, re.MULTILINE | re.IGNORECASE)
    override = bool(override_state and override_state[1].strip().lower() not in ("", "(none)", "none", "null"))
    committed = re.search(r"^Committed state:[ \t]*(.*)$", output, re.MULTILINE)
    posture = re.search(r"\bname=(?:'([^']+)'|([A-Za-z0-9_-]+))", committed[1]) if committed else None
    state_id = re.search(r"\bidentifier=(\d+)", committed[1]) if committed else None
    detail = (posture[1] or posture[2]) if posture else f"state {state_id[1]}" if state_id else "unknown"
    grade = {"OPEN": "PASS", "OPENED": "PASS", "CLOSED": "FAIL",
             "HALF_OPENED": "FAIL", "TENT": "FAIL"}.get(detail.upper(), "WARN")
    if override:
        grade = "FAIL"
        detail += "; override active"
    row(f"{name} fold posture", grade, detail,
        "Clear device-state overrides and open the presentation screen.")
    return keyguard_grade


def font_scale(value):
    if re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", value):
        scale = Decimal(value)
        if scale > 0:
            return scale
    return None


def probe_phone(read_adb, forwards, serial, name, build, row, check_extra=False,
                day=False, expected_font=None):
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
    grade, detail = build_check(*build, sha, day=day)
    row(f"{name} build", grade, detail, "Check the trusted APK receipt and review upstream drift.")
    installed_at = package_update_time(adb("shell", "dumpsys", "package", PACKAGE))
    grade, detail = crash_grade(adb("logcat", "-b", "crash", "-d", "-v", "threadtime", "-v", "year"),
                                installed_at)
    row(f"{name} crash", grade, detail, "Review crash time and stack before using this phone.")

    battery = adb("shell", "dumpsys", "battery")
    level = number(r"^\s*level:\s*(\d+)\s*$", battery)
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
    keyguard_grade = phone_settings(adb, row, name, zen, battery, day, expected_font)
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
    return keyguard_grade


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
    if (args[-1:] == ["--serial"] or len(serials) not in (1, 2) or len(set(serials)) != len(serials)
            or any(not serial or serial.startswith("-") for serial in serials)):
        return []
    return [(f"Phone {index}", serial) for index, serial in enumerate(serials, 1)]


CREDENTIAL = re.compile(r"key|token|secret|password", re.IGNORECASE)


def safe_arguments(args):
    kept = []
    skip = False
    for arg in args:
        if skip:
            skip = False
        elif arg.startswith("-") and CREDENTIAL.search(arg.partition("=")[0]):
            skip = "=" not in arg
        else:
            kept.append(arg)
    return kept


def companion_job():
    job = read("/bin/launchctl", "print", f"gui/{os.getuid()}/{JOB}")
    pid = number(r"^\tpid = (\d+)\s*$", job)
    running = pid is not None and bool(re.search(r"^\tstate = running\s*$", job or "", re.MULTILINE))
    args = re.search(r"^\targuments = \{\n(.*?)^\t\}", job or "", re.MULTILINE | re.DOTALL)
    port = plist_option(safe_arguments([line.strip() for line in args[1].splitlines()]), "--port") if args else None
    return pid, running, int(port) if port and re.fullmatch(r"[0-9]{1,5}", port) else 38400


def process_matches(pattern, *args, model_path=None):
    command = read("/bin/ps", *args, "-o", "command=") or ""
    # ps flattens argv. Keep spaces in model paths and discard credential values
    # through the next option, including quoted or unquoted multi-word values.
    options = r"(?<!\S)-[\w-]+(?==|\s|$)"
    parts = list(re.finditer(options, command))
    safe = command[:parts[0].start()] if parts else command
    for index, option in enumerate(parts):
        if not CREDENTIAL.search(option[0]):
            stop = parts[index + 1].start() if index + 1 < len(parts) else len(command)
            safe += command[option.start():stop]
    safe = re.sub(r"""(?<!\S)([\w]+)=(?:"[^"]*"|'[^']*'|\S+)""",
                  lambda match: "" if CREDENTIAL.search(match[1]) else match[0], safe)
    return bool(re.search(pattern, safe)) if model_path is None else re.findall(pattern, safe) == [model_path]


def listener_uses_model(pid, model_path):
    return process_matches(r"(?:^|\s)(?:-m|--model)[= \t]+(.+?)(?=[ \t]+-\S|\s*$)",
                           "-ww", "-p", str(pid), model_path=model_path)


def path_check(row, label, path, mounts, directory=False):
    if not path:
        row(label, "FAIL", "path unconfigured", "Configure a path on the Mac's internal disk.")
        return
    resolved = Path(os.path.realpath(Path(path).expanduser()))

    def comparable(value):
        return Path(str(value).casefold()) if sys.platform == "darwin" else Path(value)

    location = comparable(resolved)
    matches = [(target, options) for target, options in mounts
               if location.is_relative_to(comparable(target))]
    options = max(matches, key=lambda item: len(item[0].parts))[1] if matches else ()
    # macOS flags local filesystems explicitly, including the APFS data volume.
    local = "local" in options and not location.is_relative_to(comparable("/Volumes"))
    exists = resolved.is_dir() if directory else resolved.is_file()
    grade = "PASS" if local and exists else "FAIL"
    row(label, grade, str(resolved), "Check that the path exists on a local disk outside /Volumes.")


def portable_paths(row, paths, receipts):
    output = read("/sbin/mount") or ""
    mounts = [(Path(match[1]), match[2].split(", ")) for match in
              re.finditer(r"^.+? on (.+) \(([^\n]*)\)$", output, re.MULTILINE)]
    for label, path, directory in paths:
        path_check(row, label, path, mounts, directory)
    path_check(row, "Mac receipt directory", receipts, mounts, directory=True)


def mac_checks(row, budget, allowed_ports, model_path, second_model="", *, day=False):
    def report(check, ok, detail, hint, severity="FAIL"):
        row(f"Mac {check}", "PASS" if ok else severity, detail, hint)

    pid, running, port = companion_job()
    report("launchd", running, "companion running" if running else "companion job unavailable",
           "Check the logged-in GUI user and companion logs.")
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
    report("lid", bool(closed and (closed[1] == "No" or (not day and ac and disabled))),
           ("closed" if day else "closed, awake") if closed and closed[1] == "Yes" else
           "open" if closed else "unknown",
           "Keep the lid open for the session." if day else "Keep the lid open if closed-lid power is unverified.")
    custom = read("/usr/bin/pmset", "-g", "custom") or ""
    ac_settings = re.search(r"^AC Power:[ \t]*\n((?:[ \t]+[^\n]*\n?)*)", custom, re.MULTILINE)
    display = number(r"^\s*displaysleep\s+(\d+)\s*$", ac_settings[1] if ac_settings else None)
    report("display sleep", display == 0, f"AC {display} min" if display is not None else "AC unknown",
           "Set AC display sleep to Never for the session.", "WARN")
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
    bounds = None if day else ntp_bounds(read("/usr/bin/sntp", "-t", "2", "time.apple.com", timeout=3))
    wall = datetime.datetime.now().astimezone().strftime("%Y-%m-%d %H:%M:%S %Z")
    if day:
        row("Mac clock", "INFO", f"{wall}; {OFFLINE}", "Verify the clock without a time server.")
    elif bounds is None:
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
        if process_matches(r"llama-server|mlx_lm\.server|http\.server|gpu_link_(?:health|e2e|validate)|"
                           r"vite|uvicorn|/tmp/[^ ]*(?:server|proxy)", "-p", str(owner)):
            suspects.add(local)
    report("temp servers", bool(ports) and not suspects,
           "review ports " + ", ".join(map(str, sorted(suspects))) if suspects else (
               "no matching listeners" if ports else "listener inventory unavailable"),
           "Identify the owner and approve only intentional listeners.", "WARN")


def ask_check(adb, row, second_model, *, check=demo_smoke.check, clock=time.monotonic):
    panes = ["phone", "gpu", "m1", "g1"] if second_model else ["phone", "gpu"]
    forward = (adb("forward", "tcp:0", f"tcp:{demo_smoke.PHONE_PORT}") or "").strip()
    port = int(forward) if re.fullmatch(r"[0-9]{1,5}", forward) else 0
    hint = "Verify every presentation row reaches Done with fresh text while idle."
    if not 0 < port < 65536:
        row("Ask", "FAIL", "not sent: could not open the phone smoke forward",
            "Check the presentation phone USB connection and adb forwarding.")
        return
    start = clock()
    try:
        check(demo_smoke.Phone(port), panes, "What is USB? Reply in one sentence.", ASK_TIMEOUT)
        elapsed = clock() - start
        grade = "WARN" if elapsed > ASK_WARN_SECONDS else "PASS"
        detail = f"all {len(panes)} rows Done in {elapsed:.1f}s ({ASK_WARN_SECONDS}s threshold)"
    except demo_smoke.AskNotSentError as exc:
        grade, detail = "FAIL", f"not sent: {exc}"
        hint = "Check the phone AI service and confirm that every requested pane is ready."
    except demo_smoke.AskUnconfirmedError as exc:
        grade, detail = "FAIL", str(exc)
        hint = "Check the presentation phone for active answers before rerunning Ask."
    except demo_smoke.API_ERRORS:
        grade, detail = "FAIL", f"all requested rows did not reach Done ({clock() - start:.1f}s)"
    finally:
        removed = adb("forward", "--remove", f"tcp:{port}")
    if removed is None:
        grade, detail = "FAIL", detail + "; smoke forward cleanup failed"
    row("Ask", grade, detail, hint)


def print_report(rows, one_phone=False):
    print(f"{'CHECK':<21} {'STATE':<5} {'RESULT':<43} FIX")
    for check, grade, detail, hint in rows:
        print(f"{check:<21} {grade:<5} {detail:<43} {hint}")
    failed = any(grade == "FAIL" for _, grade, _, _ in rows)
    warnings = [(check, hint) for check, grade, _, hint in rows if grade == "WARN"]
    mode = " — ONE PHONE" if one_phone else ""
    print(f"{'NOT READY' if failed else 'READY'}{mode} ({len(warnings)} WARN)")
    for check, hint in warnings:
        print(f"  {check} — {hint}")
    return int(failed)


def agent_configuration():
    try:
        with (Path.home() / "Library/LaunchAgents" / f"{JOB}.plist").open("rb") as f:
            config = plistlib.load(f)
    except (OSError, ValueError, TypeError, OverflowError, ExpatError, plistlib.InvalidFileException):
        return [], None
    if not isinstance(config, dict):
        return [], None
    args = config.get("ProgramArguments", [])
    if not isinstance(args, list) or not all(isinstance(arg, str) for arg in args):
        return [], None
    agent = safe_arguments(args)
    work_dir = config.get("WorkingDirectory")
    work_dir = work_dir if isinstance(work_dir, str) else None
    environment = config.get("EnvironmentVariables")
    home = environment.get("OPOS_GPU_LINK_HOME") if isinstance(environment, dict) else None
    home = home if isinstance(home, str) else None
    source = next((arg for arg in agent if arg.endswith("/gpu_link_autosetup.py")), None)
    data_dir = (plist_option(agent, "--data-dir")
                or home
                or (Path(source).resolve().parent if source else work_dir))
    receipts = plist_option(agent, "--log-dir") or (Path(data_dir) / "logs" if data_dir else None)
    if receipts and work_dir and not Path(receipts).is_absolute():
        receipts = Path(work_dir) / receipts
    return agent, receipts


def mirror_tool(server):
    """Check the launcher's default tools without listing phones."""
    scrcpy = shutil.which("scrcpy")
    if not scrcpy and os.access("/opt/homebrew/bin/scrcpy", os.X_OK):
        scrcpy = "/opt/homebrew/bin/scrcpy"
    if not scrcpy:
        return "WARN", "scrcpy not found"
    version = re.match(r"scrcpy ([0-9]+(?:\.[0-9]+)+)\b", read(scrcpy, "--version") or "")
    if not version:
        return "WARN", "scrcpy version unavailable"
    prefix = f"scrcpy {version[1]}"
    if not server or not shutil.which(server):
        return "WARN", f"{prefix}, running adb executable unavailable"
    return "PASS", f"{prefix}, uses the running server's adb"


def main(main_commit, commit, digest, adb, allow, seconds, second_model="", *,
         day=False, ask=False, serials=(), expected_fonts=None):
    rows = []
    one_phone = len(serials) == 1

    def row(check, grade, detail, hint):
        rows.append((check, grade, detail, "—" if grade == "PASS" else hint))

    if not re.fullmatch(r"[1-9]\d?", seconds) or (
            allow and not re.fullmatch(r"\d{1,5}(,\d{1,5})*", allow)):
        row("configuration", "FAIL", "invalid completion budget or allowed ports",
            "Check the completion budget and allowed ports.")
        return print_report(rows, one_phone)
    if day:
        row("GitHub main", "INFO", OFFLINE, "Use the trusted APK receipt.")
    if sys.platform != "darwin":
        row("Host", "FAIL", "macOS required", "Run on the Mac or use --ssh.")
        return print_report(rows, one_phone)
    agent, receipts = agent_configuration()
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

    if day:
        grade, detail = mirror_tool(paths[0] if paths else None)
        row("Mirror tool", grade, detail, "Check scrcpy and use the running server's adb.")

    def read_adb(*args):
        return read(binary, "-H", "127.0.0.1", "-P", "5037", *args) if compatible else None

    listing = read_adb("devices", "-l")
    forwards = read_adb("forward", "--list")
    configured_phones = phone_targets(agent)
    phones = phone_targets([arg for serial in serials for arg in ("--serial", serial)]) if serials else configured_phones
    one_phone = one_phone or len(phones) == 1
    if not phones:
        row("Phone inventory", "FAIL", "one or two distinct USB serials required",
            "Pass --serial for each phone or check the companion LaunchAgent.")
    expectations = expected_fonts or {}
    if expectations.keys() - {serial for _, serial in phones}:
        row("Font expectations", "FAIL", "expectation for an unselected phone",
            "Match each --expect-font serial to a selected phone.")

    model_path = plist_option(agent, "--model-path")
    extra_path = plist_option(agent, "--extra-model-path")
    mlx_path = plist_option(agent, "--mlx-model")
    paths = [
        ("Mac MLX model path", mlx_path, True),
        ("Mac extra model path", extra_path, False),
        ("Mac second model path", second_model if second_model != extra_path else None, False),
    ]
    portable_paths(row, [("Mac primary model path", model_path, False),
                         *(entry for entry in paths if entry[1])], receipts)
    second_model = second_model or extra_path
    presentation_keyguard = None
    for index, (name, serial) in enumerate(phones):
        ready = usb_ready(listing, serial)
        row(f"{name} USB", "PASS" if ready else "FAIL", "USB ready" if ready else "USB unavailable",
            "Check the USB data cable and accept the debugging prompt.")
        if ready:
            keyguard_grade = probe_phone(read_adb, forwards, serial, name, (main_commit, commit, digest), row,
                                         check_extra=bool(second_model), day=day,
                                         expected_font=expectations.get(serial))
            if index == 0:
                presentation_keyguard = keyguard_grade
    mac_checks(row, int(seconds), set(map(int, allow.split(","))) if allow else set(),
               model_path, second_model, day=day)
    if ask and presentation_keyguard == "PASS":
        ask_check(lambda *args: read_adb("-s", phones[0][1], *args), row, second_model)
    elif ask and presentation_keyguard is not None:
        row("Ask", "FAIL", "not sent: presentation phone is asleep, locked or unverified",
            "Wake and unlock the first selected phone.")
    elif ask:
        row("Ask", "FAIL", "not sent: presentation phone unavailable",
            "Connect the first selected phone by USB.")
    return print_report(rows, one_phone)


def cli(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("main_commit", "commit", "digest", "adb", "allow", "seconds"):
        parser.add_argument(name)
    parser.add_argument("second_model", nargs="?", default="")
    parser.add_argument("--day", action="store_true")
    parser.add_argument("--ask", action="store_true")
    parser.add_argument("--serial", action="append", default=[])
    parser.add_argument("--expect-font", action="append", default=[], metavar="SERIAL=SCALE")
    args = parser.parse_args(argv)
    expected = {}
    for value in args.expect_font:
        serial, _, scale = value.partition("=")
        parsed = font_scale(scale)
        if not serial or parsed is None or serial in expected:
            parser.error("--expect-font requires a distinct serial and a positive scale")
        expected[serial] = parsed
    return main(args.main_commit, args.commit, args.digest, args.adb, args.allow, args.seconds,
                args.second_model, day=args.day, ask=args.ask, serials=args.serial, expected_fonts=expected)


if __name__ == "__main__":
    raise SystemExit(cli())
