# SPDX-License-Identifier: Apache-2.0
"""USB tooling and phone connection state for GPU Link."""

from __future__ import annotations

import shutil
import subprocess
import time
from pathlib import Path

# ------------------------------------------------------------------ adb ----


def adb_candidates(home=None, which=shutil.which):
    home = setup.Path(home or setup.Path.home())
    exe = setup._exe("adb")
    paths = []
    found = which("adb")
    if found:
        paths.append(setup.Path(found))
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if setup.os.environ.get(var):
            paths.append(setup.Path(setup.os.environ[var]) / "platform-tools" / exe)
    paths += [
        setup.data_dir() / "runtime" / "platform-tools" / exe,
        home / "Library" / "Android" / "sdk" / "platform-tools" / exe,
        home / "Android" / "Sdk" / "platform-tools" / exe,
        setup.Path("/opt/homebrew/bin/adb"),
        setup.Path("/usr/local/bin/adb"),
        setup.Path("/usr/bin/adb"),
    ]
    if setup.os.environ.get("LOCALAPPDATA"):
        paths.append(
            setup.Path(setup.os.environ["LOCALAPPDATA"])
            / "Android"
            / "Sdk"
            / "platform-tools"
            / exe
        )
    # Last resort before downloading: the adb packed inside the bundle. It is
    # after the system adb on purpose, so a different adb version never
    # restarts an adb server the user already has running.
    paths.append(setup.RESOURCES / "bundled" / "adb" / exe)
    return paths


def _decode_stdout(result) -> str:
    stdout = getattr(result, "stdout", None)
    if isinstance(stdout, (bytes, bytearray)):
        return stdout.decode("utf-8", "replace")
    return stdout or ""


def _usable_adb_binary(path: Path):
    """Return a resolved adb/adb.exe path, or None if this file is not usable."""
    if not path.is_file():
        return None
    try:
        resolved = path.resolve()
    except OSError:
        resolved = path
    names = {path.name.lower(), resolved.name.lower()}
    if "adb" not in names and "adb.exe" not in names:
        return None
    return resolved


def is_bare_command(selected) -> bool:
    """True for a command name such as adb, not a relative or absolute path."""
    text = str(selected)
    return text == setup.Path(text).name and not text.startswith(".")


def resolve_adb_path(selected):
    """Resolve an adb name or path. Bare names use PATH only, never the cwd.

    Explicit relative paths such as ./adb are returned as absolute paths so
    later subprocess calls do not treat them as a bare PATH command.
    """
    text = str(selected)
    if setup.is_bare_command(text):
        found = setup.shutil.which(text)
        if not found:
            return None
        try:
            return setup.Path(found).resolve()
        except OSError:
            return setup.Path(found)
    path = setup.Path(text)
    if not path.is_file():
        return None
    try:
        return path.resolve()
    except OSError:
        return path


def running_adb_server_executable(runner=subprocess.run, system=None):
    """Return the adb binary that owns the already-running adb server, or None.

    A PATH or Homebrew adb can talk to a server started by a different install.
    Forwards created that way are owned by the server binary, so a later owner
    check against the selected executable fails and the phone's PC lane stays
    queued with no useful error. Prefer the live server's own binary. Windows
    uses the same Get-NetTCPConnection route as listener_owned_by_adb.
    """
    platform_name = system or setup.sys.platform
    if platform_name in ("win32", "Windows"):
        return setup._running_adb_server_from_netstat(runner=runner)
    return setup._running_adb_server_from_lsof(runner=runner)


def _running_adb_server_from_lsof(runner=subprocess.run, port: int = 5037):
    try:
        listen = runner(
            ["lsof", "-nP", f"-iTCP:{int(port)}", "-sTCP:LISTEN", "-Fpn"],
            capture_output=True,
            timeout=5,
            check=False,
        )
    except (OSError, setup.subprocess.TimeoutExpired):
        return None
    if listen.returncode != 0:
        return None
    owners = set()
    pid = None
    for line in setup._decode_stdout(listen).splitlines():
        if line.startswith("p"):
            pid = line[1:] if line[1:].isdigit() else None
            continue
        if not line.startswith("n") or pid is None:
            continue
        host, sep, service = line[1:].rpartition(":")
        if not sep or service != str(int(port)):
            return None
        if host not in ("127.0.0.1", "[::1]"):
            return None
        owners.add(pid)
    if len(owners) != 1:
        return None
    owner = next(iter(owners))
    try:
        binary = runner(
            ["lsof", "-nP", "-a", "-p", owner, "-d", "txt", "-Fn"],
            capture_output=True,
            timeout=5,
            check=False,
        )
    except (OSError, setup.subprocess.TimeoutExpired):
        return None
    if binary.returncode != 0:
        return None
    for line in setup._decode_stdout(binary).splitlines():
        if not line.startswith("n"):
            continue
        found = setup._usable_adb_binary(setup.Path(line[1:]))
        if found is not None:
            return found
    return None


def _running_adb_server_from_netstat(runner=subprocess.run, port: int = 5037):
    script = (
        "$ErrorActionPreference='Stop';"
        f"$p={int(port)};"
        "Get-NetTCPConnection -State Listen -LocalPort $p | ForEach-Object {"
        "$owner=Get-Process -Id $_.OwningProcess;"
        "Write-Output ($_.LocalAddress+'|'+$owner.Path)"
        "}"
    )
    try:
        result = runner(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
            capture_output=True,
            timeout=5,
            check=False,
        )
    except (OSError, setup.subprocess.TimeoutExpired):
        return None
    if result.returncode != 0:
        return None
    found = []
    for line in setup._decode_stdout(result).splitlines():
        if "|" not in line:
            continue
        address, raw = line.split("|", 1)
        if address not in ("127.0.0.1", "::1"):
            return None
        path = setup._usable_adb_binary(setup.Path(raw.strip()))
        if path is None:
            return None
        found.append(path)
    unique = {setup.os.path.normcase(str(path)) for path in found}
    if len(unique) != 1:
        return None
    return found[0]


def _same_adb(left: Path, right: Path) -> bool:
    try:
        first, second = left.resolve(), right.resolve()
    except OSError:
        first, second = left, right
    return setup.os.path.normcase(str(first)) == setup.os.path.normcase(str(second))


def prefer_running_adb_server(
    selected: Path, runner=subprocess.run, announce=None, system=None
):
    """If an adb server is already running, use its executable so forwards pass the owner check."""
    server = setup.running_adb_server_executable(runner=runner, system=system)
    chosen = setup.resolve_adb_path(selected)
    if server is None:
        return chosen if chosen is not None else setup.Path(str(selected))
    try:
        live = setup.Path(server).resolve()
    except OSError:
        return chosen if chosen is not None else setup.Path(str(selected))
    if chosen is not None and setup._same_adb(chosen, live):
        return live
    msg = "Using USB tools already running on this computer."
    if announce is not None:
        announce(msg)
    else:
        setup.say(msg)
    return live


def _adb_missing_error(explicit=None) -> RuntimeError:
    if explicit and not setup.is_bare_command(explicit):
        where = "at %s" % explicit
    else:
        where = "on PATH"
    return RuntimeError(
        "adb not found %s. Install Google's Android SDK "
        "Platform-Tools (https://developer.android.com/tools/releases/platform-tools), "
        "put adb on PATH or pass --adb PATH, or run once with --prefetch" % where
    )


def ensure_adb(
    runtime_dir: Path,
    explicit=None,
    allow_download=True,
    system=None,
    runner=subprocess.run,
):
    if explicit:
        chosen = setup.resolve_adb_path(explicit)
        if chosen is None:
            # Bare names may still adopt a live server. An explicit missing path
            # is a typo and must not be silently replaced.
            if setup.is_bare_command(explicit):
                live = setup.running_adb_server_executable(runner=runner, system=system)
                if live is not None:
                    setup.say("Using USB tools already running on this computer.")
                    return live
            raise setup._adb_missing_error(explicit)
        selected = setup.prefer_running_adb_server(
            explicit, runner=runner, system=system
        )
        if selected.is_file():
            return selected
        raise setup._adb_missing_error(explicit)
    for path in setup.adb_candidates():
        if path.is_file():
            if setup.RESOURCES in path.parents:
                setup.ensure_exec(path)
            return setup.prefer_running_adb_server(path, runner=runner, system=system)
    live = setup.running_adb_server_executable(runner=runner, system=system)
    if live is not None:
        setup.say("Using USB tools already running on this computer.")
        return live
    if not allow_download:
        raise RuntimeError(
            "adb not found and downloads are disabled. Install Google's Android SDK "
            "Platform-Tools (https://developer.android.com/tools/releases/platform-tools), "
            "put adb on PATH or pass --adb PATH, or run once with --prefetch"
        )
    system = system or setup.platform.system()
    os_name = {"Darwin": "darwin", "Linux": "linux", "Windows": "windows"}[system]
    pin = setup.pins.PLATFORM_TOOLS[os_name]
    archive = setup.download(
        pin["url"],
        runtime_dir / f"platform-tools-{os_name}.zip",
        "Android platform-tools (adb)",
        pin["sha256"],
        pin["size"],
    )
    setup.extract(archive, runtime_dir)
    archive.unlink(missing_ok=True)
    setup._sidecar(archive).unlink(missing_ok=True)
    adb = runtime_dir / "platform-tools" / setup._exe("adb")
    if not adb.is_file():
        raise RuntimeError("platform-tools download did not contain adb")
    return setup.prefer_running_adb_server(adb, runner=runner, system=system)


PHONE_TEXT = {
    "none": "Waiting for the phone. Plug in the USB-C cable and unlock the phone.",
    "usb unavailable": "Error: Cannot check the phone. Check USB tools on this computer; trying again.",
    "unauthorized": "Error: Phone not authorized. Allow USB debugging on the phone.",
    "no permissions": "Error: USB access denied. Check this computer's USB access, then replug.",
    "offline": "Error: Phone is offline. Unplug, wait, then replug.",
    "many": "Error: More than one phone is connected. Unplug the extra phone.",
}


def phone_state(adb: Path, runner=subprocess.run):
    """Return the USB phone state, distinguishing a failed tools check from no phone."""
    out = setup._run([str(adb), "devices", "-l"], runner, timeout=10)
    if out is None:
        return "usb unavailable", None
    usb = []
    for line in out.splitlines()[1:]:
        fields = line.split()
        if len(fields) < 2:
            continue
        serial = fields[0]
        if (
            serial.startswith("emulator-")
            or setup.re.search(r":\d+$", serial)
            or "._tcp" in serial
        ):
            continue
        rest = " ".join(fields[1:])
        if rest.startswith("no permissions"):
            usb.append(("no permissions", serial))
        else:
            usb.append((fields[1], serial))
    ready = [s for st, s in usb if st == "device"]
    if len(ready) > 1:
        return "many", None
    if ready:
        return "device", ready[0]
    for state in ("unauthorized", "no permissions", "offline"):
        hit = next((s for st, s in usb if st == state), None)
        if hit:
            return state, hit
    return "none", None


def wait_for_phone(adb: Path, runner=subprocess.run, sleep=time.sleep, timeout=None):
    last = None
    start = setup.time.monotonic()
    setup._run([str(adb), "start-server"], runner, timeout=20)
    while True:
        state, serial = setup.phone_state(adb, runner)
        if state == "device":
            setup.say("Phone connected over USB.")
            return serial
        if state != last:
            setup.say(setup.PHONE_TEXT[state])
            last = state
        if timeout is not None and setup.time.monotonic() - start > timeout:
            return None
        sleep(2)


if "setup" not in globals():
    if __package__:
        from . import gpu_link_autosetup as setup
    else:
        import gpu_link_autosetup as setup
