# SPDX-License-Identifier: Apache-2.0
# ruff: noqa: F401
"""Plug-and-play setup for the OPOS GPU Link desktop companion.

Run once on any computer: it finds this computer's GPU, an inference runtime
and models that fit, finds (or fetches) adb, waits for the phone with clear
instructions, then starts the signed GPU Link companion against the local
models. No relays: the phone talks only to this computer, over USB.

The setup modules resolve shared names through this entry point.

Safety rules baked in:
- Only loopback servers are probed, and only GET /v1/models.
- Protected ports are never probed unless the listener belongs to LM Studio
  (checked by process *name* only; command lines are never read, because they
  can contain API keys). --strict-ports skips them entirely.
- Servers that need an API key are skipped; no key of yours is read or sent.
- Our own llama-server instances bind 127.0.0.1 only, require a random per-run
  key (given via a private temp file that is deleted once the servers are up,
  and via an environment variable of this process for the companion; never on
  a command line, in a log or on screen), and accept same-origin CORS only.
- Every download is checked against a pinned SHA-256 before it is used.
- A model is loaded only when we launch our own server, and every server is
  stopped (models unloaded) when the companion exits.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import platform
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
import urllib.request
import zipfile
from importlib.util import module_from_spec as _module_from_spec
from importlib.util import spec_from_file_location as _spec_from_file_location
from pathlib import Path, PureWindowsPath

FROZEN = bool(getattr(sys, "frozen", False))
HERE = Path(__file__).resolve().parent
RESOURCES = Path(
    getattr(sys, "_MEIPASS", HERE)
)  # where PyInstaller unpacks bundled files
sys.path.insert(0, str(HERE))
if __name__ == "__main__" and (FROZEN or globals().get("__spec__") is None):
    from gpu_link_autosetup import main

    raise SystemExit(main())

import gpu_link_discover
import gpu_link_pins as pins

try:
    from gpu_link_health import (
        PROTECTED_PIDS,
        PROTECTED_PORTS,
        FallbackPlan,
        Model,
        Watchdog,
        watchdog_enabled,
    )
except ImportError:
    FallbackPlan = Model = Watchdog = None
    PROTECTED_PORTS = frozenset()
    PROTECTED_PIDS = frozenset({41484, 10188, 24001})


# We never *launch* on a protected port, nor on 1235 (LM Studio's usual port).
LAUNCH_FORBIDDEN = frozenset(gpu_link_discover.PROTECTED_PORTS) | {
    1235,
    1237,
    41484,
    56795,
    56740,
    24001,
}
CANDIDATE_PORTS = (1235, 8000, 8001, 5001, 1337, 18090, 18091, 18092, 18093)
LMSTUDIO_DEFAULT_PORT = 1234
LLAMA_TAG = pins.LLAMA_TAG
GITHUB_RELEASE = "https://github.com/ggml-org/llama.cpp/releases/download/{tag}/{name}"
KEY_ENV = "OPOS_GPU_LINK_SERVER_KEY"
OFFLINE_ENV = (
    "OPOS_GPU_LINK_OFFLINE"  # 1/true/yes/on: refuse downloads (show-day / --offline)
)
GPU_ENV = "OPOS_GPU_LINK_GPU"  # auto | nvidia | amd | intel | cpu: which GPU vendor to use (hides the others)
GPU_CHOICES = ("auto", "nvidia", "amd", "intel", "cpu")
FAKE_DRIVER_ENV = "OPOS_GPU_LINK_FAKE_NVIDIA_DRIVER"  # test hook: pretend nvidia-smi reported this driver version
MIN_MEASURED_VRAM_MB = (
    2048  # a GPU with less dedicated memory (an iGPU) keeps the fixed Vulkan budget
)
VRAM_MARGIN_MB = (
    512  # reserved from free VRAM; 768 left the 5080 107 MB short of 3 lanes, see test
)
CPU_BUDGET_MB = 2000
IGPU_BUDGET_CAP_MB = 3500
SLOTS = 2
# A demo wants snappy answers: by default cap the main model's file size even
# when more memory is free (OPOS_GPU_LINK_MAX_MODEL_MB or --budget-mb changes it).
DEMO_MAX_MB = int(os.environ.get("OPOS_GPU_LINK_MAX_MODEL_MB", "10000"))


def say(message: str) -> None:
    print("GPU Link: " + message, flush=True)


def banner(lines) -> None:
    for line in lines:
        say(line)


def _run(cmd, runner=subprocess.run, timeout=10, env=None):
    try:
        result = runner(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=timeout,
            check=False,
            env=env,
        )
    except (OSError, subprocess.TimeoutExpired):
        return None
    if result.returncode != 0:
        return None
    return result.stdout.decode("utf-8", "replace")


def data_dir() -> Path:
    """Where downloads and logs live. Next to the script when run from source;
    in the user's data folder for a bundle (its own folder is temporary)."""
    env = os.environ.get("OPOS_GPU_LINK_HOME")
    if env:
        return Path(env)
    if not FROZEN:
        return HERE
    system = platform.system()
    if system == "Darwin":
        return Path.home() / "Library" / "Application Support" / "OPOS GPU Link"
    if system == "Windows":
        return Path(os.environ.get("LOCALAPPDATA", Path.home())) / "OPOS" / "GPU Link"
    return (
        Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local" / "share"))
        / "opos-gpu-link"
    )


def _sidecar(path: Path) -> Path:
    return path.with_name(path.name + ".verified")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(4 << 20)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


_SIDECAR_FORMAT = "v2"


def _verified_token(sha256: str, st) -> str:
    """What a sidecar records about a file that passed a full SHA-256 check.

    Device, inode, size, mtime and ctime together. A process can set mtime back with
    utime(), but it cannot set ctime back: any write, utime() or rename moves ctime
    forward, so a swapped file no longer matches and is rehashed in full.
    Limit: on Windows st_ctime is the creation time, which a rewrite in place does
    not change, so there the sidecar is only as strong as size + mtime + file index.
    """
    return (f"{_SIDECAR_FORMAT} {sha256} {st.st_dev} {st.st_ino} {st.st_size} "
            f"{st.st_mtime_ns} {st.st_ctime_ns}")


def verified_file(path: Path, sha256: str) -> bool:
    """True if the file matches the pin. A sidecar remembers a past full check.

    The full hash is skipped only when the sidecar matches the file's current identity
    exactly (see _verified_token). Any other sidecar, including one written by an older
    version, causes one full rehash, and the sidecar is then rewritten.
    """
    try:
        st = path.stat()
    except OSError:
        return False
    side = _sidecar(path)
    token = _verified_token(sha256, st)
    try:
        if not side.is_symlink() and side.read_text() == token:
            return True
    except OSError:
        pass
    if sha256_file(path) != sha256:
        return False
    try:
        # Only remember the check if the file did not change while it was being read.
        if _verified_token(sha256, path.stat()) == token and not side.is_symlink():
            side.write_text(token)
    except OSError:
        pass
    return True


def download(
    url: str, dest: Path, label: str, sha256: str, size=None, mark_model_copy=False
) -> Path:
    """Fetch url to dest and refuse anything that does not match the pinned SHA-256."""
    if is_offline():
        raise RuntimeError(f"{label}: downloads are disabled (--offline)")
    if not sha256 or not re.fullmatch(r"[0-9a-f]{64}", sha256):
        raise RuntimeError(f"{label}: refusing an unpinned download")
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and verified_file(dest, sha256):
        return dest
    dest.unlink(missing_ok=True)
    part = dest.with_name(dest.name + ".part")
    say(f"Downloading {label} (one time) ...")
    request = urllib.request.Request(url, headers={"User-Agent": "opos-gpu-link"})
    h = hashlib.sha256()
    with (
        urllib.request.urlopen(request, timeout=60) as response,
        part.open("wb") as out,
    ):
        total = int(response.headers.get("Content-Length") or size or 0)
        done, last = 0, 0.0
        while True:
            chunk = response.read(1 << 20)
            if not chunk:
                break
            out.write(chunk)
            h.update(chunk)
            done += len(chunk)
            if time.monotonic() - last > 5:
                last = time.monotonic()
                say(
                    f"  {label}: "
                    + (f"{100 * done // total}%" if total else f"{done >> 20} MB")
                )
    if h.hexdigest() != sha256:
        part.unlink(missing_ok=True)
        raise RuntimeError(f"{label}: SHA-256 mismatch, download discarded (not used)")
    part.replace(dest)
    verified_file(dest, sha256)
    if mark_model_copy:
        marker = _model_copy_marker(dest)
        pending = None
        try:
            with tempfile.NamedTemporaryFile(
                "w",
                dir=dest.parent,
                prefix=".opos-copy-",
                delete=False,
                encoding="ascii",
                newline="\n",
            ) as pending:
                pending.write(_model_copy_receipt(dest, sha256))
            Path(pending.name).replace(marker)
        finally:
            if pending is not None:
                Path(pending.name).unlink(missing_ok=True)
    return dest


# ---------------------------------------------------------------- main ----

MAC_PROFILER = "/usr/sbin/system_profiler"
# The phone's wire-label rule (gpu_link_proto.valid_label); test_gpu_link_autosetup checks they agree.
WIRE_LABEL = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9 -]{0,22}[A-Za-z0-9])?")


def _wire_words(text: str) -> str:
    text = re.sub(r"[^A-Za-z0-9 -]", " ", text or "")
    return re.sub(r"\s+", " ", text).strip(" -")


_MODEL_NAME_CACHE: list[str] = []


def mac_model_name(runner=None) -> str:
    """This Mac's model name ("MacBook Pro", "Mac mini"), or "" when it cannot be read.

    Reads the locale-independent machine_name from system_profiler's JSON once per process
    (5 s cap, stdin closed); a runner passed by a test is never cached."""
    if runner is None and _MODEL_NAME_CACHE:
        return _MODEL_NAME_CACHE[0]
    name = ""
    try:
        done = (runner or subprocess.run)(
            [MAC_PROFILER, "-json", "SPHardwareDataType"],
            capture_output=True,
            text=True,
            stdin=subprocess.DEVNULL,
            timeout=5,
            check=False,
        )
        if done.returncode == 0:
            items = json.loads(done.stdout or "{}").get("SPHardwareDataType") or []
            if (
                isinstance(items, list)
                and items
                and isinstance(items[0], dict)
                and isinstance(items[0].get("machine_name"), str)
            ):
                name = _wire_words(items[0]["machine_name"])
    except (OSError, subprocess.SubprocessError, ValueError, AttributeError, TypeError):
        name = ""
    if runner is None:
        _MODEL_NAME_CACHE[:] = [name]
    return name


def safe_label(gpu, system=None, model_name=None) -> str:
    """The pairing label on the wire, also the phone's name for this computer.

    A Mac is named as a Mac ("M5 Pro MacBook Pro"); other computers stay "<GPU> PC". The phone
    keeps the label it saw at pairing, so a new label takes effect only at the next pairing
    (Forget on the phone, then --reset-pairing on the companion)."""
    name = re.sub(
        r"(?i)nvidia|geforce|apple|\(r\)|\(tm\)|corporation", "", gpu.get("name") or ""
    )
    name = _wire_words(name)
    if (system or platform.system()) == "Darwin":
        model = _wire_words(mac_model_name() if model_name is None else model_name)
        noun = "MacBook" if model.lower().startswith("macbook") else "Mac"
        for label in (
            f"{name} {model}" if model else "",
            f"{name} {noun}",
            model,
            noun,
        ):
            label = label.strip()
            if WIRE_LABEL.fullmatch(label):
                return label
    label = (name + " PC").strip() if name else "GPU PC"
    label = label[:24].strip(" -")
    return label if WIRE_LABEL.fullmatch(label) else "GPU PC"


def ready_lines(gpu_name, lanes, noun):
    """Show what loaded and what the person must do before the link is ready."""
    names = ", ".join(lane["label"] for lane in lanes)
    return [
        f"{noun} hardware: {gpu_name}.",
        f"Computer {'models' if len(lanes) != 1 else 'model'}: {names}."
        if names
        else "No computer model selected.",
        "If a pairing code appears, compare it on both screens and tap Allow on the phone.",
        "Wait until GPU Link says it is ready before asking.",
        "Unplug to pause. Replug while GPU Link is running to reconnect.",
        "Wireless: coming later.",
        "Press Ctrl-C to stop.",
    ]


def protected_flags(chat_url: str):
    """The r23 companion only accepts a protected port with an explicit opt-in."""
    _, _, port, _ = gpu_link_discover.probe_origin(chat_url.split("/v1")[0])
    if port in gpu_link_discover.PROTECTED_PORTS:
        return ["--probe-url", chat_url, "--allow-protected-port"]
    return []


class _LauncherNamespace:
    def __getattr__(self, name):
        try:
            return globals()[name]
        except KeyError:
            raise AttributeError(name) from None

    def load(self, name):
        spec = _spec_from_file_location(name, HERE / f"{name}.py")
        module = _module_from_spec(spec)
        module.setup = self
        spec.loader.exec_module(module)
        return module


if (
    __name__.rsplit(".", 1)[-1] != "gpu_link_autosetup"
    or getattr(sys.modules.get(__name__), "__dict__", None) is not globals()
):
    import gpu_link_setup_defaults as _defaults

    _launcher = _LauncherNamespace()
    _cli = _launcher.load("gpu_link_setup_cli")
    _gpu = _launcher.load("gpu_link_setup_gpu")
    _models = _launcher.load("gpu_link_setup_models")
    _phone = _launcher.load("gpu_link_setup_phone")
    _runtime = _launcher.load("gpu_link_setup_runtime")
    _server = _launcher.load("gpu_link_setup_server")
elif __package__:
    from . import gpu_link_setup_cli as _cli
    from . import gpu_link_setup_defaults as _defaults
    from . import gpu_link_setup_gpu as _gpu
    from . import gpu_link_setup_models as _models
    from . import gpu_link_setup_phone as _phone
    from . import gpu_link_setup_runtime as _runtime
    from . import gpu_link_setup_server as _server
else:
    import gpu_link_setup_cli as _cli
    import gpu_link_setup_defaults as _defaults
    import gpu_link_setup_gpu as _gpu
    import gpu_link_setup_models as _models
    import gpu_link_setup_phone as _phone
    import gpu_link_setup_runtime as _runtime
    import gpu_link_setup_server as _server

Terminated = _cli.Terminated
_raise_terminated = _cli._raise_terminated
arguments = _cli.arguments
companion_args = _cli.companion_args
env_flag = _cli.env_flag
install_term_handler = _cli.install_term_handler
is_offline = _cli.is_offline
main = _cli.main
pause_if_interactive = _cli.pause_if_interactive
print_detect = _cli.print_detect
run = _cli.run
selftest = _cli.selftest
setup_error_message = _cli.setup_error_message
should_default_offline = _cli.should_default_offline
start_script_argv = _cli.start_script_argv
user_opted_out_of_offline_default = _cli.user_opted_out_of_offline_default

ALIAS = _defaults.ALIAS
CTX = _defaults.CTX
MAX_EXTRAS = _defaults.MAX_EXTRAS

CUDA_12_4_MIN_DRIVER = _gpu.CUDA_12_4_MIN_DRIVER
CUDA_DEVICE = _gpu.CUDA_DEVICE
DISCRETE_NAMES = _gpu.DISCRETE_NAMES
DRM_ROOT = _gpu.DRM_ROOT
LINUX_CUDA_12_8_MIN_DRIVER = _gpu.LINUX_CUDA_12_8_MIN_DRIVER
NVIDIA_ICD = _gpu.NVIDIA_ICD
NVIDIA_NAME = _gpu.NVIDIA_NAME
PCI_GPU = _gpu.PCI_GPU
PCI_SLOT = _gpu.PCI_SLOT
SOFTWARE_GPU = _gpu.SOFTWARE_GPU
VENDOR_IDS = _gpu.VENDOR_IDS
VENDOR_NAMES = _gpu.VENDOR_NAMES
VIRTUAL_GPU = _gpu.VIRTUAL_GPU
WINDOWS_GPU_MEMORY_SCRIPT = _gpu.WINDOWS_GPU_MEMORY_SCRIPT
_detect_mac = _gpu._detect_mac
_forced_unavailable = _gpu._forced_unavailable
_name_key = _gpu._name_key
_vulkan_gpu = _gpu._vulkan_gpu
bytes_to_mb = _gpu.bytes_to_mb
card_for_gpu = _gpu.card_for_gpu
cpu_has_avx = _gpu.cpu_has_avx
cuda_variant = _gpu.cuda_variant
describe_gpu = _gpu.describe_gpu
detect_gpu = _gpu.detect_gpu
detect_vulkan_gpu = _gpu.detect_vulkan_gpu
fake_driver_version = _gpu.fake_driver_version
hide_nvidia = _gpu.hide_nvidia
integrated_budget = _gpu.integrated_budget
linux_amd_memory = _gpu.linux_amd_memory
match_adapter = _gpu.match_adapter
moltenvk_env = _gpu.moltenvk_env
normalize_gpu_choice = _gpu.normalize_gpu_choice
parse_lspci = _gpu.parse_lspci
parse_rocm_cards = _gpu.parse_rocm_cards
parse_rocm_smi = _gpu.parse_rocm_smi
parse_vulkaninfo_summary = _gpu.parse_vulkaninfo_summary
pci_gpus = _gpu.pci_gpus
read_drm_cards = _gpu.read_drm_cards
read_int = _gpu.read_int
vendor_memory = _gpu.vendor_memory
vram_used_mb = _gpu.vram_used_mb
windows_gpu_memory = _gpu.windows_gpu_memory

_LFM2_DISPLAY = _models._LFM2_DISPLAY
CODER = _models.CODER
MAKERS = _models.MAKERS
PROFILE_RX580 = _models.PROFILE_RX580
RX580_GPU = _models.RX580_GPU
RX580_LOCAL_OK = _models.RX580_LOCAL_OK
SKIP_GGUF = _models.SKIP_GGUF
_model_copy_marker = _models._model_copy_marker
_model_copy_receipt = _models._model_copy_receipt
_offline_choice = _models._offline_choice
catalog_entry = _models.catalog_entry
choose_models = _models.choose_models
choose_server_model = _models.choose_server_model
display_maker = _models.display_maker
display_model_label = _models.display_model_label
ensure_model = _models.ensure_model
estimate_params_b = _models.estimate_params_b
gpu_note = _models.gpu_note
gpu_profile = _models.gpu_profile
is_coder = _models.is_coder
label_of = _models.label_of
maker_of = _models.maker_of
model_cache_is_inside_data_dir = _models.model_cache_is_inside_data_dir
model_dirs = _models.model_dirs
need_mb = _models.need_mb
pick_extras = _models.pick_extras
pick_model = _models.pick_model
plan = _models.plan
profile_catalog = _models.profile_catalog
profile_local_ok = _models.profile_local_ok
remove_model_copies = _models.remove_model_copies
scan_local_ggufs = _models.scan_local_ggufs
scan_roots = _models.scan_roots
served_model_label = _models.served_model_label

PHONE_TEXT = _phone.PHONE_TEXT
_adb_missing_error = _phone._adb_missing_error
_decode_stdout = _phone._decode_stdout
_running_adb_server_from_lsof = _phone._running_adb_server_from_lsof
_running_adb_server_from_netstat = _phone._running_adb_server_from_netstat
_same_adb = _phone._same_adb
_usable_adb_binary = _phone._usable_adb_binary
adb_candidates = _phone.adb_candidates
ensure_adb = _phone.ensure_adb
is_bare_command = _phone.is_bare_command
phone_state = _phone.phone_state
prefer_running_adb_server = _phone.prefer_running_adb_server
resolve_adb_path = _phone.resolve_adb_path
running_adb_server_executable = _phone.running_adb_server_executable
wait_for_phone = _phone.wait_for_phone

Runtime = _runtime.Runtime
check_lane_output = _runtime.check_lane_output
fetch_plan = _runtime.fetch_plan
looks_like_text = _runtime.looks_like_text
start_runtime = _runtime.start_runtime

_RUNTIME_DIR = _server._RUNTIME_DIR
DEFAULT_LAUNCH_PORT = _server.DEFAULT_LAUNCH_PORT
GPU_BUFFER = _server.GPU_BUFFER
JOB_GROUP_ENV = _server.JOB_GROUP_ENV
LAUNCH_PORT_SPAN = _server.LAUNCH_PORT_SPAN
MAX_LAUNCH_START_PORT = _server.MAX_LAUNCH_START_PORT
OFFLOAD = _server.OFFLOAD
LaunchedServer = _server.LaunchedServer
_exe = _server._exe
_llama_server_names = _server._llama_server_names
_runtime_variant = _server._runtime_variant
bundled_llama_archive = _server.bundled_llama_archive
bundled_llama_archive_facts = _server.bundled_llama_archive_facts
bundled_noavx_archive = _server.bundled_noavx_archive
choose_port = _server.choose_port
classify_devices = _server.classify_devices
ensure_bundled_llama_archives = _server.ensure_bundled_llama_archives
ensure_exec = _server.ensure_exec
ensure_llama_server = _server.ensure_llama_server
ensure_noavx_vulkan = _server.ensure_noavx_vulkan
extract = _server.extract
find_existing_servers = _server.find_existing_servers
find_llama_server = _server.find_llama_server
gpu_memory_used_mb = _server.gpu_memory_used_mb
hide_nvidia_env = _server.hide_nvidia_env
launch_llama_server = _server.launch_llama_server
library_dirs = _server.library_dirs
list_devices = _server.list_devices
llama_archive_names = _server.llama_archive_names
llama_asset = _server.llama_asset
looks_like_lmstudio = _server.looks_like_lmstudio
new_key = _server.new_key
no_avx_mac_without_profile = _server.no_avx_mac_without_profile
noavx_tree_ok = _server.noavx_tree_ok
nvidia_pid_memory = _server.nvidia_pid_memory
nvidia_total_used_mb = _server.nvidia_total_used_mb
official_bundle_llama_archives = _server.official_bundle_llama_archives
official_bundle_llama_gpus = _server.official_bundle_llama_gpus
parse_offload_log = _server.parse_offload_log
pick_vulkan_device = _server.pick_vulkan_device
port_free = _server.port_free
port_owner_name = _server.port_owner_name
probe_binary = _server.probe_binary
runtime_env = _server.runtime_env
server_command = _server.server_command
server_session_options = _server.server_session_options
verify_gpu = _server.verify_gpu
wait_healthy = _server.wait_healthy
wants_noavx_vulkan = _server.wants_noavx_vulkan
write_key_file = _server.write_key_file

if __name__ == "__main__":
    raise SystemExit(main())
