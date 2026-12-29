#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Set up GPU Link on this computer from the phone's OPOS-GPU-Link folder.

The phone carries everything (this companion, adb for each OS, llama.cpp builds and a Nemotron model).
Run the launcher for your OS once from that folder (start-linux.sh, start-mac.command,
start-windows.bat). It copies what this computer needs into a per-user folder (no admin rights),
adds a per-user autostart, and starts the companion, which picks CUDA, then Metal, then Vulkan,
then the CPU, and links the phone over USB. After that, plugging the phone in is enough.

Operating systems do not run programs from a USB device by themselves, so that first run is one
double-click or one command. The phone also asks once per computer to allow USB debugging.

    python3 gpu_link_phone_setup.py              # set up, add autostart, start now
    python3 gpu_link_phone_setup.py --dry-run    # print the plan only
    python3 gpu_link_phone_setup.py --foreground # set up, then run here (no autostart)
    python3 gpu_link_phone_setup.py --uninstall  # remove the autostart (files stay)
"""
from __future__ import annotations

import argparse
import hashlib
import os
import platform
import plistlib
import shlex
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

import gpu_link_pins as pins

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent  # the OPOS-GPU-Link folder on the phone
SYSTEMD_UNIT = "opos-gpu-link.service"
MAC_LABEL = "os.opos.gpulink.phone"
MAC_EXISTING_LABEL = "os.opos.gpulink.companion"  # a hand-made companion agent wins; never run two
OS_TAG = {"Linux": "linux", "Darwin": "darwin", "Windows": "windows"}
LLAMA_TAG = {"Linux": "ubuntu", "Darwin": "macos", "Windows": "win"}
NVIDIA_FIRST = ("nemotron", "nvidia", "aceinstruct", "minitron")


def install_dir(system: str, home: Path, environ=os.environ) -> Path:
    if system == "Darwin":
        return home / "Library" / "Application Support" / "OPOS GPU Link"
    if system == "Windows":
        return Path(environ.get("LOCALAPPDATA") or home / "AppData" / "Local") / "OPOS GPU Link"
    return Path(environ.get("XDG_DATA_HOME") or home / ".local" / "share") / "opos-gpu-link"


def is_arm(machine: str) -> bool:
    return machine.lower() in ("arm64", "aarch64")


def nvidia_smi_present(system: str, environ=None) -> bool:
    """True when nvidia-smi is on PATH or, on Windows, installed under System32."""
    if shutil.which("nvidia-smi"):
        return True
    if system != "Windows":
        return False
    # A driver install can leave nvidia-smi.exe in System32 without adding it to PATH.
    environ = os.environ if environ is None else environ
    root = environ.get("SystemRoot") or os.environ.get("SystemRoot", r"C:\Windows")
    return (Path(root) / "System32" / "nvidia-smi.exe").exists()


def runtime_archives(names, system: str, machine: str, has_nvidia: bool):
    """The llama.cpp archives this computer can use: its OS and CPU type; CUDA only with an NVIDIA driver."""
    tag, arm = LLAMA_TAG[system], is_arm(machine)
    keep = []
    for name in sorted(names):
        if not name.endswith((".zip", ".tar.gz")) or name.startswith("platform-tools-"):
            continue
        if system == "Windows" and name.startswith("cudart-llama-bin-win-"):
            ok = True
        else:
            ok = f"-bin-{tag}-" in name
        if not ok:
            continue
        if ("arm64" in name) != arm:
            continue
        if "cuda" in name and not has_nvidia:
            continue
        keep.append(name)
    return keep


def model_rank(name: str):
    """NVIDIA models first, then larger first."""
    low = name.lower()
    return (0 if any(word in low for word in NVIDIA_FIRST) else 1, low)


def pick_model(models):
    ggufs = [m for m in models if m.name.lower().endswith(".gguf")]
    if not ggufs:
        return None
    nvidia = [m for m in ggufs if model_rank(m.name)[0] == 0] or ggufs
    return max(nvidia, key=lambda m: m.stat().st_size)


def copy_file(src: Path, dst: Path) -> bool:
    if dst.is_file() and dst.stat().st_size == src.stat().st_size:
        return False
    dst.parent.mkdir(parents=True, exist_ok=True)
    part = dst.with_name(dst.name + ".part")
    shutil.copyfile(src, part)
    part.replace(dst)
    return True


def companion_command(python: str, dest: Path, system: str, model: Path | None):
    rt = dest / "runtime"
    adb = rt / "platform-tools" / ("adb.exe" if system == "Windows" else "adb")
    cmd = [python, "-u", "-B", str(dest / "companion" / "gpu_link_autosetup.py"), "--offline", "--own-server",
           "--strict-ports", "--no-pause", "--no-extras", "--runtime-dir", str(rt), "--models-dir", str(dest / "models"),
           "--data-dir", str(dest / "data"), "--log-dir", str(dest / "logs"), "--adb", str(adb)]
    if model is not None:
        cmd += ["--model-path", str(model)]
    return cmd


def systemd_unit(cmd) -> str:
    return "\n".join([
        "[Unit]",
        "Description=OPOS GPU Link (serves this computer's GPU to the phone over USB)",
        "After=default.target",
        "",
        "[Service]",
        "Type=simple",
        "Environment=PYTHONUNBUFFERED=1",
        "ExecStart=" + " ".join(shlex.quote(c) for c in cmd),
        "Restart=always",
        "RestartSec=5",
        "TimeoutStopSec=30",
        "",
        "[Install]",
        "WantedBy=default.target",
        "",
    ])


def mac_plist(cmd, dest: Path) -> bytes:
    return plistlib.dumps({
        "Label": MAC_LABEL, "ProgramArguments": cmd, "RunAtLoad": True,
        "KeepAlive": {"SuccessfulExit": False}, "ProcessType": "Interactive",
        "EnvironmentVariables": {"PYTHONUNBUFFERED": "1",
                                 "PATH": "/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"},
        "StandardOutPath": str(dest / "logs" / "companion.log"),
        "StandardErrorPath": str(dest / "logs" / "companion.log"),
    })


def windows_startup_cmd(cmd) -> str:
    quoted = subprocess.list2cmdline(cmd)
    return "@echo off\r\nstart \"OPOS GPU Link\" /min " + quoted + "\r\n"


def run(cmd, check=False):
    return subprocess.run(cmd, check=check, capture_output=True, text=True)


def startup_entry(home: Path, environ=os.environ) -> Path:
    roaming = Path(environ.get("APPDATA") or home / "AppData" / "Roaming")
    return roaming / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup" / "OPOS GPU Link.cmd"


def started(what: str, done) -> tuple[bool, str]:
    if done.returncode == 0:
        return True, f"{what} started"
    return False, f"{what} failed: {done.stderr.strip()}"


def install_autostart(system: str, home: Path, dest: Path, cmd, dry: bool) -> tuple[bool, str]:
    """Returns (worked, message); worked is False when the companion was not set up to start."""
    if system == "Linux":
        if not shutil.which("systemctl"):
            return False, "no systemd: run start-linux.sh again after each login"
        unit = home / ".config" / "systemd" / "user" / SYSTEMD_UNIT
        if dry:
            return True, f"would write {unit}"
        unit.parent.mkdir(parents=True, exist_ok=True)
        unit.write_text(systemd_unit(cmd))
        run(["systemctl", "--user", "daemon-reload"])
        done = run(["systemctl", "--user", "enable", SYSTEMD_UNIT])
        if done.returncode == 0:
            done = run(["systemctl", "--user", "restart", SYSTEMD_UNIT])
        return started(f"systemd user unit {SYSTEMD_UNIT}", done)
    if system == "Darwin":
        if run(["launchctl", "list", MAC_EXISTING_LABEL]).returncode == 0:
            return True, f"{MAC_EXISTING_LABEL} already runs GPU Link on this Mac; left it alone"
        plist = home / "Library" / "LaunchAgents" / f"{MAC_LABEL}.plist"
        if dry:
            return True, f"would write {plist}"
        plist.parent.mkdir(parents=True, exist_ok=True)
        plist.write_bytes(mac_plist(cmd, dest))
        domain = f"gui/{os.getuid()}"
        run(["launchctl", "bootout", domain, str(plist)])
        done = run(["launchctl", "bootstrap", domain, str(plist)])
        return started(f"LaunchAgent {MAC_LABEL}", done)
    if system == "Windows":
        startup = startup_entry(home)
        if dry:
            return True, f"would write {startup}"
        startup.parent.mkdir(parents=True, exist_ok=True)
        with startup.open("w", newline="") as f:  # the text already has \r\n; default newline handling would double it
            f.write(windows_startup_cmd(cmd))
        subprocess.Popen(cmd, creationflags=getattr(subprocess, "CREATE_NEW_CONSOLE", 0))
        return True, "Startup entry added and companion started"
    return False, f"no autostart for {system}"


def run_foreground(cmd, system: str):
    if system == "Windows":  # os.execv on Windows starts a new process and ends this one at once, so the console closes
        return subprocess.call(cmd)
    os.execv(cmd[0], cmd)


def uninstall(system: str, home: Path) -> str:
    if system == "Linux":
        run(["systemctl", "--user", "disable", "--now", SYSTEMD_UNIT])
        (home / ".config" / "systemd" / "user" / SYSTEMD_UNIT).unlink(missing_ok=True)
        run(["systemctl", "--user", "daemon-reload"])
    elif system == "Darwin":
        plist = home / "Library" / "LaunchAgents" / f"{MAC_LABEL}.plist"
        run(["launchctl", "bootout", f"gui/{os.getuid()}", str(plist)])
        plist.unlink(missing_ok=True)
    elif system == "Windows":
        startup_entry(home).unlink(missing_ok=True)
    return "autostart removed; files stay in " + str(install_dir(system, home))


def extract_platform_tools(archive: Path, target: Path, system: str) -> None:
    """Unpack the platform-tools zip from the phone folder only if it matches the pinned release."""
    pin = pins.PLATFORM_TOOLS[OS_TAG[system]]
    digest = hashlib.sha256()
    with archive.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    if digest.hexdigest() != pin["sha256"]:
        raise RuntimeError(f"{archive.name}: SHA-256 mismatch, not unpacked")
    with zipfile.ZipFile(archive) as zipped:
        zipped.extractall(target)


def stage_files(src: Path, dest: Path, system: str, archives, models, tools: Path):
    for sub in ("runtime", "models", "data", "logs"):
        (dest / sub).mkdir(parents=True, exist_ok=True)
    shutil.copytree(src / "companion", dest / "companion", dirs_exist_ok=True,
                    ignore=shutil.ignore_patterns("__pycache__", "test_*", "*.pyc", "bundles", "runtime"))
    for name in archives:
        if copy_file(src / "runtime" / name, dest / "runtime" / name):
            print(f"GPU Link: copied {name}")
    adb = dest / "runtime" / "platform-tools" / ("adb.exe" if system == "Windows" else "adb")
    if not adb.is_file():
        extract_platform_tools(tools, dest / "runtime", system)
        if system != "Windows":
            for tool in (dest / "runtime" / "platform-tools").iterdir():
                if tool.is_file():
                    tool.chmod(tool.stat().st_mode | 0o755)
    print(f"GPU Link: USB tools ready at {adb}")
    for m in models:
        if copy_file(m, dest / "models" / m.name):
            print(f"GPU Link: copied model {m.name}")


def main(argv=None) -> int:
    p = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    p.add_argument("--dry-run", action="store_true")
    p.add_argument("--foreground", action="store_true")
    p.add_argument("--uninstall", action="store_true")
    p.add_argument("--source", type=Path, default=SOURCE)
    p.add_argument("--dest", type=Path)
    args = p.parse_args(argv)
    system, machine, home = platform.system(), platform.machine(), Path.home()
    if system not in OS_TAG:
        print(f"GPU Link: {system} is not supported yet.")
        return 2
    if args.uninstall:
        print("GPU Link: " + uninstall(system, home))
        return 0
    src = args.source.resolve()
    dest = (args.dest or install_dir(system, home)).resolve()
    runtime = src / "runtime"
    try:
        names = [item.name for item in runtime.iterdir()]
    except FileNotFoundError:
        names = None  # same incomplete phone folder as a missing tools archive
    has_nvidia = nvidia_smi_present(system)
    archives = runtime_archives(names or [], system, machine, has_nvidia)
    tools = runtime / f"platform-tools-{OS_TAG[system]}.zip"
    models = sorted((src / "models").glob("*.gguf"))
    model = pick_model(models)
    print(f"GPU Link: {system} {machine}, NVIDIA driver {'found' if has_nvidia else 'not found'}")
    print(f"GPU Link: installing into {dest}")
    print("GPU Link: runtime " + (", ".join(archives) or "none"))
    print("GPU Link: model " + (model.name if model else "none on the phone"))
    if names is None or not tools.is_file():
        print(f"GPU Link: {tools.name} is missing from the phone's folder.")
        return 2
    cmd = companion_command(sys.executable, dest, system, dest / "models" / model.name if model else None)
    if args.dry_run:
        print("GPU Link: would run " + " ".join(shlex.quote(c) for c in cmd))
        print("GPU Link: " + install_autostart(system, home, dest, cmd, True)[1])
        return 0
    stage_files(src, dest, system, archives, models, tools)
    if args.foreground:
        return run_foreground(cmd, system)
    worked, message = install_autostart(system, home, dest, cmd, False)
    print("GPU Link: " + message)
    if not worked:
        return 1
    print("GPU Link: done. From now on, plug the phone in and it links by itself (allow USB debugging once).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
