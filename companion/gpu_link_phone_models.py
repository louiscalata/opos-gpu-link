"""List GGUF models stored on a USB-connected Android phone and load them onto the computer's GPU."""
from __future__ import annotations

import argparse
import ctypes
import json
import os
import platform
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path

import gpu_link_autosetup as a
import gpu_link_phone_setup as ps

TERMUX_DIR = "files/home/models"
SDCARD_DIR = "/sdcard/OPOS-GPU-Link/models"
SLACK_BYTES = 512 * 1048576
HEX64 = re.compile(r"^[0-9a-f]{64}$")


@dataclass(frozen=True)
class PhoneModel:
    name: str
    size: int
    source: str
    phone_path: str
    maker: str


def _adb(adb: str, serial: str, *args: str) -> list[str]:
    return [adb, "-s", serial, *args]


def _parse(out: str, source: str, prefix: str) -> list[PhoneModel]:
    found = []
    for line in out.splitlines():
        size, _, name = line.strip().partition(" ")
        name = name.strip().rsplit("/", 1)[-1]
        if not size.isdigit() or not name.lower().endswith(".gguf"):
            continue
        path = f"{prefix}/{name}"
        found.append(PhoneModel(name, int(size), source, path, a.maker_of(name)))
    return found


def _shell(runner, cmd: list[str]) -> str:
    done = runner(cmd, capture_output=True, text=True, timeout=60)
    return done.stdout if done.returncode == 0 else ""


def _stat_script(directory: str) -> str:
    """Shell script printing 'size name' for every .gguf (any case) in the directory; exits 0 when there are none."""
    return (f"cd {shlex.quote(directory)} 2>/dev/null || exit 0; "
            "for f in *.[gG][gG][uU][fF]; do [ -f \"$f\" ] && stat -L -c '%s %n' -- \"$f\"; done; true")


def list_phone_models(adb, serial, runner=subprocess.run, nvidia_only=True) -> list[PhoneModel]:
    """Models on the phone, NVIDIA first then largest first; the sdcard copy wins duplicates."""
    termux = _stat_script(TERMUX_DIR)
    out = _shell(runner, _adb(adb, serial, "shell", "run-as", "com.termux", "sh", "-c", shlex.quote(termux)))
    models = _parse(out, "termux", TERMUX_DIR)
    sd = _stat_script(SDCARD_DIR)
    out = _shell(runner, _adb(adb, serial, "shell", "sh", "-c", shlex.quote(sd)))
    models += _parse(out, "sdcard", SDCARD_DIR)
    unique: dict[tuple[str, int], PhoneModel] = {}
    for m in models:
        if (m.name, m.size) not in unique or m.source == "sdcard":
            unique[(m.name, m.size)] = m
    kept = [m for m in unique.values() if m.maker == "NVIDIA" or not nvidia_only]
    return sorted(kept, key=lambda m: (m.maker != "NVIDIA", -m.size, m.name))


def phone_sha256(adb, serial, model, runner=subprocess.run) -> str:
    """SHA-256 of the model file, computed on the phone."""
    path = shlex.quote(model.phone_path)
    if model.source == "termux":
        cmd = _adb(adb, serial, "shell", "run-as", "com.termux", "sha256sum", path)
    else:
        cmd = _adb(adb, serial, "shell", "sha256sum", path)
    done = runner(cmd, capture_output=True, text=True, timeout=1800)
    digest = (done.stdout or "").split(" ", 1)[0].strip().lower()
    if done.returncode != 0 or not HEX64.match(digest):
        raise RuntimeError(f"could not hash {model.name} on the phone")
    return digest


def check_fit(model, gpu, free_disk_bytes, total_ram_mb=None, force=False, cached=False) -> tuple[bool, str]:
    """Return (ok, note); a GPU that is too small still returns True with a CPU note.

    `force` skips the GPU and memory checks, never the disk check. A `cached` model needs no new disk."""
    if not cached and free_disk_bytes < model.size + SLACK_BYTES:
        return False, "not enough disk space"
    if force:
        return True, ""
    need = a.need_mb(model.size // 1048576)
    on_gpu = gpu["backend"] != "cpu"
    if on_gpu and need <= gpu["budget_mb"]:
        return True, ""
    if total_ram_mb is not None and need > 0.5 * total_ram_mb:
        return False, f"needs {need} MB, more than half of this computer's {total_ram_mb} MB memory"
    if on_gpu:
        return True, f"needs {need} MB but the GPU has {gpu['budget_mb']} MB: it will run on the CPU instead"
    return True, ""


def _install_root() -> Path:
    return ps.install_dir(platform.system(), Path.home())


def cache_dir() -> Path:
    return a.data_dir() / "phone-models"


def runtime_args(rest: list[str]) -> list[str]:
    """--runtime-dir for the setup run, unless the caller gave one: <OPOS_GPU_LINK_HOME>/runtime when that
    exists (the data folder autosetup uses), else the runtime phone setup installed."""
    if any(r == "--runtime-dir" or r.startswith("--runtime-dir=") for r in rest):
        return []
    home = os.environ.get("OPOS_GPU_LINK_HOME")
    for runtime in ([Path(home) / "runtime"] if home else []) + [_install_root() / "runtime"]:
        if runtime.is_dir():
            return ["--runtime-dir", str(runtime)]
    return []


def _free_disk(path: Path) -> int:
    while not path.exists() and path != path.parent:
        path = path.parent
    return shutil.disk_usage(path).free


def _windows_physical_mb():
    """Installed physical RAM, from GlobalMemoryStatusEx. None if it cannot be read."""
    try:
        class MEMORYSTATUSEX(ctypes.Structure):
            _fields_ = (
                ("dwLength", ctypes.c_ulong),
                ("dwMemoryLoad", ctypes.c_ulong),
                ("ullTotalPhys", ctypes.c_ulonglong),
                ("ullAvailPhys", ctypes.c_ulonglong),
                ("ullTotalPageFile", ctypes.c_ulonglong),
                ("ullAvailPageFile", ctypes.c_ulonglong),
                ("ullTotalVirtual", ctypes.c_ulonglong),
                ("ullAvailVirtual", ctypes.c_ulonglong),
                ("ullAvailExtendedVirtual", ctypes.c_ulonglong),
            )

        status = MEMORYSTATUSEX()
        status.dwLength = ctypes.sizeof(MEMORYSTATUSEX)
        if not ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
            return None
        total = int(status.ullTotalPhys)
    except (AttributeError, OSError, ValueError):
        return None
    return total // 1048576 if total > 0 else None


def _total_ram_mb():
    # os.sysconf("SC_PHYS_PAGES") is missing on Windows, so the half-RAM check never ran there.
    if sys.platform == "win32":
        return _windows_physical_mb()
    try:
        page, pages = os.sysconf("SC_PAGE_SIZE"), os.sysconf("SC_PHYS_PAGES")
    except (AttributeError, ValueError, OSError):
        return None
    return page * pages // 1048576 if page > 0 and pages > 0 else None


def _update_index(dest: Path, sha: str, model) -> None:
    index = dest / "index.json"
    try:
        data = json.loads(index.read_text())
    except (OSError, ValueError):
        data = {}
    if not isinstance(data, dict):
        data = {}
    data[sha] = {"name": model.name, "size": model.size, "source": model.source}
    fd, name = tempfile.mkstemp(dir=dest, prefix="index.", suffix=".tmp")
    try:
        with os.fdopen(fd, "w") as handle:
            json.dump(data, handle, indent=2)
        os.replace(name, index)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise


def cached_copy(sha: str, dest_dir=None) -> Path | None:
    """The cached copy of the model with this SHA-256, if it is there and intact."""
    final = (Path(dest_dir) if dest_dir else cache_dir()) / f"{sha}.gguf"
    return final if final.exists() and a.sha256_file(final) == sha else None


def pull_model(adb, serial, model, runner=subprocess.run, dest_dir=None, sha=None) -> Path:
    """Copy the model into the cache, verified by size and SHA-256; reuse a matching cached copy."""
    dest = Path(dest_dir) if dest_dir else cache_dir()
    dest.mkdir(parents=True, exist_ok=True)
    sha = sha or phone_sha256(adb, serial, model, runner)
    hit = cached_copy(sha, dest)
    if hit:
        return hit
    final = dest / f"{sha}.gguf"
    fd, tmp_name = tempfile.mkstemp(dir=dest, prefix=f"{sha}.", suffix=".part")
    os.close(fd)
    tmp = Path(tmp_name)
    try:
        if model.source == "sdcard":
            done = runner(_adb(adb, serial, "pull", model.phone_path, str(tmp)), capture_output=True, text=True)
        else:
            cmd = _adb(adb, serial, "exec-out", "run-as", "com.termux", "cat", shlex.quote(model.phone_path))
            with tmp.open("wb") as handle:
                done = runner(cmd, stdout=handle, stderr=subprocess.PIPE)
        if done.returncode != 0:
            raise RuntimeError(f"copy of {model.name} from the phone failed")
        if tmp.stat().st_size != model.size:
            raise RuntimeError(f"{model.name} copied with the wrong size")
        if a.sha256_file(tmp) != sha:
            raise RuntimeError(f"{model.name} copied with a different checksum")
        os.replace(tmp, final)
    except BaseException:
        tmp.unlink(missing_ok=True)
        raise
    _update_index(dest, sha, model)
    return final


def pick_serial(adb, runner=subprocess.run) -> str:
    """The only phone in the 'adb devices' list that is ready."""
    done = runner([adb, "devices"], capture_output=True, text=True, timeout=30)
    ready = []
    for line in (done.stdout or "").splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            ready.append(parts[0])
    if len(ready) != 1:
        raise RuntimeError(f"found {len(ready)} phones; pass --serial")
    return ready[0]


def _find(models, name) -> PhoneModel:
    for m in models:
        if m.name == name:
            return m
    raise RuntimeError(f"{name} is not on the phone (try --all)")


def _launch(cmd: list[str]) -> int:
    """Run the setup in place of this process; Windows cannot replace a process, so wait for it there."""
    if os.name == "nt":
        return subprocess.call(cmd)
    os.execv(cmd[0], cmd)
    return 0


def main(argv=None) -> int:
    args_in = list(sys.argv[1:] if argv is None else argv)
    rest: list[str] = []
    if "--" in args_in:
        cut = args_in.index("--")
        args_in, rest = args_in[:cut], args_in[cut + 1:]
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--adb", default="adb")
    p.add_argument("--serial")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list").add_argument("--all", action="store_true")
    for cmd in ("pull", "serve"):
        s = sub.add_parser(cmd)
        s.add_argument("name")
        s.add_argument("--all", action="store_true")
        s.add_argument("--force-fit", action="store_true", help="skip the GPU and memory check (never the disk check)")
    args = p.parse_args(args_in)
    try:
        serial = args.serial or pick_serial(args.adb)
        models = list_phone_models(args.adb, serial, nvidia_only=not args.all)
        if args.cmd == "list":
            for m in models:
                print(f"{m.name}\t{m.size // 1048576} MB\t{m.maker}\t{m.source}")
            return 0
        model = _find(models, args.name)
        gpu, free, ram = a.detect_gpu(), _free_disk(cache_dir()), _total_ram_mb()
        ok, note = check_fit(model, gpu, free, ram, args.force_fit, cached=True)
        if not ok:
            a.say(note)
            return 2
        sha, hit = None, None
        has_disk, no_disk_note = check_fit(model, gpu, free, ram, args.force_fit)
        if not has_disk:
            sha = phone_sha256(args.adb, serial, model)
            hit = cached_copy(sha)
            if not hit:
                a.say(no_disk_note)
                return 2
        if note:
            a.say(note)
        path = hit or pull_model(args.adb, serial, model, sha=sha)
        if args.cmd == "serve":
            script = str(Path(__file__).resolve().parent / "gpu_link_autosetup.py")
            return _launch([sys.executable, "-B", script, "--own-server", "--adb", args.adb, "--serial", serial,
                            "--model-path", str(path), "--models-dir", str(cache_dir()),
                            *runtime_args(rest), *rest])
    except (RuntimeError, OSError, subprocess.SubprocessError) as err:
        a.say(str(err))
        return 1
    print(path)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
