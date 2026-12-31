# SPDX-License-Identifier: Apache-2.0
"""Plug-and-play setup for the OPOS GPU Link desktop companion.

Run once on any computer: it finds this computer's GPU, an inference runtime
and models that fit, finds (or fetches) adb, waits for the phone with clear
instructions, then starts the signed GPU Link companion against the local
models. No relays: the phone talks only to this computer, over USB.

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
import errno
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
from contextlib import contextmanager
from pathlib import Path, PureWindowsPath

HERE = Path(__file__).resolve().parent
RESOURCES = Path(getattr(sys, "_MEIPASS", HERE))  # where PyInstaller unpacks bundled files
sys.path.insert(0, str(HERE))
import gpu_link_discover  # noqa: E402
import gpu_link_pins as pins  # noqa: E402
from gpu_link_backend import (  # noqa: E402
    LLAMACPP, MLX, add_backend_argument, add_mlx_arguments, validate_mlx_arguments,
)
from gpu_link_health import (  # noqa: E402
    PROTECTED_PIDS,
    FallbackPlan,
    Model,
    Watchdog,
    watchdog_enabled,
)
from gpu_link_paths import FROZEN, data_dir as _default_data_dir  # noqa: E402

# We never *launch* on a protected port, nor on 1235 (LM Studio's usual port).
LAUNCH_FORBIDDEN = frozenset(gpu_link_discover.PROTECTED_PORTS) | {1235, 1237, 41484, 56795, 56740, 24001}
CANDIDATE_PORTS = (1235, 8000, 8001, 5001, 1337, 18090, 18091, 18092, 18093)
LMSTUDIO_DEFAULT_PORT = 1234
DEFAULT_LAUNCH_PORT = 18090
LAUNCH_PORT_SPAN = 10
MAX_LAUNCH_START_PORT = 65536 - LAUNCH_PORT_SPAN
LLAMA_TAG = pins.LLAMA_TAG
GITHUB_RELEASE = "https://github.com/ggml-org/llama.cpp/releases/download/{tag}/{name}"
NO_PHONE_READY = "Models ready. Phone link is off. Press Ctrl-C to stop."
KEY_ENV = "OPOS_GPU_LINK_SERVER_KEY"
OFFLINE_ENV = "OPOS_GPU_LINK_OFFLINE"  # 1/true/yes/on: refuse downloads
GPU_ENV = "OPOS_GPU_LINK_GPU"  # auto | nvidia | amd | intel | cpu: which GPU vendor to use (hides the others)
GPU_CHOICES = ("auto", "nvidia", "amd", "intel", "cpu")
FAKE_DRIVER_ENV = "OPOS_GPU_LINK_FAKE_NVIDIA_DRIVER"  # test hook: pretend nvidia-smi reported this driver version
MIN_MEASURED_VRAM_MB = 2048  # a GPU with less dedicated memory (an iGPU) keeps the fixed Vulkan budget
ALIAS = "opos-gpu-link"
CTX = 8192
VRAM_MARGIN_MB = 512  # reserved from free VRAM; 768 left the 5080 107 MB short of 3 lanes, see test
CPU_BUDGET_MB = 2000
IGPU_BUDGET_CAP_MB = 3500
SLOTS = 2
MAX_EXTRAS = 2
# A demo wants snappy answers: by default cap the main model's file size even
# when more memory is free (OPOS_GPU_LINK_MAX_MODEL_MB or --budget-mb changes it).
DEMO_MAX_MB = int(os.environ.get("OPOS_GPU_LINK_MAX_MODEL_MB", "10000"))

# NVIDIA first: "Llama-3.1-Nemotron" and "Nemotron-3.5-Bolt" (post-trained from Gemma 4) are NVIDIA models.
MAKERS = (("nemotron", "NVIDIA"), ("aceinstruct", "NVIDIA"), ("minitron", "NVIDIA"),
          ("gemma", "Google"), ("qwen", "Qwen"), ("llama", "Meta"), ("mistral", "Mistral AI"),
          ("phi", "Microsoft"), ("lfm", "Liquid AI"), ("smollm", "Hugging Face"),
          ("granite", "IBM"), ("deepseek", "DeepSeek"), ("glm", "Z.ai"))
SKIP_GGUF = re.compile(r"(mmproj|embed|rerank|vocab|clip|whisper|-0000[2-9]-of-|dflash|draft|eagle|speculat)", re.I)
# Coder / math / tool-tuned models are poor demo answerers for general questions.
CODER = re.compile(r"(coder|codestral|codegemma|codellama|starcoder|devstral|[-_.]code[-_.]|math|prover)", re.I)


def model_restart_line(pid: int, port: int) -> str:
    return f"Model server restarted on port {port} (PID {pid})."


def say(message: str) -> None:
    print("GPU Link: " + message, flush=True)


def banner(lines) -> None:
    for line in lines:
        say(line)


def _run(cmd, runner=subprocess.run, timeout=10, env=None):
    try:
        result = runner(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                        timeout=timeout, check=False, env=env)
    except (OSError, subprocess.TimeoutExpired):
        return None
    if result.returncode != 0:
        return None
    return result.stdout.decode("utf-8", "replace")


def data_dir() -> Path:
    return _default_data_dir(HERE, frozen=FROZEN)


# ---------------------------------------------------------------- GPU ----

def cpu_has_avx(runner=subprocess.run, system=None) -> bool:
    system = system or platform.system()
    if platform.machine().lower() in ("arm64", "aarch64"):
        return True  # AVX is an x86 feature; Arm builds do not need it
    if system == "Linux":
        try:
            return " avx " in " " + Path("/proc/cpuinfo").read_text().split("flags", 1)[1].split("\n", 1)[0] + " "
        except (OSError, IndexError):
            return True
    if system == "Darwin":
        feats = (_run(["sysctl", "-n", "machdep.cpu.features"], runner) or "") + \
                (_run(["sysctl", "-n", "machdep.cpu.leaf7_features"], runner) or "")
        return "AVX1.0" in feats or "AVX2" in feats
    return True


VENDOR_IDS = {0x10DE: "NVIDIA", 0x1002: "AMD", 0x8086: "Intel"}
NVIDIA_NAME = re.compile(r"\b(?:NVIDIA|GeForce|Quadro|Tesla)\b|\b(?:RTX|GTX)(?=\b|\d)", re.I)
NVIDIA_ICD = re.compile(r"nvidia|nouveau", re.I)
CUDA_DEVICE = re.compile(r"^\s*CUDA\d*\s*:", re.I)
SOFTWARE_GPU = re.compile(r"\b(?:llvmpipe|lavapipe|software|swrast)\b", re.I)
VIRTUAL_GPU = re.compile(r"\b(?:VMware|QEMU|virtio|Red Hat|Microsoft Hyper-V|ASPEED|Matrox)\b", re.I)
VENDOR_NAMES = {
    "NVIDIA": NVIDIA_NAME,
    "AMD": re.compile(r"Advanced Micro Devices|\[AMD/ATI\]|\b(?:AMD|ATI|Radeon)\b", re.I),
    "Intel": re.compile(r"\b(?:Intel|Arc)\b", re.I),
}
DISCRETE_NAMES = {
    "AMD": re.compile(r"\b(?:Radeon (?:RX|Pro|VII)\b|Radeon (?:R9|R7|HD)\b|Instinct|FirePro\b)", re.I),
    "Intel": re.compile(r"\b(?:Arc|DG1|DG2|Battlemage|BMG|Data Center GPU)\b", re.I),
}
PCI_SLOT = re.compile(r"[\da-f]{4}:[\da-f]{2}:[\da-f]{2}\.[0-7]", re.I)
PCI_GPU = re.compile(
    r"^\s*((?:[\da-f]{4}:)?[\da-f]{2}:[\da-f]{2}\.[0-7])\s+"
    r"(?:VGA|3D|Display)\b[^:]*:\s*(.+)$", re.I)
DRM_ROOT = Path("/sys/class/drm")


def hide_nvidia(environ=None) -> bool:
    environ = os.environ if environ is None else environ
    return (environ.get("OPOS_GPU_LINK_HIDE_NVIDIA", "").strip().lower() in ("1", "true", "yes", "on")
            or environ.get("CUDA_VISIBLE_DEVICES", "0").strip() in ("", "-1", "NoDevFiles"))


def env_flag(value) -> bool:
    return str(value or "").strip().lower() in ("1", "true", "yes", "on")


def is_offline(environ=None) -> bool:
    """True when --offline (or $OPOS_GPU_LINK_OFFLINE) has turned downloads off."""
    environ = os.environ if environ is None else environ
    return env_flag(environ.get(OFFLINE_ENV))


def user_opted_out_of_offline_default(user_argv):
    """True when the user already chose a fetch or download policy flag."""
    argv = [str(a) for a in user_argv]
    return any(a in ("--prefetch", "--offline", "--no-download") for a in argv)


def should_default_offline(user_argv, frozen=None):
    """Frozen one-file apps default to --offline, same contract as the start scripts."""
    if frozen is None:
        frozen = FROZEN
    if not frozen:
        return False
    return not user_opted_out_of_offline_default(user_argv)


def describe_gpu(name):
    """Classify a PCI or Windows display adapter by its reported name."""
    if VIRTUAL_GPU.search(name) or SOFTWARE_GPU.search(name):
        return None
    for vendor, pattern in VENDOR_NAMES.items():
        if pattern.search(name):
            return {"vendor": vendor, "name": name,
                    "discrete": vendor == "NVIDIA" or bool(DISCRETE_NAMES[vendor].search(name))}
    return None


def pci_gpus(text):
    for line in text.splitlines():
        match = PCI_GPU.match(line)
        if match:
            slot, name = match.groups()
            gpu = describe_gpu(re.sub(r"\s*\(rev [\da-f]+\)\s*$", "", name, flags=re.I).strip())
            if gpu:
                yield slot.lower(), gpu


def read_int(path, base=10):
    try:
        return int(path.read_text().strip(), base)
    except (OSError, ValueError):
        return None


def read_drm_cards(drm_root=DRM_ROOT):
    """Read optional memory counters on primary DRM nodes in MiB."""
    cards = []
    try:
        entries = sorted(Path(drm_root).iterdir())
    except OSError:
        return cards
    for entry in entries:
        if not re.fullmatch(r"card[0-9]+", entry.name):
            continue
        device = entry / "device"
        vendor = VENDOR_IDS.get(read_int(device / "vendor", 16))
        if not vendor:
            continue
        try:
            slot = device.resolve().name.lower()
        except (OSError, RuntimeError):
            slot = None
        card = {"card": entry.name, "vendor": vendor, "slot": slot,
                "boot_vga": read_int(device / "boot_vga")}
        for kind in ("vram", "gtt"):
            for field in ("total", "used"):
                value = read_int(device / f"mem_info_{kind}_{field}")
                card[f"{kind}_{field}_mb"] = bytes_to_mb(value)
        cards.append(card)
    return cards


def bytes_to_mb(value):
    try:
        return max(0, int(value) // (1024 * 1024))
    except (TypeError, ValueError, OverflowError):
        return None


def parse_rocm_cards(text):
    try:
        data = json.loads(text)
    except ValueError:
        return {}
    if not isinstance(data, dict):
        return {}
    cards = {}
    for card, fields in data.items():
        if re.fullmatch(r"card[0-9]+", card) and isinstance(fields, dict):
            total = bytes_to_mb(fields.get("VRAM Total Memory (B)"))
            if total is not None:
                cards[card] = {"total_mb": total, "used_mb": bytes_to_mb(fields.get("VRAM Total Used Memory (B)"))}
    return cards


def parse_vulkaninfo_summary(text):
    """Parse physical device records with numeric vendor IDs and short device types."""
    devices = []
    for block in re.split(r"^\s*GPU[0-9]+\s*:", text, flags=re.M)[1:]:
        fields = dict(re.findall(r"^\s*(deviceName|deviceType|vendorID)\s*=\s*([^\r\n]+)", block, re.M))
        try:
            devices.append({"name": fields["deviceName"].strip(),
                            "type": fields["deviceType"].strip().removeprefix("PHYSICAL_DEVICE_TYPE_"),
                            "vendor_id": int(fields["vendorID"].strip(), 16)})
        except (KeyError, ValueError):
            continue
    return devices


def integrated_budget(gtt_mb):
    limits = [IGPU_BUDGET_CAP_MB]
    try:
        match = re.search(r"^MemAvailable:\s+(\d+)\s+kB", Path("/proc/meminfo").read_text(), re.M)
        if match:
            limits.append(int(match[1]) // 2048)
    except OSError:
        pass
    if gtt_mb is not None:
        limits.append(gtt_mb // 2)
    return max(0, min(limits))


def card_for_gpu(cards, gpu, slot, vendor_count):
    matching = [card for card in cards if card["vendor"] == gpu["vendor"]]
    if slot:
        slot = slot if slot.count(":") == 2 else "0000:" + slot
        found = next((card for card in matching if card["slot"] == slot), None)
        if found:
            return found
        matching = [card for card in matching if not PCI_SLOT.fullmatch(card["slot"] or "")]
    return matching[0] if len(matching) == vendor_count == 1 else {}


def detect_vulkan_gpu(system, runner, which, hidden, drm_root, environ, only="auto"):
    """The best non-NVIDIA (or, without nvidia-smi, any) GPU seen through lspci/sysfs/ROCm/Vulkan/Windows.

    `hidden` (--hide-nvidia) ignores NVIDIA cards and masks its Vulkan driver; `only` ("amd"/"intel") ignores
    NVIDIA cards without masking the driver, so a mixed PC can be tested on its AMD or Intel GPU."""
    if only == "nvidia":
        return _forced_unavailable("nvidia")
    drop_nvidia = hidden or only in ("amd", "intel")
    candidates = []
    cards = []
    if system == "Linux":
        # Older callers inject a runner that handles the bare lspci command.
        candidates = list(pci_gpus(_run([which("lspci") or "lspci"], runner) or ""))
        cards = read_drm_cards(DRM_ROOT if drm_root is None else drm_root)
    elif system == "Windows":
        names = _run([which("powershell") or "powershell", "-NoProfile", "-Command",
                      "(Get-CimInstance Win32_VideoController).Name"], runner) or ""
        candidates = [(None, gpu) for line in names.splitlines() if (gpu := describe_gpu(line.strip()))]

    candidates = [(slot, gpu) for slot, gpu in candidates if not (drop_nvidia and gpu["vendor"] == "NVIDIA")]
    vulkan = []
    tool = which("vulkaninfo")
    if tool:
        env = hide_nvidia_env(environ, system=system) if hidden else None
        for device in parse_vulkaninfo_summary(_run([tool, "--summary"], runner, env=env) or ""):
            vendor = VENDOR_IDS.get(device["vendor_id"])
            if (vendor and not (hidden and vendor == "NVIDIA")
                    and device["type"] in ("DISCRETE_GPU", "INTEGRATED_GPU")
                    and not SOFTWARE_GPU.search(device["name"]) and not VIRTUAL_GPU.search(device["name"])):
                vulkan.append({"vendor": vendor, "name": device["name"],
                               "discrete": vendor == "NVIDIA" or device["type"] == "DISCRETE_GPU"})
    if not candidates:
        candidates = [(None, gpu) for gpu in vulkan if not (drop_nvidia and gpu["vendor"] == "NVIDIA")]
    if only in ("amd", "intel"):
        candidates = [(slot, gpu) for slot, gpu in candidates if gpu["vendor"].lower() == only]
    windows_rows = windows_gpu_memory(runner) if system == "Windows" and candidates else []

    rocm_cards = {}
    if system == "Linux" and any(gpu["vendor"] == "AMD" for _, gpu in candidates):
        tool = which("rocm-smi")
        if tool:
            rocm_cards = parse_rocm_cards(_run([tool, "--showmeminfo", "vram", "--json"], runner) or "")

    results = []
    for slot, gpu in candidates:
        vendor = gpu["vendor"]
        vendor_count = sum(other["vendor"] == vendor for _, other in candidates)
        peers = [other for other in vulkan if other["vendor"] == vendor]
        # A unique vendor match can classify a differently named PCI device.
        classified = next((other for other in peers if other["name"].lower() in gpu["name"].lower()), None)
        if not classified and len(peers) == vendor_count == 1:
            classified = peers[0]
        integrated = not (classified or gpu)["discrete"]
        card = card_for_gpu(cards, gpu, slot, vendor_count)
        rocm = rocm_cards.get(card.get("card")) if vendor == "AMD" else None
        if (vendor == "AMD" and rocm is None and not card and vendor_count == len(rocm_cards) == 1
                and sum(card["vendor"] == "AMD" for card in cards) <= 1):
            rocm = next(iter(rocm_cards.values()))
        total, used = card.get("vram_total_mb"), card.get("vram_used_mb")
        source = "assumed"
        if total is not None or (integrated and card.get("gtt_total_mb") is not None):
            source = "sysfs"
        if rocm:
            if total is None:
                total, used = rocm["total_mb"], rocm["used_mb"]
                source = "rocm-smi"
            elif used is None and total == rocm["total_mb"]:
                used = rocm["used_mb"]
        if system == "Windows" and total is None:
            row = match_adapter(windows_rows, gpu["name"])
            if row and row["total_mb"] >= MIN_MEASURED_VRAM_MB and row.get("used_mb") is not None:
                total, used, source = row["total_mb"], row["used_mb"], row.get("source", "windows-gpu-counters")
        free = max(0, total - (used or 0)) if total is not None else None
        measured_windows = system == "Windows" and source == "windows-gpu-counters"
        budget = (integrated_budget(card.get("gtt_total_mb")) if integrated and not measured_windows else
                  3500 if free is None else max(0, free - VRAM_MARGIN_MB))
        if vendor == "NVIDIA":
            budget = 3500  # no nvidia-smi measurements for this path
        result = {"vendor": vendor, "name": gpu["name"], "total_mb": total, "free_mb": free,
                  "driver": "", "backend": "vulkan", "budget_mb": budget, "integrated": integrated,
                  "rocm": bool(rocm), "vram_source": source}
        if source != "assumed":
            result["memory_source"] = source
        if card:
            result["drm_card"] = card["card"]
        results.append(result)
    if only in ("amd", "intel"):
        results = [gpu for gpu in results if gpu["vendor"].lower() == only]
    if results:
        best = max(results, key=lambda gpu: (
            not gpu["integrated"],
            0 if gpu["integrated"] else gpu["free_mb"] or 0,
            gpu["total_mb"] or 0,
        ))
        if best["vendor"] != "NVIDIA" and any(gpu["vendor"] == "NVIDIA" for gpu in results + vulkan):
            best["nvidia_present"] = True
        if only in ("amd", "intel"):
            best["forced"] = only
        return best
    if only != "auto":
        return _forced_unavailable(only)
    return {"vendor": "none", "name": "CPU only", "total_mb": None, "free_mb": None,
            "driver": "", "backend": "cpu", "budget_mb": CPU_BUDGET_MB}


def normalize_gpu_choice(value) -> str:
    value = (value or "auto").strip().lower()
    return value if value in GPU_CHOICES else "auto"


def fake_driver_version(environ=None):
    """Test hook: OPOS_GPU_LINK_FAKE_NVIDIA_DRIVER=551.61 makes detect_gpu behave as if that driver is installed.
    Only digits and dots are accepted; anything else is ignored. The real driver is never changed."""
    environ = os.environ if environ is None else environ
    value = (environ.get(FAKE_DRIVER_ENV) or "").strip()
    return value if re.fullmatch(r"\d{1,4}(\.\d{1,4}){0,2}", value) else None


def _detect_mac(runner, machine, hidden=False):
    """Apple Silicon (Metal), an AMD/Intel GPU in an Intel Mac (Metal), or the CPU."""
    mem = _run(["sysctl", "-n", "hw.memsize"], runner)
    total_mb = int(mem.strip()) // (1024 * 1024) if mem and mem.strip().isdigit() else 8192
    brand = (_run(["sysctl", "-n", "machdep.cpu.brand_string"], runner) or "Mac").strip()
    if machine in ("arm64", "aarch64"):
        # Metal's default working-set limit is ~2/3 (<=36 GB) to 3/4 of RAM;
        # keep headroom for macOS and the apps already running.
        budget = int(total_mb * (0.60 if total_mb <= 36864 else 0.70)) - 1024
        return {"vendor": "Apple", "name": brand or "Apple GPU", "total_mb": total_mb,
                "free_mb": None, "driver": "", "backend": "metal", "budget_mb": max(0, budget)}
    sp = _run(["system_profiler", "SPDisplaysDataType"], runner, timeout=20) or ""
    displays = re.split(r"^[ \t]*Chipset Model:[ \t]*", sp, flags=re.M)[1:]
    fallback = None
    for display in displays:
        name, _, details = display.partition("\n")
        name = name.strip()
        if hidden and NVIDIA_NAME.search(name):
            continue
        vram = re.search(r"^[ \t]*VRAM[^:\r\n]*:[ \t]*(\d+)[ \t]*(GB|MB)\b", details, re.M)
        if not vram:
            continue
        vram_mb = int(vram.group(1)) * (1024 if vram.group(2) == "GB" else 1)
        if "AMD" in name or "Radeon" in name:
            return {"vendor": "AMD", "name": name, "total_mb": vram_mb, "free_mb": None, "driver": "",
                    "backend": "metal", "budget_mb": max(0, vram_mb - 1500), "cpu": brand}
        if fallback is None:
            fallback = name, vram_mb
    if fallback is not None:
        name, vram_mb = fallback
        # An Intel iGPU (about 1.5 GB of shared memory) or an old NVIDIA card: no Metal path of ours has been
        # verified on them, and the VRAM budget would be ~0, so answer on the CPU like any computer without a GPU.
        return {"vendor": "Intel Mac GPU", "name": name, "total_mb": vram_mb, "free_mb": None, "driver": "",
                "backend": "cpu", "budget_mb": CPU_BUDGET_MB, "cpu": brand,
                "note": f"{name}: GPU Link has not verified this GPU on a Mac; using the CPU"}
    return {"vendor": "Intel Mac", "name": brand, "total_mb": total_mb, "free_mb": None,
            "driver": "", "backend": "cpu", "budget_mb": max(0, total_mb // 3)}


def _forced_unavailable(only):
    """A vendor was requested with --gpu but this computer has none: use the CPU rather than another GPU."""
    label = {"amd": "AMD", "intel": "Intel", "nvidia": "NVIDIA"}.get(only, only)
    return {"vendor": "none", "name": f"CPU only (no {label} GPU found)", "total_mb": None, "free_mb": None,
            "driver": "", "backend": "cpu", "budget_mb": 2000, "forced": only}




def detect_gpu(runner=subprocess.run, system=None, machine=None, which=shutil.which, only=None, environ=None,
               drm_root=None):
    """Return {vendor, name, total_mb, free_mb, driver, backend, budget_mb}.

    `only` (or OPOS_GPU_LINK_GPU / --gpu) restricts detection to one vendor: "amd" and "intel" ignore a
    present NVIDIA card (so the Vulkan path can be used and tested on a mixed PC), "nvidia" ignores the
    others, "cpu" uses no GPU. "auto" prefers NVIDIA, then Apple/AMD/Intel as before.

    --hide-nvidia (OPOS_GPU_LINK_HIDE_NVIDIA, or CUDA_VISIBLE_DEVICES="") is separate: it pretends there is no
    NVIDIA card at all (nvidia-smi, PCI, Vulkan driver) and works together with `only`."""
    system = system or platform.system()
    machine = (machine or platform.machine()).lower()
    environ = os.environ if environ is None else environ
    only = normalize_gpu_choice(only if only is not None else environ.get(GPU_ENV))
    hidden = hide_nvidia(environ)
    visibility = {"nvidia_hidden": True} if hidden else {}
    if only == "cpu":
        return {"vendor": "none", "name": "CPU only (forced)", "total_mb": None, "free_mb": None,
                "driver": "", "backend": "cpu", "budget_mb": CPU_BUDGET_MB, "forced": "cpu", **visibility}
    smi = which("nvidia-smi") if only in ("auto", "nvidia") and system != "Darwin" and not hidden else None
    if smi is None and system == "Windows" and only in ("auto", "nvidia") and not hidden:
        candidate = Path(environ.get("SystemRoot") or os.environ.get("SystemRoot", r"C:\Windows")) / "System32" / "nvidia-smi.exe"
        smi = str(candidate) if candidate.exists() else None
    if smi:
        out = _run([smi, "--query-gpu=name,memory.total,memory.free,driver_version",
                    "--format=csv,noheader,nounits"], runner)
        rows = [r for r in (out or "").splitlines() if r.count(",") >= 3]
        best = None
        for row in rows:
            name, total, free, driver = [f.strip() for f in row.split(",")[:4]]
            try:
                total_mb, free_mb = int(float(total)), int(float(free))
            except (ValueError, OverflowError):
                continue
            if best is None or free_mb > best["free_mb"]:
                best = {"vendor": "NVIDIA", "name": name, "total_mb": total_mb,
                        "free_mb": free_mb, "driver": driver, "backend": "cuda", "system": system}
        if best:
            fake = fake_driver_version(environ)
            if fake:
                best["driver_real"], best["driver"], best["driver_faked"] = best["driver"], fake, True
            best["cuda_variant"] = cuda_variant(system, best["driver"])
            if best["cuda_variant"] is None:
                best["backend"] = "vulkan"
            best["budget_mb"] = max(0, best["free_mb"] - VRAM_MARGIN_MB)
            if only == "nvidia":
                best["forced"] = "nvidia"
            return best
    if system == "Darwin" and only != "auto":
        # macOS has Apple GPUs (Metal) and, on old Intel Macs, an AMD card: only "amd" can match, via the branch below.
        result = _detect_mac(runner, machine, hidden) if only == "amd" else None
        if result and result["vendor"] == "AMD":
            result["forced"] = only
            return result
        return _forced_unavailable(only)
    if system == "Darwin":
        return _detect_mac(runner, machine, hidden) | visibility
    return detect_vulkan_gpu(system, runner, which, hidden, drm_root, environ, only) | visibility


# ------------------------------------------------ GPU memory (non-NVIDIA) ----

WINDOWS_GPU_MEMORY_SCRIPT = r"""
$ErrorActionPreference = 'SilentlyContinue'; $ProgressPreference = 'SilentlyContinue'
$used = @{}
foreach ($s in (Get-Counter '\GPU Adapter Memory(*)\Dedicated Usage').CounterSamples) {
  if ($s.InstanceName -match 'luid_0x([0-9a-f]+)_0x([0-9a-f]+)_phys') {
    $key = [string]([uint64]([Convert]::ToUInt64($matches[1], 16) * 4294967296 + [Convert]::ToUInt64($matches[2], 16)))
    $used[$key] = [math]::Round($s.CookedValue / 1MB)
  }
}
$rows = @()
foreach ($k in (Get-ChildItem 'HKLM:\SOFTWARE\Microsoft\DirectX')) {
  $p = Get-ItemProperty $k.PSPath
  if ($p.Description -and $p.AdapterLuid -ne $null) {
    $luid = [string]([uint64]$p.AdapterLuid)
    if ($used.ContainsKey($luid)) {
      $rows += [pscustomobject]@{ name = $p.Description; total_mb = [math]::Round($p.DedicatedVideoMemory / 1MB); used_mb = $used[$luid] }
    }
  }
}
ConvertTo-Json -Compress -InputObject @($rows)
"""


def windows_gpu_memory(runner=subprocess.run):
    """[{name, total_mb, used_mb}] for each display adapter, from Windows itself (works for AMD/Intel/NVIDIA).

    Dedicated size comes from the DirectX registry key (a real 64-bit value, unlike Win32_VideoController's
    4 GB cap) and live usage from the GPU Adapter Memory performance counters, joined on the adapter LUID."""
    out = _run(["powershell", "-NoProfile", "-Command", WINDOWS_GPU_MEMORY_SCRIPT], runner, timeout=30) or ""
    start = out.find("[")
    if start < 0:
        return []
    try:
        rows = json.loads(out[start:out.rindex("]") + 1])
    except ValueError:
        return []
    result = []
    for row in rows if isinstance(rows, list) else []:
        try:
            result.append({"name": str(row["name"]), "total_mb": int(row["total_mb"]),
                           "used_mb": int(row["used_mb"]), "source": "windows-gpu-counters"})
        except (KeyError, TypeError, ValueError):
            continue
    return result


def _name_key(name: str) -> str:
    return re.sub(r"[^a-z0-9]", "", re.sub(r"\((?:r|tm)\)", "", (name or "").lower()))


def match_adapter(rows, name):
    """The one row whose adapter name is `name` (ignoring case, punctuation and (R)/(TM)); None if there is no
    match or several (two identical cards cannot be told apart by name, so no measurement is better than a guess)."""
    key = _name_key(name)
    hits = [row for row in rows
            if key and _name_key(row.get("name")) and (key in _name_key(row["name"]) or _name_key(row["name"]) in key)]
    return hits[0] if len(hits) == 1 else None


def linux_amd_memory(drm_root="/sys/class/drm"):
    """Dedicated VRAM of the AMD GPU with the most memory (the discrete card, not an iGPU carve-out), from
    amdgpu's sysfs files, or None. lspci names are not mapped to sysfs cards, so the biggest card is assumed."""
    root = Path(drm_root)
    best = None
    try:
        cards = sorted(root.glob("card[0-9]*/device"))
    except OSError:
        return None
    for dev in cards:
        try:
            if (dev / "vendor").read_text().strip().lower() != "0x1002":
                continue
            total = int((dev / "mem_info_vram_total").read_text())
            used = int((dev / "mem_info_vram_used").read_text())
        except (OSError, ValueError):
            continue
        row = {"total_mb": total // (1024 * 1024), "used_mb": used // (1024 * 1024), "source": "amdgpu-sysfs"}
        if best is None or row["total_mb"] > best["total_mb"]:
            best = row
    return best


def vendor_memory(vendor, name, runner=subprocess.run, system=None):
    """Measured {total_mb, used_mb} for a non-NVIDIA GPU, or None when this OS cannot say."""
    system = system or platform.system()
    if system == "Windows":
        return match_adapter(windows_gpu_memory(runner), name)
    if system == "Linux" and vendor == "AMD":
        return linux_amd_memory()
    return None


def vram_used_mb(gpu, runner=subprocess.run):
    """Dedicated VRAM currently in use on the chosen GPU (MiB), or None if it cannot be measured here."""
    if gpu.get("vendor") == "NVIDIA":
        return nvidia_total_used_mb(runner)
    if gpu.get("backend") == "vulkan":
        if platform.system() == "Linux" and gpu.get("vendor") == "AMD":
            used = gpu_memory_used_mb(gpu, runner)  # the exact DRM card detect_gpu chose, GTT included for an iGPU
            if used is not None or gpu.get("drm_card"):
                return used
        memory = vendor_memory(gpu.get("vendor"), gpu.get("name"), runner)
        return memory["used_mb"] if memory else None
    return None


CUDA_12_4_MIN_DRIVER = 550
LINUX_CUDA_12_8_MIN_DRIVER = 570


def cuda_variant(system: str, driver: str):
    """Pick the llama.cpp CUDA build the driver can run, or None for Vulkan."""
    try:
        major = int(driver.split(".")[0])
    except (ValueError, IndexError):
        return None
    if system == "Linux":
        return "ubuntu-cuda-12.8-x64" if major >= LINUX_CUDA_12_8_MIN_DRIVER else None
    if system == "Windows":
        if major >= 580:
            return "win-cuda-13.5-x64"
        return "win-cuda-12.4-x64" if major >= CUDA_12_4_MIN_DRIVER else None
    return None


# ----------------------------------------------------- existing servers ----

def port_owner_name(port: int, runner=subprocess.run, system=None) -> str:
    """Return only the *process name* listening on a loopback port (never argv)."""
    system = system or platform.system()
    if system == "Windows":
        out = _run(["powershell", "-NoProfile", "-Command",
                    f"$c=Get-NetTCPConnection -State Listen -LocalPort {int(port)} -ErrorAction SilentlyContinue|"
                    "Select-Object -First 1; if($c){(Get-Process -Id $c.OwningProcess).ProcessName}"], runner)
        return (out or "").strip()
    out = _run(["lsof", "-nP", f"-iTCP:{int(port)}", "-sTCP:LISTEN", "-Fc"], runner)
    for line in (out or "").splitlines():
        if line.startswith("c"):
            return line[1:].strip()
    return ""


def looks_like_lmstudio(name: str) -> bool:
    low = name.lower().replace(" ", "")
    return "lmstudio" in low or low in ("lms", "lm-studio") or low.startswith("lmstudio")


def find_existing_servers(strict_ports=False, runner=subprocess.run, discover=None, owner=None):
    """Probe loopback candidates; protected ports only if clearly LM Studio."""
    discover = discover or gpu_link_discover.discover
    owner = owner or (lambda port: port_owner_name(port, runner))
    urls = [f"http://127.0.0.1:{port}" for port in CANDIDATE_PORTS]
    allow_protected = False
    if not strict_ports and looks_like_lmstudio(owner(LMSTUDIO_DEFAULT_PORT)):
        urls.insert(0, f"http://127.0.0.1:{LMSTUDIO_DEFAULT_PORT}")
        allow_protected = True
    found = discover(tuple(urls), allow_protected)
    return [b for b in found if b.get("kind") != "Ollama"]


def estimate_params_b(name: str):
    match = re.search(r"(\d+(?:\.\d+)?)\s*[bB](?![a-z])", name.replace("_", "-"))
    if not match:
        return None
    try:
        value = float(match.group(1))
    except ValueError:
        return None
    return value if 0.1 <= value <= 1000 else None


def is_coder(name: str) -> bool:
    return bool(CODER.search(name))


def choose_server_model(backend, budget_mb):
    """Pick a chat model from an existing server's list, preferring a fit and chat over coder."""
    models = [m for m in backend.get("models", []) if not SKIP_GGUF.search(m)]
    chat = [m for m in models if not is_coder(m)]
    models = chat or models
    if not models:
        return None
    sized = []
    for model in models:
        params = estimate_params_b(model)
        need = int(params * 620 + 1200) if params else None  # ~Q4 + cache
        sized.append((model, params, need))
    fits = [s for s in sized if s[2] is not None and s[2] <= budget_mb]
    if fits:
        return max(fits, key=lambda s: s[1])[0]
    unknown = [s for s in sized if s[2] is None]
    return (unknown or sorted(sized, key=lambda s: s[1] or 0))[0][0]


# -------------------------------------------------------------- models ----

def model_dirs(home=None, here=None):
    home = Path(home or Path.home())
    here = Path(here or data_dir())
    dirs = [here / "models", home / ".lmstudio" / "models",
            home / ".cache" / "lm-studio" / "models", home / ".cache" / "llama.cpp",
            home / "models", home / "Models"]
    if not FROZEN:
        dirs.insert(1, HERE.parent / "models")
    extra = os.environ.get("OPOS_GPU_LINK_MODELS_DIR")
    if extra:
        dirs.insert(0, Path(extra))
    local = os.environ.get("LOCALAPPDATA")
    if local:
        dirs.append(Path(local) / "llama.cpp")
    return dirs


def maker_of(name: str) -> str:
    low = name.lower()
    for key, maker in MAKERS:
        if key in low:
            return maker
    return "Local"


_LFM2_DISPLAY = re.compile(
    r"(?<![a-z0-9])lfm2(?:[-_ ](\d+(?:[._]\d+)?[bm]))?(?![a-z0-9]|\.\d)", re.I)


def serving_model_name(name: str) -> str:
    """The serving model of a fallback label; the rule and its cases are in docs/fallback-labels.tsv."""
    return name.strip().partition(" (fallback for ")[0]


def display_model_label(name: str) -> str:
    """Use the show names for known files; leave every other model alone."""
    name = name.strip()
    candidate, separator, failed = name.partition(" (fallback for ")
    if separator:
        shown = display_model_label(candidate)
        if not failed.endswith(")"):
            return shown
        return f"{shown} (fallback for {display_model_label(failed[:-1])})"
    if re.search(r"(?i)(?<![a-z0-9])nemotron[-_. ]*3[._ ]5[-_. ]*bolt(?![a-z0-9])", candidate):
        return "Nemotron 3.5 Bolt"
    lfm = _LFM2_DISPLAY.search(candidate)
    if lfm:
        size = lfm.group(1)
        if size:
            return f"LFM2 {size.replace('_', '.').upper()} (baseline)"
        return "LFM2 (baseline)"
    if re.search(r"(?i)(?<![a-z0-9])qwen[-_. ]*3[._ ]5[-_. ]*2b(?![a-z0-9])", candidate):
        return "Qwen3.5-2B"
    if re.search(r"(?i)(?<![a-z0-9])granite[-_. ]*4[._ ]1[-_. ]*3b(?![a-z0-9])", candidate):
        return "Granite 4.1 3B"
    return name


def _fallback_label_part(label: str) -> str:
    if len(label) <= 23:
        return label
    prefix = label[:20]
    if not label[20].isspace():
        prefix = prefix.rpartition(" ")[0] or prefix
    return prefix.rstrip() + "..."


def display_maker(name: str, maker: str) -> str:
    """Show the agreed maker without changing model selection metadata."""
    primary = serving_model_name(name)
    shown = display_model_label(primary)
    if shown == "Nemotron 3.5 Bolt":
        return "NVIDIA"
    if _LFM2_DISPLAY.search(primary):
        return "Liquid AI"
    if shown == "Qwen3.5-2B":
        return "Qwen (Alibaba)"
    if shown == "Granite 4.1 3B":
        return "IBM"
    if maker == "Qwen" or maker == "Qwen (Alibaba)":
        return "Qwen (Alibaba)"
    if maker == "IBM" or "granite" in primary.lower():
        return "IBM"
    return maker


def served_model_label(*parts) -> str | None:
    """Return a lead_label that satisfies proto.valid_model_label, or None.

    Existing-server ids and raw file names can include non-ASCII or control
    characters. The status worker rejects those with ToolError, so sanitize
    here and skip unusable values instead of crashing the companion loop.
    """
    for part in parts:
        if not isinstance(part, str):
            continue
        cleaned = "".join(ch if " " <= ch <= "~" else " " for ch in part)
        cleaned = re.sub(r"\s+", " ", cleaned).strip()[:64]
        if cleaned:
            return display_model_label(cleaned)[:64].rstrip()
    return None


def label_of(name: str) -> str:
    stem = re.sub(r"(?i)\.gguf$", "", name)
    stem = re.sub(r"(?i)[-_.](q\d\w*|f16|bf16|ud|gguf)\b", "", stem)
    stem = re.sub(r"[^A-Za-z0-9. -]", " ", stem.replace("_", " "))
    return display_model_label(re.sub(r"\s+", " ", stem).strip()[:40] or "Local model")


def scan_local_ggufs(dirs, max_depth=5):
    found, seen = [], set()
    for root in dirs:
        root = Path(root)
        if not root.is_dir():
            continue
        base_depth = len(root.parts)
        for dirpath, dirnames, filenames in os.walk(root, followlinks=True):
            if len(Path(dirpath).parts) - base_depth >= max_depth:
                dirnames[:] = []
            for name in filenames:
                if not name.lower().endswith(".gguf") or SKIP_GGUF.search(name):
                    continue
                path = Path(dirpath) / name
                try:
                    real = path.resolve()
                    size = real.stat().st_size
                except OSError:
                    continue
                if real in seen or size < 200 * 1024 * 1024:
                    continue
                seen.add(real)
                found.append({"path": str(path), "size_mb": size // (1024 * 1024), "name": name,
                              "label": label_of(name), "maker": maker_of(name)})
    return found


# ------------------------------------------------- RX 580 / old Mac profile ----
# Measured on a Mac Pro 5,1 (Intel Mac, RX 580 8 GB, MoltenVK, macOS Monterey): Vulkan with default settings
# returns blank or junk text for Gemma 3 / Qwen3 / any Q4-Q6 K-quant, and junk with flash attention on "auto".
# What does answer correctly on that GPU: Q8_0 files of Qwen2.5 and Llama 3.2 with flash attention OFF
# (about 3x the CPU speed). So on such a Mac we only choose those and add "-fa off".
PROFILE_RX580 = "rx580-old-mac"
RX580_GPU = re.compile(r"\bRX\s*(?:4[4-9]0|5[4-9]0)\b", re.I)  # Polaris: RX 460-490, 540-590
RX580_LOCAL_OK = re.compile(r"(?=.*(?:qwen2\.?5|llama[-_ ]?3\.[12]))(?=.*q8_0)", re.I)


def gpu_profile(gpu, system=None, machine=None, environ=None):
    """Name of the quirk profile for this GPU, or None. OPOS_GPU_LINK_PROFILE=rx580 forces it, =none disables."""
    environ = os.environ if environ is None else environ
    forced = (environ.get("OPOS_GPU_LINK_PROFILE") or "").strip().lower()
    if forced in ("none", "off", "0"):
        return None
    if forced in ("rx580", PROFILE_RX580):
        return PROFILE_RX580
    system = system or platform.system()
    machine = (machine or platform.machine()).lower()
    if (system == "Darwin" and machine in ("x86_64", "amd64") and gpu.get("vendor") == "AMD"
            and RX580_GPU.search(gpu.get("name") or "")):
        return PROFILE_RX580
    return None


def profile_catalog(profile, role):
    if profile == PROFILE_RX580:
        return tuple(catalog_entry(r) for r in pins.RX580_MODELS if r["role"] == role)
    return None


def profile_local_ok(profile, local):
    """Local files the profile trusts (others are known to give blank/junk text on that GPU)."""
    if profile == PROFILE_RX580:
        return [m for m in local if RX580_LOCAL_OK.search(m["name"])]
    return list(local)


def moltenvk_env(env, system=None, home=None, binary=None):
    """Point the Vulkan loader at MoltenVK when the caller has not set up Vulkan themselves; without it
    llama.cpp lists no GPU and silently uses the CPU. The MoltenVK that ships next to our own no-AVX build
    (<runtime>/share/vulkan/icd.d, see ensure_noavx_vulkan) wins over the LunarG SDK in ~/VulkanSDK/macOS."""
    system = system or platform.system()
    if system != "Darwin" or env.get("VK_ICD_FILENAMES") or env.get("VK_DRIVER_FILES"):
        return env
    roots = []
    if binary is not None:
        roots.append(Path(binary).resolve().parent.parent)
    roots.append(Path(home or Path.home()) / "VulkanSDK" / "macOS")
    for root in roots:
        icd = root / "share" / "vulkan" / "icd.d" / "MoltenVK_icd.json"
        if icd.is_file():
            env = dict(env)
            env["VK_ICD_FILENAMES"] = env["VK_DRIVER_FILES"] = str(icd)
            lib = str(root / "lib")
            env["DYLD_LIBRARY_PATH"] = lib + (os.pathsep + env["DYLD_LIBRARY_PATH"] if env.get("DYLD_LIBRARY_PATH") else "")
            return env
    return env


def need_mb(size_mb: int, ctx: int = CTX) -> int:
    """Weights + KV cache (scales with model size) + compute buffers, conservatively."""
    return int(size_mb * 1.15 + 800 + ctx * size_mb / 40000)


def catalog_entry(row):
    return dict(row, size_mb=row["size"] // (1024 * 1024), name=row["file"])


def pick_model(budget_mb: int, local, catalog=None, prefer=None, max_mb=None):
    """Pick the main model. Returns ("local", entry) or ("download", catalog entry).

    Chat/instruct models come first: coder-tuned files are only used when you
    name them with --model-path, or when nothing else exists at all.
    """
    catalog = tuple(catalog) if catalog is not None else tuple(
        catalog_entry(r) for r in pins.MODELS if r["role"] == "main")
    every_local = list(local)
    if prefer:
        preferred_path = os.path.normcase(os.path.abspath(prefer))
        for entry in every_local:
            if os.path.normcase(os.path.abspath(entry["path"])) == preferred_path:
                return "local", entry
        preferred_name = prefer.lower()
        for entry in every_local:
            if preferred_name in entry["name"].lower():
                return "local", entry
    chat_local = [m for m in every_local if not is_coder(m["name"])]
    local = chat_local
    if max_mb:
        local = [m for m in local if m["size_mb"] <= max_mb]
        catalog = tuple(c for c in catalog if c["size_mb"] <= max_mb) or catalog[-1:]
    fits = [m for m in local if need_mb(m["size_mb"]) <= budget_mb]
    best_catalog = next((c for c in catalog if need_mb(c["size_mb"]) <= budget_mb), None)
    if fits:
        best_local = max(fits, key=lambda m: m["size_mb"])
        # Prefer a local file unless the catalog one is much bigger (better demo).
        if best_catalog is None or best_local["size_mb"] >= best_catalog["size_mb"] * 0.5:
            return "local", best_local
    if best_catalog is not None:
        return "download", best_catalog
    if chat_local:
        # Nothing fits. Take the smallest thing we can get, not just the smallest local file: a 1.7 GB local
        # model on a card with 1.8 GB free spills out of VRAM, while the 0.8 GB catalog model fits.
        smallest_local = min(chat_local, key=lambda m: m["size_mb"])
        if not catalog or smallest_local["size_mb"] <= catalog[-1]["size_mb"] * 1.25:
            return "local", smallest_local
        return "download", catalog[-1]
    if every_local and not catalog:
        return "local", min(every_local, key=lambda m: m["size_mb"])
    return "download", catalog[-1]


def pick_extras(budget_left_mb: int, main, local, catalog=None, limit=MAX_EXTRAS):
    """Choose up to `limit` smaller extra lanes (the demo's g1/g2).

    Each extra is a chat model no bigger than ~the main one, from a maker not yet
    used, that still fits in the memory left. Local files first, else the catalog.

    Largest-first packing can waste a lane: on a 16 GB card that already has
    ~6.2 GB in use, Qwen3-4B fits as the only extra, while Qwen3-1.7B + LFM2-1.2B
    would fill both extra panes. Prefer more lanes, then more local files, then
    larger total weights.
    """
    catalog = tuple(catalog) if catalog is not None else tuple(
        catalog_entry(r) for r in pins.MODELS if r["role"] == "extra")
    main_maker = main.get("maker") or maker_of(main.get("name", ""))
    main_path = main.get("path")
    cands = [dict(m, choice="local") for m in local
             if not is_coder(m["name"]) and m.get("path") != main_path]
    cands += [dict(c, choice="download") for c in catalog]
    cands = [c for c in cands if c["size_mb"] <= main["size_mb"] * 1.1]
    cands.sort(key=lambda c: (c["choice"] != "local", -c["size_mb"]))  # no download if a local file will do

    def _maker(cand):
        return cand.get("maker") or maker_of(cand["name"])

    feasible = []

    def rec(start, chosen, makers, need_sum):
        if chosen:
            feasible.append(list(chosen))
        if len(chosen) >= limit:
            return
        for i in range(start, len(cands)):
            cand = cands[i]
            maker = _maker(cand)
            if maker in makers:
                continue
            extra_need = need_mb(cand["size_mb"])
            if need_sum + extra_need > budget_left_mb:
                continue
            chosen.append(cand)
            makers.add(maker)
            rec(i + 1, chosen, makers, need_sum + extra_need)
            chosen.pop()
            makers.remove(maker)

    rec(0, [], {main_maker}, 0)
    if not feasible:
        return []

    def score(combo):
        return (len(combo),
                sum(1 for c in combo if c.get("choice") == "local"),
                sum(c["size_mb"] for c in combo))

    best = max(feasible, key=score)
    return sorted(best, key=lambda c: (c["choice"] != "local", -c["size_mb"]))


def _sidecar(path: Path) -> Path:
    return path.with_name(path.name + ".verified")


def _model_copy_marker(path: Path) -> Path:
    return path.with_name(path.name + ".opos-copy")


def _model_copy_receipt(path: Path, digest: str) -> str:
    stat = path.stat()
    return f"{digest} {stat.st_dev} {stat.st_ino} {stat.st_size} {stat.st_mtime_ns}\n"


def model_cache_is_inside_data_dir(data_dir: Path, models_dir: Path) -> bool:
    """True when models_dir is a real subdirectory of the companion data directory."""
    try:
        data_dir, models_dir = Path(data_dir), Path(models_dir)
        cache, home = models_dir.resolve(), data_dir.resolve()
    except (OSError, RuntimeError):
        return False
    return not models_dir.is_symlink() and cache != home and cache.is_relative_to(home)


def remove_model_copies(data_dir: Path, models_dir: Path) -> int:
    """Remove only marked downloads in the companion's own model cache."""
    data_dir, models_dir = Path(data_dir), Path(models_dir)
    if not model_cache_is_inside_data_dir(data_dir, models_dir):
        raise ValueError("Model cache must be inside the companion data directory")
    cache = models_dir.resolve()
    if not cache.exists():
        return 0
    removed = 0
    for marker in cache.glob("*.gguf.opos-copy"):
        model = marker.with_name(marker.name[:-len(".opos-copy")])
        if (marker.is_symlink() or not marker.is_file() or model.is_symlink()
                or not model.is_file()):
            continue
        try:
            if marker.stat().st_size > 256:
                continue
            receipt = marker.read_text(encoding="ascii")
        except (OSError, UnicodeError):
            continue
        try:
            digest = receipt.split(" ", 1)[0]
            if (not re.fullmatch(r"[0-9a-f]{64}", digest)
                    or receipt != _model_copy_receipt(model, digest)
                    or sha256_file(model) != digest):
                continue
            model.unlink()
            removed += 1
            marker.unlink()
            sidecar = _sidecar(model)
            if sidecar.is_file() and not sidecar.is_symlink():
                sidecar.unlink()
        except OSError as error:
            copy_word = "copy" if removed == 1 else "copies"
            raise RuntimeError(
                f"Removed {removed} model {copy_word} from {cache}; cleanup could not be completed"
            ) from error
    return removed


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
        if not side.is_symlink() and side.read_text(encoding="utf-8") == token:
            return True
    except (OSError, UnicodeError):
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


def download(url: str, dest: Path, label: str, sha256: str, size=None, mark_model_copy=False) -> Path:
    """Fetch url to dest and refuse anything that does not match the pinned SHA-256.

    A file already at dest that matches the pin is used even offline: that is how the files
    copied from the phone's OPOS-GPU-Link folder (or a --prefetch) are picked up.
    One process at a time per destination: two writers would share "<name>.part"."""
    if not sha256 or not re.fullmatch(r"[0-9a-f]{64}", sha256):
        raise RuntimeError(f"{label}: refusing an unpinned download")
    if dest.exists() and verified_file(dest, sha256):
        return dest
    if is_offline():
        raise RuntimeError(f"{label}: downloads are disabled (--offline)")
    with _runtime_install_lock(dest.with_name(f".{dest.name}.lock"),
                               f"Waiting for another download of {label} to finish."):
        return _fetch_pinned(url, dest, label, sha256, size, mark_model_copy)


def _fetch_pinned(url: str, dest: Path, label: str, sha256: str, size, mark_model_copy) -> Path:
    if dest.exists() and verified_file(dest, sha256):
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.unlink(missing_ok=True)
    part = dest.with_name(dest.name + ".part")
    say(f"Downloading {label} (one time) ...")
    request = urllib.request.Request(url, headers={"User-Agent": "opos-gpu-link"})
    h = hashlib.sha256()
    with urllib.request.urlopen(request, timeout=60) as response, part.open("wb") as out:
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
                say(f"  {label}: " + (f"{100 * done // total}%" if total else f"{done >> 20} MB"))
    if h.hexdigest() != sha256:
        part.unlink(missing_ok=True)
        raise RuntimeError(f"{label}: SHA-256 mismatch, download discarded (not used)")
    part.replace(dest)
    verified_file(dest, sha256)
    if mark_model_copy:
        marker = _model_copy_marker(dest)
        pending = None
        try:
            with tempfile.NamedTemporaryFile("w", dir=dest.parent, prefix=".opos-copy-",
                                             delete=False, encoding="ascii", newline="\n") as pending:
                pending.write(_model_copy_receipt(dest, sha256))
            Path(pending.name).replace(marker)
        finally:
            if pending is not None:
                Path(pending.name).unlink(missing_ok=True)
    return dest


def ensure_model(choice, entry, models_dir: Path, allow_download=True):
    if choice == "local":
        return Path(entry["path"]), entry.get("label") or entry["name"]
    if not allow_download:
        raise RuntimeError("No local model fits and downloads are disabled (--no-download)")
    url = f"https://huggingface.co/{entry['repo']}/resolve/main/{entry['file']}"
    return download(url, models_dir / entry["file"], entry["label"], entry["sha256"],
                    entry["size"], mark_model_copy=True), entry["label"]


# ------------------------------------------------------------- runtime ----

def llama_asset(system: str, machine: str, gpu) -> tuple[str, str | None]:
    """Return (llama asset suffix, cudart asset name template or None)."""
    machine = machine.lower()
    arm = machine in ("arm64", "aarch64")
    if system == "Darwin":
        return ("macos-arm64.tar.gz" if arm else "macos-x64.tar.gz"), None
    if system == "Linux":
        if gpu["backend"] == "cuda" and not arm:
            variant = gpu.get("cuda_variant") or "ubuntu-cuda-12.8-x64"
            return f"{variant}.tar.gz", f"cudart-llama-{{tag}}-bin-{variant}.tar.gz"
        if gpu["backend"] == "vulkan":
            return ("ubuntu-vulkan-arm64.tar.gz" if arm else "ubuntu-vulkan-x64.tar.gz"), None
        return ("ubuntu-arm64.tar.gz" if arm else "ubuntu-x64.tar.gz"), None
    if system == "Windows":
        if gpu["backend"] == "cuda":
            variant = gpu.get("cuda_variant") or "win-cuda-12.4-x64"
            return f"{variant}.zip", f"cudart-llama-bin-{variant}.zip"
        if gpu["backend"] == "vulkan":
            return "win-vulkan-x64.zip", None
        return ("win-cpu-arm64.zip" if arm else "win-cpu-x64.zip"), None
    raise RuntimeError(f"Unsupported OS {system}")


def llama_archive_names(system: str, machine: str, gpu) -> list[str]:
    """Pinned llama.cpp (and cudart, when needed) archive names for this OS/GPU."""
    suffix, cudart = llama_asset(system, machine, gpu)
    names = [f"llama-{LLAMA_TAG}-bin-{suffix}"]
    if cudart:
        names.append(cudart.format(tag=LLAMA_TAG))
    return names


def official_bundle_llama_gpus(system: str, machine: str):
    """GPU plans whose llama.cpp archives the one-file app carries for a fresh offline start.

    Darwin already embeds a runtime (Metal on arm64; no-AVX Vulkan on x86_64). Windows and
    Linux one-file builds were adb-only, so a fresh --offline start failed with
    "llama-server not found". Both CUDA and Vulkan are packed so the running machine can
    pick. Windows CUDA 12.4 is not packed (it would nearly double the bundle); those
    drivers can use the bundled Vulkan offline, or download 12.4 when online.
    """
    machine = machine.lower()
    if system == "Windows" and machine in ("amd64", "x86_64"):
        return ({"backend": "vulkan"},
                {"backend": "cuda", "cuda_variant": "win-cuda-13.5-x64"})
    if system == "Linux" and machine in ("x86_64", "amd64"):
        return ({"backend": "vulkan"},
                {"backend": "cuda", "cuda_variant": "ubuntu-cuda-12.8-x64"})
    return ()


def official_bundle_llama_archives(system: str, machine: str) -> list[str]:
    names, seen = [], set()
    for gpu in official_bundle_llama_gpus(system, machine):
        for name in llama_archive_names(system, machine, gpu):
            if name not in seen:
                seen.add(name)
                names.append(name)
    return names


def bundled_llama_archive(name: str, resources=None) -> Path | None:
    root = Path(resources) if resources is not None else RESOURCES
    path = root / "bundled" / "llama-archives" / name
    return path if path.is_file() else None


def bundled_llama_archive_facts(resources=None) -> list[dict]:
    root = Path(resources) if resources is not None else RESOURCES
    folder = root / "bundled" / "llama-archives"
    if not folder.is_dir():
        return []
    rows = []
    for path in sorted(folder.iterdir()):
        if not path.is_file():
            continue
        pin = pins.LLAMA.get(path.name)
        digest = sha256_file(path)
        rows.append({"name": path.name, "present": True,
                     "sha256_ok": bool(pin) and digest == pin["sha256"],
                     "size": path.stat().st_size})
    return rows


def _exe(name, system=None):
    """Suffix .exe when the *target* OS is Windows, including tests run on another OS."""
    windows = (system == "Windows") if system is not None else (os.name == "nt")
    return name + (".exe" if windows else "")


def _llama_server_names(system=None):
    """Filenames find_llama_server should accept. Windows prefers .exe but also a
    suffix-less file (hand-placed trees and tests run on another OS)."""
    if (system or platform.system()) == "Windows":
        return ("llama-server.exe", "llama-server")
    return ("llama-server",)


def ensure_exec(path: Path) -> None:
    """Bundled files may lose their execute bit when unpacked; restore it."""
    if os.name != "nt":
        try:
            if path.is_dir():
                for f in path.rglob("*"):
                    if f.is_file() and not f.is_symlink() and (f.name.startswith("llama") or f.name == "adb"):
                        f.chmod(f.stat().st_mode | 0o755)
            elif path.is_file():
                path.chmod(path.stat().st_mode | 0o755)
        except OSError:
            pass


_RUNTIME_DIR = re.compile(r"^llama-b\d+-(.+)$")  # folders this launcher downloads: llama-<tag>-<variant>


def _runtime_variant(runtime_dir: Path, binary: Path):
    """The variant folder name (e.g. "win-vulkan-x64") a downloaded runtime lives in, else None."""
    try:
        first = binary.relative_to(runtime_dir).parts[0]
    except (ValueError, IndexError):
        return None
    match = _RUNTIME_DIR.match(first)
    return match.group(1) if match else None


def _rejected_noavx_cache(runtime_dir: Path, binary: Path) -> bool:
    """True when binary is in the managed no-AVX folder and that folder fails its pin.

    That folder is not llama-<tag>-<variant>, so the manual fallback would accept it. Folders are compared
    as files, because a link or another letter case can name the same one.
    """
    pin = pins.NOAVX_VULKAN_MACOS_X64
    cache = Path(runtime_dir) / pin["dir"] if pin else None
    if cache is None or not cache.is_dir():
        return False
    parents = {*Path(binary).absolute().parents, *Path(binary).resolve().parents}
    if not any(parent.is_dir() and parent.samefile(cache) for parent in parents):
        return False
    return not noavx_tree_ok(cache, pin)


def _llama_binaries(root: Path, system, *, skip_staging=False):
    hits = []
    for name in _llama_server_names(system):
        for path in root.rglob(name):
            if skip_staging and path.relative_to(root).parts[0].startswith(".unpack-"):
                continue
            if path.is_file():
                hits.append(path)
    return sorted(hits)


def _has_cuda_libraries(root: Path, variant):
    if variant and variant.startswith("win-cuda-"):
        major = variant.removeprefix("win-cuda-").split(".")[0]
        names = (f"cudart64_{major}.dll", f"cublas64_{major}.dll", f"cublasLt64_{major}.dll")
    elif variant and variant.startswith("ubuntu-cuda-"):
        major = variant.removeprefix("ubuntu-cuda-").split(".")[0]
        names = (f"libcudart.so.{major}", f"libcublas.so.{major}", f"libcublasLt.so.{major}")
    else:
        return True
    return all(any(path.is_file() for path in root.rglob(name)) for name in names)


def find_llama_server(runtime_dir: Path, which=None, gpu=None, system=None, machine=None):
    """Locate llama-server. With `gpu`, only a runtime built for that GPU's variant counts: a cached Vulkan
    build must not be used for a CUDA plan (it ran on both GPUs and ignored the CUDA choice), nor the reverse.
    Ignore staging folders and CUDA cache entries missing required libraries.
    A runtime placed in the folder by hand (not a llama-<tag>-<variant> folder) is still accepted."""
    system = system or platform.system()
    env = os.environ.get("OPOS_LLAMA_SERVER")
    if env and Path(env).is_file():
        return Path(env)
    if runtime_dir.is_dir():
        hits = []
        for binary in _llama_binaries(runtime_dir, system, skip_staging=True):
            if _rejected_noavx_cache(runtime_dir, binary):
                continue
            root = runtime_dir / binary.relative_to(runtime_dir).parts[0]
            if _has_cuda_libraries(root, _runtime_variant(runtime_dir, binary)):
                hits.append(binary)
        if gpu is not None:
            try:
                suffix = llama_asset(system or platform.system(), machine or platform.machine(), gpu)[0]
            except RuntimeError:
                suffix = None
            wanted = re.sub(r"[.](tar[.]gz|zip)$", "", suffix) if suffix else None
            mine = [h for h in hits if wanted and _runtime_variant(runtime_dir, h) == wanted]
            hits = mine or [h for h in hits if _runtime_variant(runtime_dir, h) is None]
        if hits:
            return hits[-1]
    bundled = RESOURCES / "bundled" / "llama"
    if bundled.is_dir():
        hits = _llama_binaries(bundled, system)
        if hits:
            ensure_exec(bundled)
            return hits[-1]
    path = (shutil.which if which is None else which)("llama-server")
    if not path:
        return None
    found = Path(path)
    return None if _rejected_noavx_cache(runtime_dir, found) else found


def library_dirs(binary: Path, extra_roots=()):
    """Every directory next to/under the runtime that holds shared libraries."""
    dirs = []
    roots = [binary.parent, binary.parent.parent, *extra_roots]
    for root in roots:
        root = Path(root)
        if not root.is_dir():
            continue
        for candidate in [root, *[p for p in root.iterdir() if p.is_dir()]]:
            if candidate.name.startswith(".unpack-"):
                continue
            try:
                names = os.listdir(candidate)
            except OSError:
                continue
            if any(n.endswith((".so", ".dylib", ".dll")) or ".so." in n for n in names):
                if candidate not in dirs:
                    dirs.append(candidate)
    return dirs


def runtime_env(binary: Path, system=None, base_env=None):
    """llama-server's CUDA libs are not found by default -> silent CPU fallback.

    Put the runtime directory and any cudart directory on the loader path.
    """
    system = system or platform.system()
    env = dict(base_env if base_env is not None else os.environ)
    env.pop(KEY_ENV, None)  # the key goes to the server only through a private file
    dirs = [str(d) for d in library_dirs(binary)]
    key = {"Linux": "LD_LIBRARY_PATH", "Windows": "PATH"}.get(system, "DYLD_LIBRARY_PATH")
    if dirs:
        env[key] = os.pathsep.join(dirs + ([env[key]] if env.get(key) else []))
    return env


def no_avx_mac_without_profile(gpu, system=None, machine=None, environ=None, avx=None) -> bool:
    """An Intel Mac whose CPU lacks AVX and whose GPU has no profile (and no OPOS_LLAMA_SERVER override)."""
    system = system or platform.system()
    machine = (machine or platform.machine()).lower()
    environ = os.environ if environ is None else environ
    if (system != "Darwin" or machine not in ("x86_64", "amd64") or environ.get("OPOS_LLAMA_SERVER")
            or gpu.get("profile")):
        return False
    return not (cpu_has_avx() if avx is None else avx)


def wants_noavx_vulkan(gpu, system=None, machine=None, environ=None) -> bool:
    """An Intel Mac with the RX 580 profile, or any Intel Mac without AVX (CPU lane): the official macOS x64
    llama.cpp has no Vulkan and needs AVX, so both use GPU Link's own no-AVX build."""
    system = system or platform.system()
    machine = (machine or platform.machine()).lower()
    environ = os.environ if environ is None else environ
    if environ.get("OPOS_LLAMA_SERVER"):
        return False
    return (system == "Darwin" and machine in ("x86_64", "amd64")
            and (gpu.get("profile") == PROFILE_RX580 or bool(gpu.get("noavx_cpu"))))


def bundled_noavx_archive(pin=None):
    pin = pin or pins.NOAVX_VULKAN_MACOS_X64
    if not pin:
        return None
    path = RESOURCES / "bundled" / pin["name"]
    return path if path.is_file() else None


def noavx_tree_ok(root: Path, pin, unpacked=False) -> bool:
    """Every file of the pinned artifact is present with the pinned SHA-256.

    A freshly unpacked archive may hold nothing else, except the MANIFEST.json that pack_noavx_vulkan.py adds
    after it builds the pinned list. An installed folder may also hold the user's own files.
    """
    for rel, digest in pin["files"].items():
        path = root / rel
        if not path.is_file() or path.is_symlink() or sha256_file(path) != digest:
            return False
    if not unpacked:
        return True
    found = {path.relative_to(root).as_posix() for path in root.rglob("*") if path.is_symlink() or not path.is_dir()}
    return found <= {*pin["files"], "MANIFEST.json"}


def ensure_noavx_vulkan(runtime_dir: Path, allow_download=True, pin=None, archive=None):
    """Return the llama-server of GPU Link's own no-AVX Vulkan/MoltenVK build, unpacking it on first use.

    Source of the .tar.gz: the copy packed into this bundle, else the pinned mirror URL (if any).
    The archive must match its pinned SHA-256 before anything is unpacked, and each unpacked file is checked
    against the pinned list, every run. Returns None when this program carries no such artifact (run from
    source); raises RuntimeError when an artifact is there but fails a check (it is never used)."""
    pin = pin or pins.NOAVX_VULKAN_MACOS_X64
    if not pin:
        return None
    target = runtime_dir / pin["dir"]
    binary = target / "bin" / "llama-server"
    if binary.is_file() and noavx_tree_ok(target, pin):
        ensure_exec(target)
        return binary
    archive = archive if archive is not None and Path(archive).is_file() else bundled_noavx_archive(pin)
    cleanup = False
    if archive is None:
        if not (pin.get("url") and allow_download):
            return None
        archive = download(pin["url"], runtime_dir / pin["name"], pin["name"], pin["sha256"], pin.get("size"))
        cleanup = True
    if sha256_file(archive) != pin["sha256"]:
        raise RuntimeError(f"{pin['name']}: SHA-256 mismatch, not unpacked (not used)")
    runtime_dir.mkdir(parents=True, exist_ok=True)
    staging = Path(tempfile.mkdtemp(prefix=".unpack-", dir=runtime_dir))
    try:
        extract(archive, staging)
        unpacked = staging / pin["dir"]
        if not noavx_tree_ok(unpacked, pin, unpacked=True):
            raise RuntimeError(f"{pin['name']}: unpacked files do not match the pinned list (not used)")
        shutil.rmtree(target, ignore_errors=True)
        unpacked.replace(target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
        if cleanup:
            archive.unlink(missing_ok=True)
            _sidecar(archive).unlink(missing_ok=True)
    for path in target.rglob("*"):
        if path.is_file() and not path.is_symlink():
            path.chmod(path.stat().st_mode | (0o755 if path.parent.name == "bin" else 0o644))
    if platform.system() == "Darwin":
        subprocess.run(["xattr", "-dr", "com.apple.quarantine", str(target)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
    return binary


def ensure_bundled_llama_archives(runtime_dir: Path, gpu, system=None, machine=None):
    """Unpack the matching bundled llama.cpp archives into runtime_dir. Return llama-server or None.

    None means this program does not carry a complete archive set for this GPU (run from source,
    or a CUDA 12.4 Windows driver). Raises RuntimeError if an archive fails its checksum
    or the extracted runtime lacks llama-server or required CUDA libraries.
    """
    system = system or platform.system()
    machine = machine or platform.machine()
    try:
        names = llama_archive_names(system, machine, gpu)
        suffix = llama_asset(system, machine, gpu)[0]
    except RuntimeError:
        return None
    archives = []
    for name in names:
        archive = bundled_llama_archive(name)
        pin = pins.LLAMA.get(name)
        if archive is None or not pin:
            return None
        if sha256_file(archive) != pin["sha256"]:
            raise RuntimeError(f"{name}: SHA-256 mismatch, not unpacked (not used)")
        archives.append(archive)
    found = find_llama_server(runtime_dir, which=lambda _: None, gpu=gpu, system=system, machine=machine)
    if found is not None:
        return found
    variant = re.sub(r"[.](tar[.]gz|zip)$", "", suffix)
    target = runtime_dir / f"llama-{LLAMA_TAG}-{variant}"
    return _install_llama_runtime(target, variant, system, lambda: iter(archives), bundled=True)


@contextmanager
def _runtime_install_lock(path: Path, waiting_message="Waiting for another llama.cpp install to finish."):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a+b") as lock:
        if os.name == "nt":
            import msvcrt

            waiting = False
            while True:
                try:
                    msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
                    break
                except OSError as exc:
                    if exc.errno != errno.EACCES:
                        raise
                    if not waiting:
                        say(waiting_message)
                        waiting = True
                    time.sleep(0.1)
            try:
                yield
            finally:
                msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
        else:
            import fcntl

            try:
                fcntl.flock(lock.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                say(waiting_message)
                fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
            yield


def _install_llama_runtime(target: Path, variant, system, archives, *, bundled=False):
    with _runtime_install_lock(target.with_name(f".llama-{variant}.lock")):
        staging = target.with_name(f".unpack-{target.name}")
        if staging.exists():
            shutil.rmtree(staging)
        binaries = _llama_binaries(target, system)
        if binaries and _has_cuda_libraries(target, variant):
            return binaries[-1]
        used_archives = []
        source = "bundled llama.cpp" if bundled else "llama.cpp download"
        try:
            for archive in archives():
                extract(archive, staging)
                used_archives.append(archive)
            binaries = _llama_binaries(staging, system)
            if not binaries:
                raise RuntimeError(f"{source} did not contain llama-server")
            if not _has_cuda_libraries(staging, variant):
                raise RuntimeError(f"{source} did not contain the required CUDA libraries")
            if bundled:
                ensure_exec(staging)
            if target.exists():
                shutil.rmtree(target)
            staging.replace(target)
        finally:
            shutil.rmtree(staging, ignore_errors=True)
        if not bundled:
            for archive in used_archives:
                archive.unlink(missing_ok=True)
                _sidecar(archive).unlink(missing_ok=True)
        return target / binaries[-1].relative_to(staging)


def ensure_llama_server(runtime_dir: Path, gpu, system=None, machine=None, allow_download=True):
    system = system or platform.system()
    machine = machine or platform.machine()
    if wants_noavx_vulkan(gpu, system, machine):
        binary = ensure_noavx_vulkan(runtime_dir, allow_download)
        if binary is not None:
            return binary
    binary = find_llama_server(runtime_dir, gpu=gpu, system=system, machine=machine)
    if binary is not None:
        return binary
    bundled = ensure_bundled_llama_archives(runtime_dir, gpu, system, machine)
    if bundled is not None:
        return bundled
    names = llama_archive_names(system, machine, gpu)
    # Archives already beside the runtime (copied from the phone's OPOS-GPU-Link folder) need no download;
    # download() checks each one against its pin.
    staged = all((runtime_dir / name).is_file() for name in names)
    if not allow_download and not staged:
        raise RuntimeError("llama-server not found and downloads are disabled")
    suffix = llama_asset(system, machine, gpu)[0]
    variant = re.sub(r"[.](tar[.]gz|zip)$", "", suffix)
    target = runtime_dir / f"llama-{LLAMA_TAG}-{variant}"

    def archives():
        for name in names:
            pin = pins.LLAMA.get(name)
            if not pin:
                raise RuntimeError(f"{name}: no pinned checksum for this platform; use OPOS_LLAMA_SERVER")
            dest = runtime_dir / name
            if not allow_download:
                if not (dest.is_file() and verified_file(dest, pin["sha256"])):
                    raise RuntimeError(f"{name}: SHA-256 mismatch and downloads are disabled")
                yield dest
                continue
            yield download(GITHUB_RELEASE.format(tag=LLAMA_TAG, name=name), dest, name,
                           pin["sha256"], pin["size"])

    return _install_llama_runtime(target, variant, system, archives)


def extract(archive: Path, target: Path) -> None:
    target.mkdir(parents=True, exist_ok=True)
    root = target.resolve()
    if archive.name.endswith(".zip"):
        with zipfile.ZipFile(archive) as z:
            infos = z.infolist()
            for info in infos:
                name = Path(info.filename)
                if (name.is_absolute() or PureWindowsPath(info.filename).drive
                        or ".." in name.parts or ".." in PureWindowsPath(info.filename).parts):
                    raise RuntimeError("unsafe path in archive")
                dest = (target / name).resolve()
                if root not in dest.parents and dest != root:
                    raise RuntimeError("unsafe path in archive")
            dir_modes = []
            for info in infos:
                extracted = Path(z.extract(info, target))
                mode = (info.external_attr >> 16) & 0o777
                if mode:
                    if info.is_dir():
                        dir_modes.append((extracted, mode))
                    else:
                        os.chmod(extracted, mode)
            for path, mode in sorted(dir_modes, key=lambda item: len(item[0].parts), reverse=True):
                os.chmod(path, mode)
    else:
        with tarfile.open(archive) as t:
            def inside_root(path: Path) -> bool:
                return path == root or root in path.parents

            links = {}
            link_targets = []

            def checked_path(path: Path, *, follow_last=True) -> Path:
                """Resolve on-disk and earlier archive links without leaving the target."""
                try:
                    pending = list(path.relative_to(root).parts)
                except ValueError as error:
                    raise RuntimeError("unsafe path in archive") from error
                current = root
                symlink_hops = 0
                while pending:
                    part = pending.pop(0)
                    if part == "..":
                        current = current.parent
                    elif part != ".":
                        next_path = current / part
                        if not pending and not follow_last:
                            # A new link can replace an existing one, but never follow it outside.
                            if not inside_root(next_path.resolve()):
                                raise RuntimeError("unsafe path in archive")
                            current = next_path
                        elif next_path in links:
                            symlink_hops += 1
                            if symlink_hops > 40:
                                raise RuntimeError("unsafe link in archive")
                            pending = list(Path(links[next_path]).parts) + pending
                            current = next_path.parent
                        else:
                            current = next_path.resolve()
                    if not inside_root(current):
                        raise RuntimeError("unsafe path in archive")
                return current

            for member in t.getmembers():
                name = Path(member.name)
                if name.is_absolute() or PureWindowsPath(member.name).drive:
                    raise RuntimeError("unsafe path in archive")
                dest = checked_path(root / name, follow_last=not member.issym())
                if member.issym():
                    link = Path(member.linkname)
                    base = dest.parent
                    if not member.linkname or link.is_absolute() or PureWindowsPath(member.linkname).drive:
                        raise RuntimeError("unsafe link in archive")
                    links[dest] = member.linkname
                    link_targets.append(base / link)
                    checked_path(base / link)
                elif member.islnk() or not (member.isfile() or member.isdir()):
                    raise RuntimeError("unsafe member in archive")
            # A later link must not turn an earlier link's target into an escape.
            for path in link_targets:
                checked_path(path)
            try:
                t.extractall(target, filter="tar")
            except TypeError:
                t.extractall(target)
    if os.name != "nt":
        for path in target.rglob("*"):
            if path.is_file() and (path.name.startswith(("llama", "adb", "fastboot"))
                                   and "." not in path.name):
                path.chmod(path.stat().st_mode | 0o755)
        if platform.system() == "Darwin":
            subprocess.run(["xattr", "-dr", "com.apple.quarantine", str(target)],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)


def probe_binary(binary: Path, env, runner=subprocess.run):
    """Run `llama-server --version`. Returns (ok, detail); detail names why it cannot run."""
    try:
        result = runner([str(binary), "--version"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                        timeout=60, check=False, env=env)
    except (OSError, subprocess.TimeoutExpired) as error:
        return False, f"could not run: {type(error).__name__}"
    text = result.stdout.decode("utf-8", "replace")
    if result.returncode == 0:
        lines = text.strip().splitlines()
        return True, lines[-1] if lines else ""
    if result.returncode in (-4, 132, 3221225501):
        return False, "illegal instruction (this CPU lacks instructions the build needs, e.g. AVX)"
    loader = next((l.strip() for l in text.splitlines()
                   if re.search(r"Symbol not found|Library not loaded|cannot open shared object|"
                                r"version `GLIBC|DLL was not found|entry point", l)), "")
    if loader:
        return False, "the system libraries are too old or missing: " + loader[:160]
    return False, f"crashed with code {result.returncode}"


def list_devices(binary: Path, env, runner=subprocess.run):
    """Devices llama.cpp can actually use with this env (CUDA0, MTL0, Vulkan0...)."""
    out = _run([str(binary), "--list-devices"], runner, timeout=60, env=env) or ""
    return [line.strip() for line in out.splitlines()
            if re.match(r"\s*(CUDA|MTL|Metal|Vulkan|ROCm|HIP|SYCL)\d*\s*:", line)]


def pick_vulkan_device(devices, gpu):
    """The `VulkanN` id of the chosen GPU when several Vulkan devices exist (e.g. an AMD and an NVIDIA card).

    Without it llama.cpp uses Vulkan0, which may be the card we did not choose. Returns None when there is
    one device, when the backend is not Vulkan, or when no device name matches (the caller then warns)."""
    if gpu.get("backend") != "vulkan":
        return None
    vulkan = []
    for line in devices or []:
        m = re.match(r"\s*(Vulkan\d+)\s*:\s*(.*?)\s*(?:\(\d+ MiB.*)?$", line)
        if m:
            vulkan.append((m.group(1), m.group(2)))
    if len(vulkan) < 2:
        return None
    wanted = _name_key(gpu.get("name"))
    hits = [dev for dev, name in vulkan if wanted and (wanted in _name_key(name) or _name_key(name) in wanted)]
    if len(hits) == 1:
        return hits[0]
    vendor_words = {"AMD": ("amd", "radeon"), "NVIDIA": ("nvidia", "geforce"), "Intel": ("intel", "arc")}.get(
        gpu.get("vendor"), ())
    hits = [dev for dev, name in vulkan if any(w in name.lower() for w in vendor_words)]
    return hits[0] if len(hits) == 1 else None


def classify_devices(lines, hide=False):
    return [line for line in lines
            if not SOFTWARE_GPU.search(line)
            and not re.match(r"\s*\w+\d*\s*:\s*CPU\s*(?:\(.*\))?\s*$", line, re.I)  # a bare "CPU" device, not "...Processor"
            and not (hide and (NVIDIA_NAME.search(line) or CUDA_DEVICE.match(line)))]


def hide_nvidia_env(env, *, system=None, icd_dirs=None):
    """Mask CUDA and restrict the Linux Vulkan loader to non-NVIDIA ICDs."""
    env = dict(env, CUDA_VISIBLE_DEVICES="")
    if (system or platform.system()) != "Linux":
        return env
    if icd_dirs is None:
        icd_dirs = (Path("/etc/vulkan/icd.d"), Path("/usr/share/vulkan/icd.d"),
                    Path("/usr/local/share/vulkan/icd.d"), Path.home() / ".local/share/vulkan/icd.d")
    manifests = []
    for directory in icd_dirs:
        try:
            files = sorted(Path(directory).glob("*.json"))
        except OSError:
            continue
        for path in files:
            if NVIDIA_ICD.search(path.name):
                continue
            try:
                library = json.loads(path.read_text())["ICD"]["library_path"]
            except (OSError, ValueError, KeyError, TypeError):
                continue
            if isinstance(library, str) and library and not NVIDIA_ICD.search(library):
                manifests.append(str(path.absolute()))
    drivers = os.pathsep.join(dict.fromkeys(manifests)) or "/nonexistent/opos-no-nvidia-icd.json"
    env["VK_DRIVER_FILES"] = env["VK_ICD_FILENAMES"] = drivers
    if "GGML_VK_VISIBLE_DEVICES" in env:
        env["GGML_VK_VISIBLE_DEVICES"] = "0"  # indices now refer to the filtered driver set
    return env


def port_free(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        if os.name != "nt":  # allow reuse of our own just-stopped server's port (TIME_WAIT)
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("127.0.0.1", port))
        except OSError:
            return False
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", port)) != 0


def choose_port(start=DEFAULT_LAUNCH_PORT, span=LAUNCH_PORT_SPAN, free=port_free, taken=()):
    if start < 1 or span < 1 or start + span - 1 > 65535:
        raise ValueError("Model port search must stay between 1 and 65535")
    for port in range(start, start + span):
        if port not in LAUNCH_FORBIDDEN and port not in taken and free(port):
            return port
    raise RuntimeError(f"No free port in {start}-{start + span - 1}")


class LaunchedServer:
    def __init__(self, process, port, log_path, alias=ALIAS):
        self.process, self.port, self.log_path, self.alias = process, port, log_path, alias

    @property
    def base_url(self):
        return f"http://127.0.0.1:{self.port}"

    def stop(self, quiet=False):
        if self.process.poll() is None:
            try:
                if os.name == "nt":
                    self.process.terminate()
                else:
                    self.process.send_signal(signal.SIGTERM)
                self.process.wait(15)
            except ProcessLookupError:
                pass  # The owned child exited between poll and signal.
            except subprocess.TimeoutExpired:
                try:
                    self.process.kill()
                    self.process.wait(5)
                except ProcessLookupError:
                    pass
        if not quiet:
            say("Model server stopped.")


def new_key() -> str:
    return secrets.token_urlsafe(32)


def write_key_file(key: str, directory: Path | None = None) -> Path:
    """A private file for llama-server's --api-key-file (mode 0600 in a 0700 folder)."""
    base = Path(tempfile.mkdtemp(prefix="opos-gl-", dir=directory))
    path = base / "k"
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(key + "\n")
    return path


def server_command(binary, model_path, port, key_file, alias, backend, ctx=CTX, profile=None, device=None,
                   generation_overrides=None, environ=None):
    return LLAMACPP.command(binary, model_path, port, key_file, alias, backend, ctx, profile, device,
                            generation_overrides, environ)


JOB_GROUP_ENV = "OPOS_GPU_LINK_JOB_GROUP"


def server_session_options(environ=None) -> dict:
    """POSIX Popen options for an owned llama-server. Normally it gets its own session so a
    terminal Ctrl-C reaches only the companion, which then stops it cleanly. Under the login
    agent (OPOS_GPU_LINK_JOB_GROUP=1) it stays in the launchd job's process group, so even a
    crash or SIGKILL of the companion lets launchd stop the server instead of orphaning it."""
    environ = os.environ if environ is None else environ
    if environ.get(JOB_GROUP_ENV) == "1":
        return {}
    return {"start_new_session": True}


def launch_llama_server(binary, model_path, port, env, log_dir: Path, backend, key_file, alias=ALIAS, ctx=CTX,
                        profile=None, device=None):
    return LLAMACPP.start(binary, model_path, port, env, log_dir, backend, key_file, alias, ctx, profile, device)


def wait_healthy(server: LaunchedServer, timeout=240, cancelled=lambda: False):
    return LLAMACPP.ready(server, timeout, cancelled)


OFFLOAD = re.compile(r"offloaded (\d+)/(\d+) layers to GPU")
GPU_BUFFER = re.compile(r"(CUDA\d|MTL\d|Metal|Vulkan\d|ROCm\d)\S*\s+model buffer size\s*=\s*([\d.]+) MiB")


def parse_offload_log(text: str):
    layers = None
    match = OFFLOAD.search(text)
    if match:
        layers = (int(match.group(1)), int(match.group(2)))
    buffers = [(m.group(1), float(m.group(2))) for m in GPU_BUFFER.finditer(text)]
    return {"layers": layers, "gpu_buffers_mib": buffers,
            "cpu_fallback_hint": ("no usable GPU found" in text.lower()
                                  or "ggml_cuda_init: failed" in text.lower()
                                  or "cuda error" in text.lower())}


def nvidia_pid_memory(pid: int, runner=subprocess.run):
    out = _run(["nvidia-smi", "--query-compute-apps=pid,used_memory",
                "--format=csv,noheader,nounits"], runner) or ""
    for line in out.splitlines():
        parts = [p.strip() for p in line.split(",")]
        if len(parts) == 2 and parts[0] == str(pid):
            try:
                return int(parts[1])
            except ValueError:
                return None
    # Windows (WDDM) lists processes without per-process VRAM, or not at all: that is "unknown", not "zero".
    return 0 if out and platform.system() != "Windows" else None


def nvidia_total_used_mb(runner=subprocess.run):
    """Total VRAM in use on the best NVIDIA GPU (MiB), or None. Used where per-process VRAM is not reported."""
    out = _run(["nvidia-smi", "--query-gpu=memory.used", "--format=csv,noheader,nounits"], runner) or ""
    values = []
    for line in out.splitlines():
        try:
            values.append(int(float(line.strip())))
        except ValueError:
            pass
    return max(values) if values else None


def gpu_memory_used_mb(gpu, runner=subprocess.run, *, drm_root=None):
    """Read used VRAM, including GTT for an integrated AMD GPU, when reported."""
    if gpu["vendor"] == "NVIDIA":
        return nvidia_total_used_mb(runner)
    if gpu["vendor"] != "AMD" or (drm_root is None and platform.system() != "Linux"):
        return None
    cards = [card for card in read_drm_cards(DRM_ROOT if drm_root is None else drm_root)
             if card["vendor"] == "AMD"]
    name = gpu.get("drm_card")
    card = next((card for card in cards if card["card"] == name), None) if name else (
        cards[0] if len(cards) == 1 else None)
    if card is None:
        return None
    values = [card["vram_used_mb"]]
    if gpu.get("integrated"):
        values.append(card["gtt_used_mb"])
    measured = [value for value in values if value is not None]
    return sum(measured) if measured else None


def verify_gpu(server: LaunchedServer, gpu, runner=subprocess.run, devices=None, used_before=None):
    """Decide from evidence whether the model is on the GPU.

    "offloaded N/N layers" alone is NOT proof: llama.cpp prints it even when no
    GPU backend loaded (seen on the RTX 5080 without LD_LIBRARY_PATH). Require a
    GPU model buffer in the log, or VRAM held by this server's PID.
    """
    try:
        text = server.log_path.read_text("utf-8", "replace")
    except OSError:
        text = ""
    info = parse_offload_log(text)
    evidence = []
    if info["layers"]:
        evidence.append("offloaded {}/{} layers (not proof by itself)".format(*info["layers"]))
    gpu_buffer = any(m > 0 for _, m in info["gpu_buffers_mib"])
    if info["gpu_buffers_mib"]:
        evidence.append(", ".join(f"{d} model buffer {m:.0f} MiB" for d, m in info["gpu_buffers_mib"]))
    else:
        evidence.append("no GPU model buffer in the log")
    on_gpu = gpu_buffer
    if gpu["vendor"] == "NVIDIA" and gpu.get("backend") != "cpu":
        used = nvidia_pid_memory(server.process.pid, runner)
        if used is not None:
            evidence.append(f"nvidia-smi: {used} MiB for this server")
            on_gpu = used > 256  # VRAM held by this very process is direct proof either way
        elif used_before is not None:
            now = nvidia_total_used_mb(runner)
            if now is not None:
                rise = now - used_before
                evidence.append(f"nvidia-smi: total VRAM rose {rise} MiB after loading (per-process VRAM not reported)")
                on_gpu = rise > 256
    elif gpu.get("backend") == "vulkan" and used_before is not None:
        now = vram_used_mb(gpu, runner)
        if now is not None:
            rise = now - used_before
            evidence.append(f"dedicated VRAM on {gpu.get('name')} rose {rise} MiB after loading")
            buffers = sum(m for _, m in info["gpu_buffers_mib"])
            # a Vulkan buffer in the log AND real VRAM on the chosen card; a tiny model needs a smaller rise
            on_gpu = on_gpu and rise > max(32, min(256, buffers / 2))
    if devices is not None and not devices:
        evidence.append("llama.cpp listed no GPU devices")
        on_gpu = False
    if info["cpu_fallback_hint"]:
        evidence.append("log reports GPU init failure")
        on_gpu = False
    return on_gpu, evidence


# ------------------------------------------------------------------ adb ----

def adb_candidates(home=None, which=shutil.which):
    home = Path(home or Path.home())
    exe = _exe("adb")
    paths = []
    found = which("adb")
    if found:
        paths.append(Path(found))
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(var):
            paths.append(Path(os.environ[var]) / "platform-tools" / exe)
    paths += [data_dir() / "runtime" / "platform-tools" / exe,
              home / "Library" / "Android" / "sdk" / "platform-tools" / exe,
              home / "Android" / "Sdk" / "platform-tools" / exe,
              Path("/opt/homebrew/bin/adb"), Path("/usr/local/bin/adb"), Path("/usr/bin/adb")]
    if os.environ.get("LOCALAPPDATA"):
        paths.append(Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk" / "platform-tools" / exe)
    # Last resort before downloading: the adb packed inside the bundle. It is
    # after the system adb on purpose, so a different adb version never
    # restarts an adb server the user already has running.
    paths.append(RESOURCES / "bundled" / "adb" / exe)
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
    return text == Path(text).name and not text.startswith(".")


def resolve_adb_path(selected):
    """Resolve an adb name or path. Bare names use PATH only, never the cwd.

    Explicit relative paths such as ./adb are returned as absolute paths so
    later subprocess calls do not treat them as a bare PATH command.
    """
    text = str(selected)
    if is_bare_command(text):
        found = shutil.which(text)
        if not found:
            return None
        try:
            return Path(found).resolve()
        except OSError:
            return Path(found)
    path = Path(text)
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
    platform_name = system or sys.platform
    if platform_name in ("win32", "Windows"):
        return _running_adb_server_from_netstat(runner=runner)
    return _running_adb_server_from_lsof(runner=runner)


def _running_adb_server_from_lsof(runner=subprocess.run, port: int = 5037):
    try:
        listen = runner(
            ["lsof", "-nP", f"-iTCP:{int(port)}", "-sTCP:LISTEN", "-Fpn"],
            capture_output=True, timeout=5, check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        return None
    if listen.returncode != 0:
        return None
    owners = set()
    pid = None
    for line in _decode_stdout(listen).splitlines():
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
            capture_output=True, timeout=5, check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        return None
    if binary.returncode != 0:
        return None
    for line in _decode_stdout(binary).splitlines():
        if not line.startswith("n"):
            continue
        found = _usable_adb_binary(Path(line[1:]))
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
            capture_output=True, timeout=5, check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        return None
    if result.returncode != 0:
        return None
    found = []
    for line in _decode_stdout(result).splitlines():
        if "|" not in line:
            continue
        address, raw = line.split("|", 1)
        if address not in ("127.0.0.1", "::1"):
            return None
        path = _usable_adb_binary(Path(raw.strip()))
        if path is None:
            return None
        found.append(path)
    unique = {os.path.normcase(str(path)) for path in found}
    if len(unique) != 1:
        return None
    return found[0]


def _same_adb(left: Path, right: Path) -> bool:
    try:
        first, second = left.resolve(), right.resolve()
    except OSError:
        first, second = left, right
    return os.path.normcase(str(first)) == os.path.normcase(str(second))


def prefer_running_adb_server(selected: Path, runner=subprocess.run, announce=None, system=None):
    """If an adb server is already running, use its executable so forwards pass the owner check."""
    server = running_adb_server_executable(runner=runner, system=system)
    chosen = resolve_adb_path(selected)
    if server is None:
        return chosen if chosen is not None else Path(str(selected))
    try:
        live = Path(server).resolve()
    except OSError:
        return chosen if chosen is not None else Path(str(selected))
    if chosen is not None and _same_adb(chosen, live):
        return live
    msg = "Using USB tools already running on this computer."
    if announce is not None:
        announce(msg)
    else:
        say(msg)
    return live


def _adb_missing_error(explicit=None) -> RuntimeError:
    if explicit and not is_bare_command(explicit):
        where = "at %s" % explicit
    else:
        where = "on PATH"
    return RuntimeError("adb not found %s. Install Google's Android SDK "
                        "Platform-Tools (https://developer.android.com/tools/releases/platform-tools), "
                        "put adb on PATH or pass --adb PATH, or run once with --prefetch" % where)


def ensure_adb(runtime_dir: Path, explicit=None, allow_download=True, system=None, runner=subprocess.run):
    if explicit:
        chosen = resolve_adb_path(explicit)
        if chosen is None:
            # Bare names may still adopt a live server. An explicit missing path
            # is a typo and must not be silently replaced.
            if is_bare_command(explicit):
                live = running_adb_server_executable(runner=runner, system=system)
                if live is not None:
                    say("Using USB tools already running on this computer.")
                    return live
            raise _adb_missing_error(explicit)
        selected = prefer_running_adb_server(explicit, runner=runner, system=system)
        if selected.is_file():
            return selected
        raise _adb_missing_error(explicit)
    for path in adb_candidates():
        if path.is_file():
            if RESOURCES in path.parents:
                ensure_exec(path)
            return prefer_running_adb_server(path, runner=runner, system=system)
    live = running_adb_server_executable(runner=runner, system=system)
    if live is not None:
        say("Using USB tools already running on this computer.")
        return live
    if not allow_download:
        raise RuntimeError("adb not found and downloads are disabled. Install Google's Android SDK "
                           "Platform-Tools (https://developer.android.com/tools/releases/platform-tools), "
                           "put adb on PATH or pass --adb PATH, or run once with --prefetch")
    system = system or platform.system()
    os_name = {"Darwin": "darwin", "Linux": "linux", "Windows": "windows"}[system]
    pin = pins.PLATFORM_TOOLS[os_name]
    archive = download(pin["url"], runtime_dir / f"platform-tools-{os_name}.zip",
                       "Android platform-tools (adb)", pin["sha256"], pin["size"])
    extract(archive, runtime_dir)
    archive.unlink(missing_ok=True)
    _sidecar(archive).unlink(missing_ok=True)
    adb = runtime_dir / "platform-tools" / _exe("adb")
    if not adb.is_file():
        raise RuntimeError("platform-tools download did not contain adb")
    return prefer_running_adb_server(adb, runner=runner, system=system)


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
    out = _run([str(adb), "devices", "-l"], runner, timeout=10)
    if out is None:
        return "usb unavailable", None
    usb = []
    for line in out.splitlines()[1:]:
        fields = line.split()
        if len(fields) < 2:
            continue
        serial = fields[0]
        if serial.startswith("emulator-") or re.search(r":\d+$", serial) or "._tcp" in serial:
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
    start = time.monotonic()
    _run([str(adb), "start-server"], runner, timeout=20)
    while True:
        state, serial = phone_state(adb, runner)
        if state == "device":
            say("Phone connected over USB.")
            return serial
        if state != last:
            say(PHONE_TEXT[state])
            last = state
        if timeout is not None and time.monotonic() - start > timeout:
            return None
        sleep(2)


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
        done = (runner or subprocess.run)([MAC_PROFILER, "-json", "SPHardwareDataType"], capture_output=True,
                                          text=True, stdin=subprocess.DEVNULL, timeout=5, check=False)
        if done.returncode == 0:
            items = json.loads(done.stdout or "{}").get("SPHardwareDataType") or []
            if isinstance(items, list) and items and isinstance(items[0], dict) and isinstance(items[0].get("machine_name"), str):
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
    name = re.sub(r"(?i)nvidia|geforce|apple|\(r\)|\(tm\)|corporation", "", gpu.get("name") or "")
    name = _wire_words(name)
    if (system or platform.system()) == "Darwin":
        model = _wire_words(mac_model_name() if model_name is None else model_name)
        noun = "MacBook" if model.lower().startswith("macbook") else "Mac"
        for label in (f"{name} {model}" if model else "", f"{name} {noun}", model, noun):
            label = label.strip()
            if WIRE_LABEL.fullmatch(label):
                return label
    label = (name + " PC").strip() if name else "GPU PC"
    label = label[:24].strip(" -")
    return label if WIRE_LABEL.fullmatch(label) else "GPU PC"


def ready_lines(gpu_name, lanes, noun):
    """Show what loaded and what the person must do before the link is ready."""
    names = ", ".join(lane["label"] for lane in lanes)
    return [f"{noun} hardware: {gpu_name}.",
            f"Computer {'models' if len(lanes) != 1 else 'model'}: {names}." if names else "No computer model selected.",
            "If a pairing code appears, compare it on both screens and tap Allow on the phone.",
            "Wait until GPU Link says it is ready before asking.",
            "Unplug to pause. Replug while GPU Link is running to reconnect.",
            "Press Ctrl-C to stop."]


def protected_flags(chat_url: str):
    """The r23 companion only accepts a protected port with an explicit opt-in."""
    _, _, port, _ = gpu_link_discover.probe_origin(chat_url.split("/v1")[0])
    if port in gpu_link_discover.PROTECTED_PORTS:
        return ["--probe-url", chat_url, "--allow-protected-port"]
    return []


def scan_roots(args):
    """Directories choose_models scans for local GGUFs, first one wins on duplicates.

    --models-dir is a first-class root (choose_models used to ignore it). An existing
    --model-path file contributes its parent. model_dirs() still adds data_dir/models,
    ~/.lmstudio/models, ~/.cache/lm-studio/models, ~/.cache/llama.cpp, ~/models,
    ~/Models, $OPOS_GPU_LINK_MODELS_DIR, and %LOCALAPPDATA%/llama.cpp.
    """
    roots = []
    models_dir = getattr(args, "models_dir", None)
    if models_dir:
        roots.append(Path(models_dir))
    model_path = getattr(args, "model_path", None)
    if model_path:
        path = Path(model_path)
        if path.is_file():
            roots.append(path.parent)
        elif path.is_dir():
            roots.append(path)
    roots.extend(model_dirs(here=getattr(args, "data_dir", None)))
    seen, out = set(), []
    for root in roots:
        try:
            key = str(Path(root).resolve())
        except OSError:
            key = str(Path(root))
        if key not in seen:
            seen.add(key)
            out.append(Path(root))
    return out


def _offline_choice(args):
    """True when --offline (or $OPOS_GPU_LINK_OFFLINE) is on. --no-download alone is not enough:
    start_runtime still records a catalog choice and then refuses the fetch."""
    return bool(getattr(args, "offline", False) or is_offline())


def choose_models(args, gpu, profile):
    if getattr(args, "extra_model_path", None):
        paths = [Path(value).expanduser().resolve() for value in (args.model_path, args.extra_model_path)]
        if paths[0] == paths[1]:
            raise ValueError("The two pinned GGUF models must be distinct.")
        lanes = []
        for path in paths:
            if not path.is_file() or path.suffix.lower() != ".gguf":
                raise ValueError(f"Pinned GGUF not found: {path}")
            size_mb = path.stat().st_size // (1024 * 1024)
            lanes.append({"choice": "local", "path": str(path), "name": path.name,
                          "label": label_of(path.name), "maker": maker_of(path.name),
                          "size_mb": size_mb, "need_mb": need_mb(size_mb)})
        lanes[0]["local_found"] = len(lanes)
        return lanes[0], lanes[1:]

    local = scan_local_ggufs(scan_roots(args))
    if profile and not args.model_path:
        local = profile_local_ok(profile, local)  # --model-path still lets you pick anything
    max_mb = None if args.budget_mb is not None else DEMO_MAX_MB
    catalog = profile_catalog(profile, "main")
    offline = _offline_choice(args)
    if offline and local:
        catalog = ()
    choice, entry = pick_model(gpu["budget_mb"], local, catalog=catalog,
                               prefer=args.model_path, max_mb=max_mb)
    keep = ("path", "name", "size_mb", "label", "file", "maker", "repo", "size", "sha256")
    model = {"choice": choice, **{k: entry[k] for k in entry if k in keep},
             "maker": entry.get("maker") or maker_of(entry.get("name", "")),
             "need_mb": need_mb(entry["size_mb"]), "local_found": len(local)}
    extras = []
    if gpu["backend"] != "cpu" and not args.no_extras:
        left = gpu["budget_mb"] - need_mb(entry["size_mb"])
        extra_catalog = () if offline else profile_catalog(profile, "extra")
        for extra in pick_extras(left, model, local, catalog=extra_catalog, limit=args.extras):
            extras.append({k: extra[k] for k in extra if k in keep + ("choice",)} |
                          {"need_mb": need_mb(extra["size_mb"])})
    return model, extras


def gpu_note(gpu):
    notes = []
    if gpu.get("nvidia_hidden"):
        notes.append("NVIDIA hidden (--hide-nvidia or environment)")
    elif gpu["vendor"] == "NVIDIA" and gpu["backend"] == "vulkan":
        try:
            driver_major = int(gpu.get("driver", "").split(".", 1)[0])
        except (AttributeError, ValueError):
            driver_major = None
        if driver_major is not None:
            if driver_major < CUDA_12_4_MIN_DRIVER:
                notes.append("NVIDIA driver older than CUDA 12.4; using Vulkan")
            elif gpu.get("system") == "Linux" and driver_major < LINUX_CUDA_12_8_MIN_DRIVER:
                notes.append("NVIDIA driver too old for the Linux CUDA 12.8 build; using Vulkan")
    elif gpu["backend"] == "vulkan" and gpu["vendor"] != "NVIDIA" and not gpu.get("nvidia_present"):
        notes.append("No NVIDIA GPU detected, using Vulkan")
    elif gpu["vendor"] == "none":
        notes.append("No usable GPU detected, using the CPU")
    if gpu.get("integrated"):
        notes.append("integrated GPU shares system memory, small model chosen")
    return "; ".join(notes)


def plan(args, runner=subprocess.run):
    """Detect everything without loading a model. Returns a dict (also --detect-only)."""
    if getattr(args, "backend", LLAMACPP.name) == MLX.name:
        model_path = Path(args.mlx_model).expanduser().resolve()
        if not model_path.is_dir():
            raise ValueError("--mlx-model must name a local model directory")
        python = shutil.which(os.path.expanduser(args.mlx_python))
        if not python:
            raise ValueError("--mlx-python must name an executable Python interpreter")
        gpu = detect_gpu(runner)
        gpu["backend"] = MLX.name
        return {"gpu": gpu, "existing": [],
                "runtime": {"type": MLX.name, "binary": os.path.abspath(python), "download": False},
                "model": {"path": str(model_path), "label": served_model_label(model_path.name) or "MLX model"},
                "extras": []}
    gpu = detect_gpu(runner, only=getattr(args, "gpu", None))
    if args.budget_mb is not None:
        gpu["budget_mb"] = args.budget_mb
    gpu["note"] = gpu_note(gpu)
    profile = gpu_profile(gpu)
    if profile:
        gpu["profile"] = profile
    elif no_avx_mac_without_profile(gpu):
        # e.g. a Mac Pro 5,1 with another GPU: the official llama.cpp cannot start there, and the GPU is unverified.
        # Use the bundled no-AVX build on the CPU with a small model rather than a download that cannot run.
        was_gpu = gpu["backend"] != "cpu"
        gpu.update(backend="cpu", budget_mb=CPU_BUDGET_MB if args.budget_mb is None else args.budget_mb,
                   noavx_cpu=True)
        if was_gpu:
            gpu["note"] = (f"This Mac's CPU has no AVX and {gpu['name']} is not a GPU that GPU Link has verified on it; "
                           "using the CPU with a smaller model")
    result = {"gpu": gpu, "existing": [], "runtime": None, "model": None, "extras": []}
    if not args.own_server:
        result["existing"] = find_existing_servers(args.strict_ports, runner)
    if result["existing"] and not args.own_server:
        backend = result["existing"][0]
        result["runtime"] = {"type": "existing", "url": backend["url"], "kind": backend["kind"]}
        result["model"] = {"id": choose_server_model(backend, gpu["budget_mb"])}
        return result
    binary = find_llama_server(args.runtime_dir, gpu=gpu)
    result["runtime"] = {"type": "llama-server", "binary": str(binary) if binary else None,
                         "download": binary is None,
                         "asset": llama_asset(platform.system(), platform.machine(), gpu)[0]}
    if wants_noavx_vulkan(gpu) and pins.NOAVX_VULKAN_MACOS_X64:
        pin = pins.NOAVX_VULKAN_MACOS_X64
        ready = args.runtime_dir / pin["dir"] / "bin" / "llama-server"
        bundled = bundled_noavx_archive(pin) is not None
        result["runtime"] = {"type": "llama-server", "binary": str(ready) if ready.is_file() else None,
                             "download": False, "asset": pin["name"],
                             "source": "bundled" if bundled else ("mirror" if pin.get("url") else "missing")}
    result["model"], result["extras"] = choose_models(args, gpu, profile)
    return result


def arguments(argv=None):
    base = data_dir()
    p = argparse.ArgumentParser(description="Connect this computer's model to your Android phone over USB-C.")
    p.add_argument("--hide-nvidia", action="store_true",
                   help="pretend this computer has no NVIDIA GPU (tests the AMD/Intel/CPU fallback)")
    p.add_argument("--detect-only", action="store_true", help="print what would be used and exit")
    p.add_argument("--prefetch", action="store_true",
                   help="download the runtime, adb and models while online, then exit")
    p.add_argument("--selftest", action="store_true", help="print platform/bundle facts and exit; loads nothing")
    p.add_argument("--e2e", action="store_true", help="headless end-to-end check with a fake phone lane")
    p.add_argument("--receipt", type=Path, help="where --e2e writes its JSON receipt")
    p.add_argument("--json", action="store_true", help="print --detect-only results as JSON")
    p.add_argument("--strict-ports", action="store_true",
                   help="skip reserved ports when looking for a model server")
    add_backend_argument(p)
    add_mlx_arguments(p)
    p.add_argument("--own-server", action="store_true", help="start a model server here instead of using one already running")
    p.add_argument("--port", type=int, default=DEFAULT_LAUNCH_PORT, help="first port to try for our servers")
    p.add_argument("--model-path", help="model file to prefer; another local model may be used if it is missing")
    p.add_argument("--extra-model-path", help="second pinned local GGUF (requires --own-server and --model-path)")
    p.add_argument("--budget-mb", type=int, help="override detected GPU memory budget")
    p.add_argument("--gpu", choices=GPU_CHOICES, default=normalize_gpu_choice(os.environ.get(GPU_ENV)),
                   help="use only this GPU vendor and hide the others (default auto, or $" + GPU_ENV + "); "
                        "'amd'/'intel' take the Vulkan path even when an NVIDIA card is present")
    p.add_argument("--extras", type=int, default=MAX_EXTRAS, choices=(0, 1, 2),
                   help="how many smaller extra computer lanes to add automatically (default 2)")
    p.add_argument("--no-extras", action="store_true", help="same as --extras 0")
    p.add_argument("--no-download", action="store_true",
                   help="do not download llama.cpp, adb or models; fail if they are missing")
    p.add_argument("--offline", action="store_true",
                   help="offline mode: do not use the internet (sets --no-download and "
                        "refuses any download path). Frozen one-file apps default to this "
                        "unless --prefetch, --offline, or --no-download is already passed. "
                        "Run --prefetch while online first")
    p.add_argument("--adb", help="adb executable")
    p.add_argument("--serial", action="append", help="phone USB serial; repeat for more than one phone")
    p.add_argument("--no-phone", action="store_true",
                   help="set up the GPU models only (for testing); do not wait for a phone")
    p.add_argument("--no-pause", action="store_true", help="do not wait for Return at exit (bundles)")
    p.add_argument("--data-dir", type=Path, default=base)
    p.add_argument("--runtime-dir", type=Path)
    p.add_argument("--models-dir", type=Path)
    p.add_argument("--log-dir", type=Path)
    p.add_argument("--keep-server", action="store_true", help="leave our model server running on exit")
    args, rest = p.parse_known_args(argv)
    validate_mlx_arguments(p, args)
    if args.extra_model_path and (args.backend != LLAMACPP.name or not args.own_server
                                  or not args.model_path or args.no_extras or not args.extras):
        p.error("--extra-model-path requires llama.cpp, --own-server, --model-path and extra lanes enabled")
    args.serials = tuple(args.serial or ())
    if len(set(args.serials)) != len(args.serials):
        p.error("--serial values must be unique")
    args.serial = args.serials[0] if len(args.serials) == 1 else None
    if not 1 <= args.port <= MAX_LAUNCH_START_PORT:
        p.error(f"--port must be between 1 and {MAX_LAUNCH_START_PORT}")
    incoming = list(argv) if argv is not None else list(sys.argv[1:])
    if should_default_offline(incoming):
        args.offline = True
    if args.offline or is_offline():
        if args.prefetch:
            p.error("--offline and --prefetch cannot be used together; "
                    "run --prefetch while online, then start with --offline")
        args.offline = True
        args.no_download = True
        os.environ[OFFLINE_ENV] = "1"
    args.runtime_dir = args.runtime_dir or args.data_dir / "runtime"
    args.models_dir = args.models_dir or args.data_dir / "models"
    args.log_dir = args.log_dir or args.data_dir / "logs"
    args.companion_args = rest
    return args


class Runtime:
    """What start_runtime brought up: lanes[0] is the lead model."""

    def __init__(self, model_backend=LLAMACPP):
        self.model_backend = model_backend
        self.lanes, self.servers, self.key, self.key_file = [], [], None, None
        self.server_binary = None
        self.gpu, self.memory_runner = None, subprocess.run
        self.on_gpu, self.evidence, self.existing, self.device = None, [], False, None
        self.lock = threading.RLock()
        self.state_lock = threading.RLock()
        self.stopping = threading.Event()
        self.supervisor = self.watchdog = self.fallback_plan = None
        self.launches, self.models, self.catalog_entries = {}, {}, {}
        self.failure_attempts, self.fallback_threads, self.callbacks = set(), [], []
        self.failed_children = []
        self.pending = set()
        self.start_failures = {}
        self.crashes, self.revision = {}, 0
        self.event_lock = threading.RLock()  # orders delivery and replay of held events
        self.held_events, self.recovered = [], set()

    def stop_supervision(self):
        self.stopping.set()
        with self.state_lock:
            threads = [self.supervisor, *self.fallback_threads]
        for thread in threads:
            if thread is not None and thread is not threading.current_thread():
                thread.join()

    def listen(self, callback):
        # The watchdog starts before the phone link subscribes (USB authorization
        # can take minutes), so events with no listener wait here and the next
        # listener gets them once, in order, before any newer event.
        # A listener returns False to decline an event (its session is ending); a
        # declined event stays held for the next listener.
        with self.event_lock:
            self.callbacks.append(callback)
            held, self.held_events = self.held_events, []
            self.held_events = [event for event in held if not self._deliver(callback, event)]

    def unlisten(self, callback):
        with self.event_lock:
            if callback in self.callbacks:
                self.callbacks.remove(callback)

    @staticmethod
    def _deliver(callback, event):
        """True unless the callback declined the event by returning False."""
        try:
            return callback(dict(event)) is not False
        except Exception:
            return True

    def _notify(self, event):
        # Events contain only slot/status/revision and the lane's shown model label,
        # never argv, env, key or text.
        if self.model_backend is MLX and event.get("status") in {"restart_pending", "restart_failed"}:
            event = dict(event, backend=MLX.name)
        if event.get("lane") and "model" not in event:
            lane = self.lane(event["lane"])
            if lane is not None and lane.get("label"):
                event = dict(event, model=lane["label"])
        with self.event_lock:
            if event.get("lane") and event.get("status") in {
                    "restart_pending", "restart_failed", "restarted", "gave_up", "fallback",
                    "fallback_failed", "port_busy", "ownership_refused", "cleanup_failed",
                    "supervisor_error"}:
                self.held_events = [
                    held for held in self.held_events
                    if not (held.get("lane") == event["lane"]
                            and held.get("status") == "restart_failed")
                ]
            if event.get("status") in {"restarted", "fallback"} and event.get("lane"):
                self.recovered.add(event["lane"])
            accepted = False
            for callback in tuple(self.callbacks):
                accepted = self._deliver(callback, event) or accepted
            if not accepted:
                self.held_events.append(dict(event))

    def take_held_through_last(self, wanted):
        """Remove and return held events up to the last one wanted(event) accepts.

        Lets the companion show a held error while no session listens (the model
        check keeps failing after the watchdog gave up). Earlier events go with it
        so a later replay never shows stale recovery lines after the error.
        """
        with self.event_lock:
            last = max((i for i, event in enumerate(self.held_events) if wanted(event)), default=-1)
            taken, self.held_events = self.held_events[:last + 1], self.held_events[last + 1:]
        return [dict(event) for event in taken]

    def lead_recovered(self):
        """True once the lead lane was restarted or replaced: its GPU check no longer applies."""
        with self.state_lock:
            lead = self.lanes[0]["id"] if self.lanes else None
        with self.event_lock:
            return lead is not None and lead in self.recovered

    def lane(self, lane_id):
        with self.state_lock:
            return next((dict(lane) for lane in self.lanes if lane["id"] == lane_id), None)

    def _watch_event(self, event):
        if event["status"] == "restart_failed":
            if self.stopping.is_set():
                return
            alias = self.launches[event["port"]]["alias"]
            with self.state_lock:
                if self.fallback_plan is not None and self.fallback_plan.quarantined(alias):
                    return
            self._notify({"lane": alias, "status": event["status"], "revision": self.revision})
            return
        if event["status"] in {"restart_pending", "restarted", "gave_up", "port_busy", "ownership_refused"}:
            alias = self.launches[event["port"]]["alias"]
            with self.state_lock:
                quarantined = self.fallback_plan is not None and self.fallback_plan.quarantined(alias)
            if quarantined:
                return
            if event["status"] == "restart_pending":
                self.crashes[alias] = self.crashes.get(alias, 0) + 1
            elif event["status"] == "restarted":
                with self.state_lock:  # the replayed command was never GPU-checked
                    for lane in self.lanes:
                        if lane["id"] == alias:
                            lane["on_gpu"] = None
                    if self.lanes and self.lanes[0]["id"] == alias:
                        self.on_gpu, self.evidence = None, ["restarted; GPU use not measured"]
            if event["status"] != "restart_pending":
                with self.state_lock:
                    if self.fallback_plan is not None:
                        restarting = self.fallback_plan.status(alias) == "restarting"
                        if event["status"] == "gave_up":
                            self.fallback_plan.watchdog_gave_up(alias)
                        else:
                            self.fallback_plan.recovered(alias, running=event["status"] == "restarted")
                        if restarting:
                            self.pending.discard(alias)
            self._notify({"lane": alias, "status": event["status"], "revision": self.revision})

    def _restart_owned(self, argv, **_options):
        port = int(argv[argv.index("--port") + 1])
        record = self.launches.get(port)
        if (self.existing or self.stopping.is_set() or record is None
                or port in LAUNCH_FORBIDDEN or tuple(argv) != record["argv"]
                or not any(s.port == port and self._owns(s, record) for s in self.servers)):
            raise ValueError("Restart requires our recorded slot and command")
        process = child_pid = None
        try:
            with self.model_backend.restart_command(record["argv"], self.key) as command:
                with record["log_path"].open("ab") as log:
                    process = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT,
                                               env=record["env"], **record["options"])
                    child_pid = process.pid
                child = LaunchedServer(process, port, record["log_path"], record["alias"])
                ready = wait_healthy if self.model_backend is LLAMACPP else self.model_backend.ready
                if not ready(child, cancelled=self.stopping.is_set):
                    raise OSError("Owned model restart did not become ready")
                if self.model_backend is MLX:
                    MLX.warmup(child, self.stopping)
            # The watchdog replays the canonical recorded argv, not the expired
            # temporary credential pathname used by this individual child.
            process.args = list(record["argv"])
            record["process"] = process
            record["pid"] = process.pid
            return process
        except BaseException:
            if process is not None:
                self._cleanup_child(LaunchedServer(process, port, record["log_path"], record["alias"]), child_pid)
            raise

    def _cleanup_child(self, server, pid):
        """Retain failed cleanup ownership so shutdown can try again safely."""
        record = {"process": server.process, "pid": pid, "alias": server.alias}
        if not self._owns(server, record):
            self._notify({"lane": server.alias, "status": "ownership_refused", "revision": self.revision})
            return
        try:
            self.model_backend.stop(server, quiet=True)
        except Exception:
            with self.state_lock:
                self.failed_children.append((server, record))
            self._notify({"lane": server.alias, "status": "cleanup_failed", "revision": self.revision})

    def _stop_quarantined(self, server):
        """Release and stop a verified owned slot while the runtime lock is held."""
        record = self.launches.get(server.port)
        if record is None or not self._owns(server, record):
            self._notify({"lane": server.alias, "status": "ownership_refused", "revision": self.revision})
            return
        if self.watchdog is not None:
            try:
                self.watchdog.release(server)
            except Exception:
                self._notify({"lane": server.alias, "status": "ownership_refused", "revision": self.revision})
                return
        self._cleanup_child(server, record["pid"])

    def start_guards(self, args, gpu):
        if self.existing:
            return
        if not any(isinstance(getattr(server, "launch", None), dict) for server in self.servers):
            return
        self.args, self.gpu = args, dict(gpu)
        available, catalog = [], []
        if self.model_backend.uses_gguf_catalog and not getattr(args, "extra_model_path", None):
            rows = [*(profile_catalog(gpu.get("profile"), "main") or
                      tuple(catalog_entry(row) for row in pins.MODELS if row["role"] == "main")),
                    *(profile_catalog(gpu.get("profile"), "extra") or
                      tuple(catalog_entry(row) for row in pins.MODELS if row["role"] == "extra"))]
            local = scan_local_ggufs([args.models_dir, *model_dirs(here=args.data_dir)])
            paths = {Path(entry["path"]).name: Path(entry["path"]) for entry in local}
            for row in rows:
                path = paths.get(row["file"], args.models_dir / row["file"])
                good = (path.is_file() and path.stat().st_size == row["size"]
                        and verified_file(path, row["sha256"]))
                model = Model(row["label"], row["size"], path if good else None,
                              sha256=row["sha256"], available=good)
                self.catalog_entries[model.name] = row
                (available if good else catalog).append(model)
        for server, lane in zip(self.servers, self.lanes):
            record = getattr(server, "launch", None)
            if not isinstance(record, dict):  # A partial/legacy launcher cannot be supervised.
                continue
            self.launches[server.port] = record
            if self.model_backend.uses_gguf_catalog:
                self.models[lane["id"]] = Model(lane["label"], record["size"], record["model_path"],
                                                 known_good=False, available=True)
        self.fallback_plan = FallbackPlan(available, catalog,
                                         offline=args.no_download or is_offline())
        if self.launches and watchdog_enabled():
            health = {}
            if self.model_backend is not LLAMACPP:
                health["health"] = self.model_backend.health
            self.watchdog = Watchdog(self, process_factory=self._restart_owned,
                                     allowed_ports=frozenset(self.launches),
                                     spawn_options={port: dict(row["options"], env=row["env"])
                                                    for port, row in self.launches.items()},
                                     notify=self._watch_event, **health)
            def supervise():
                while not self.stopping.wait(1):
                    try:
                        with self.lock:
                            try:
                                self.watchdog.tick()
                            finally:
                                self.resolve_start_failures()
                    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError):
                        self._notify({"status": "supervisor_error", "revision": self.revision})
            self.supervisor = threading.Thread(target=supervise, name="opos-model-watchdog", daemon=True)
            self.supervisor.start()

    @staticmethod
    def _owns(server, record):
        return (server.process is record["process"] and server.process.pid == record["pid"]
                and isinstance(server.process.pid, int) and server.process.pid > 0
                and server.process.pid not in PROTECTED_PIDS)

    def record_failure(self, lane_id, job, reason):
        start_failed = False
        with self.state_lock:
            if self.stopping.is_set() or self.fallback_plan is None or lane_id not in self.models:
                return None
            attempt = lane_id, job.get("lease"), job["question"]
            if attempt in self.failure_attempts:
                return self.fallback_plan.status(lane_id, job["question"])
            self.failure_attempts.add(attempt)
            offer = self.fallback_plan.record_failure(lane_id, job["question"], self.models[lane_id], reason)
            if offer is not None:
                candidate, _label = offer
                self.pending.add(lane_id)
                thread = threading.Thread(target=self._fallback, args=(lane_id, job["question"], candidate),
                                          name="opos-model-fallback", daemon=True)
                try:
                    thread.start()
                except Exception:
                    start_failed = True
                    self.start_failures[lane_id] = job["question"]
                else:
                    self.fallback_threads.append(thread)
            if not start_failed:
                return self.fallback_plan.status(lane_id, job["question"])
        self.resolve_start_failure(lane_id)
        with self.state_lock:
            if lane_id in self.start_failures:
                return "start_deferred"
            return self.fallback_plan.status(lane_id, job["question"])

    def resolve_start_failure(self, lane_id):
        with self.state_lock:
            if lane_id not in self.start_failures:
                return
        if not self.lock.acquire(blocking=False):
            return
        try:
            with self.state_lock:
                if lane_id not in self.start_failures:
                    return
                if self.stopping.is_set():
                    self.start_failures.pop(lane_id, None)
                    self.pending.discard(lane_id)
                    return
                question = self.start_failures[lane_id]
            server = None
            restarting = False
            try:
                server = next(s for s in self.servers if s.alias == lane_id)
                record = self.launches[server.port]
                running = (not self.stopping.is_set() and self._owns(server, record)
                           and server.process.poll() is None)
                if self.watchdog is not None:
                    watched = next((s for s in self.watchdog.servers if s.target is server), None)
                    restarting = (not self.stopping.is_set() and watched is not None
                                  and self.watchdog.owns(watched) and not watched.gave_up
                                  and (watched.next_restart is not None or server.process.poll() is not None))
                    running = (running and watched is not None and self.watchdog.owns(watched)
                               and not watched.gave_up and watched.next_restart is None)
            except Exception:
                running = restarting = False
            policy_failed = False
            with self.state_lock:
                if self.stopping.is_set():
                    self.start_failures.pop(lane_id, None)
                    self.pending.discard(lane_id)
                    return
                try:
                    self.fallback_plan.replacement_failed(lane_id, question, original_running=running,
                                                          restarting=restarting)
                except Exception:
                    self.fallback_plan.quarantine(lane_id)
                    restarting = False
                    policy_failed = True
                if not restarting or policy_failed:
                    self.pending.discard(lane_id)
                self.start_failures.pop(lane_id, None)
            if policy_failed:
                if server is not None:
                    self._stop_quarantined(server)
                if not self.stopping.is_set():
                    self._notify({"lane": lane_id, "status": "supervisor_error", "reason": "quarantine",
                                  "revision": self.revision})
                return
            reason = "thread_ready" if running else "thread_wait" if restarting else "thread"
            if not self.stopping.is_set():
                self._notify({"lane": lane_id, "status": "fallback_failed", "reason": reason,
                              "revision": self.revision})
        finally:
            self.lock.release()

    def resolve_start_failures(self):
        with self.state_lock:
            lanes = tuple(self.start_failures)
        for lane_id in lanes:
            self.resolve_start_failure(lane_id)

    def _fallback(self, lane_id, question, candidate):
        if self.stopping.is_set():
            with self.state_lock:
                self.pending.discard(lane_id)
            return
        key_file = new_server = new_pid = released = server = old = None
        reason = None
        stopped_original = restarting = committed = published = False
        try:
            with self.lock:
                server = next(s for s in self.servers if s.alias == lane_id)
                old = self.launches[server.port]
                original = self.models[lane_id]
                if not self._owns(server, old):
                    raise ValueError("Refusing an unowned fallback target")
            path = candidate.path
            if path is None:
                reason = "catalog"
                row = self.catalog_entries[candidate.name]
                allow_download = not (self.args.no_download or is_offline())
                reason = "download" if allow_download else "downloads_disabled"
                path, _ = ensure_model("download", row, self.args.models_dir, allow_download)
            reason = "file"
            if (not path.is_file() or path.stat().st_size != candidate.size
                    or not verified_file(path, candidate.sha256)):
                raise RuntimeError("Fallback file is missing or unverified")
            reason = None
            with self.lock:
                if self.stopping.is_set():
                    raise RuntimeError("Runtime stopping")
                if not self._owns(server, old):
                    raise ValueError("Refusing an unowned fallback target")
                if self.watchdog is not None:
                    released = self.watchdog.release(server)
            stopped_original = server.process.poll() is None
            server.stop(quiet=True)
            from gpu_link_health import port_available
            if not port_available(server.port, allowed_ports=frozenset(self.launches)):
                raise RuntimeError("Owned fallback port unavailable")
            key_file = write_key_file(self.key)
            command = server_command(old["argv"][0], path, server.port, key_file, lane_id,
                                     old["backend"], old["ctx"], old["profile"], old["device"])
            with old["log_path"].open("ab") as log:
                child = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT,
                                         env=old["env"], **old["options"])
                new_pid = child.pid
            new_server = LaunchedServer(child, server.port, old["log_path"], lane_id)
            if not wait_healthy(new_server, cancelled=self.stopping.is_set):
                raise RuntimeError("Fallback model did not become ready")
            canonical = list(command)
            canonical[canonical.index(LLAMACPP.key_file_flag) + 1] = old["argv"][old["argv"].index(LLAMACPP.key_file_flag) + 1]
            child.args = canonical
            record = dict(old, argv=tuple(canonical), model_path=path, size=candidate.size,
                          process=child, pid=child.pid)
            shown = display_model_label(candidate.name)
            fallback_label = (f"{_fallback_label_part(shown)} (fallback for "
                              f"{_fallback_label_part(display_model_label(original.name))})")
            maker = display_maker(candidate.name, maker_of(candidate.name))
            with self.state_lock:
                lane = next(lane for lane in self.lanes if lane["id"] == lane_id)
                replaced = lane.get("label")
                previous_lane = dict(lane)

            def publish_replacement():
                with self.state_lock:
                    old_gpu, old_evidence, old_revision = self.on_gpu, self.evidence, self.revision
                    try:
                        self.fallback_plan.adopted(lane_id)
                        self.models[lane_id] = candidate
                        lane.update(label=fallback_label, maker=maker, size_mb=candidate.size >> 20, on_gpu=None)
                        if self.lanes[0]["id"] == lane_id:
                            lane["lead_label"] = lane["label"]
                            self.on_gpu, self.evidence = None, ["fallback GPU use not measured"]
                        self.revision += 1
                    except Exception:
                        lane.clear()
                        lane.update(previous_lane)
                        self.models[lane_id] = original
                        self.on_gpu, self.evidence, self.revision = old_gpu, old_evidence, old_revision
                        raise

            with self.lock:
                if self.stopping.is_set():
                    raise RuntimeError("Runtime stopping")
                server.process, server.launch = child, record
                if self.watchdog is not None:
                    self.watchdog.adopt(server, dict(record["options"], env=record["env"]))
                    released = None
                self.launches[server.port] = record
                new_server = None
                committed = True
                try:
                    publish_replacement()
                except Exception:
                    publish_replacement()
                published = True
                event = {"lane": lane_id, "status": "fallback", "revision": self.revision}
                if replaced:
                    event["model"] = replaced  # name the model that failed, not its replacement
                self._notify(event)
        except Exception:
            if committed:
                if published:
                    return
                with self.state_lock:
                    lane.clear()
                    lane.update(previous_lane)
                    self.models[lane_id] = original
                    self.fallback_plan.quarantine(lane_id)
                with self.lock:
                    self._stop_quarantined(server)
                self._notify({"lane": lane_id, "status": "supervisor_error", "reason": "quarantine",
                              "revision": self.revision})
                return
            if new_server is not None:
                self._cleanup_child(new_server, new_pid)
            event = {"lane": lane_id, "status": "fallback_failed", "revision": self.revision}
            if reason is not None:
                event["reason"] = reason
            restoring = False
            try:
                with self.lock:
                    if released is not None:
                        server.process, server.launch = released.process, old
                    active = not self.stopping.is_set()
                    running = (active and old is not None and self._owns(server, old)
                               and server.process.poll() is None)
                    restart_announced = True
                    if released is not None and active:
                        running = running and not released.gave_up
                        restart_announced = released.next_restart is not None
                        restoring = True
                        self.watchdog.restore(released, deliberately_stopped=stopped_original and not running)
                        restoring = False
                        restarting = not released.gave_up and (
                            not running or released.next_restart is not None)
                        if restarting and not restart_announced and released.next_restart is None:
                            released.next_restart = self.watchdog.clock()
                    elif active and old is not None and self.watchdog is not None:
                        if any(watched.target is server and watched.gave_up
                               for watched in self.watchdog.servers):
                            running = False
                        restarting = any(
                            watched.target is server and not watched.gave_up
                            and (watched.next_restart is not None or server.process.poll() is not None)
                            for watched in self.watchdog.servers)
                    with self.state_lock:
                        self.fallback_plan.replacement_failed(lane_id, question, original_running=running,
                                                              restarting=restarting)
                        if restarting:
                            self.pending.add(lane_id)
                    self._notify(event)
                    if restarting and not restart_announced:
                        self._notify(dict(event, status="restart_pending"))
            except Exception:
                restarting = False
                policy_failed = False
                with self.state_lock:
                    try:
                        self.fallback_plan.replacement_failed(lane_id, question, original_running=False)
                    except Exception:
                        self.fallback_plan.quarantine(lane_id)
                        policy_failed = True
                    self.pending.discard(lane_id)
                if policy_failed:
                    if server is not None:
                        with self.lock:
                            self._stop_quarantined(server)
                    self._notify({"lane": lane_id, "status": "supervisor_error", "reason": "quarantine",
                                  "revision": self.revision})
                    return
                self._notify(event)
                supervisor_event = dict(event, status="supervisor_error")
                if restoring:
                    supervisor_event["reason"] = "restore"
                else:
                    supervisor_event.pop("reason", None)
                self._notify(supervisor_event)
        finally:
            if key_file is not None:
                shutil.rmtree(key_file.parent, ignore_errors=True)
            if not restarting:
                with self.state_lock:
                    self.pending.discard(lane_id)

    def stop(self):
        gpu = self.gpu if self.servers and not self.existing else None

        def memory_used():
            if gpu is None or gpu.get("backend") == "cpu":
                return None
            try:
                return vram_used_mb(gpu, self.memory_runner)
            except (Exception, KeyboardInterrupt):
                return None  # A diagnostic must not prevent owned servers from stopping.

        self.stop_supervision()
        failure = None
        children = [(server, self.launches.get(server.port)) for server in reversed(self.servers)]
        children.extend(self.failed_children)
        remaining, seen = [], set()
        for server, record in children:
            if id(server.process) in seen:
                continue
            seen.add(id(server.process))
            if record is not None and not self._owns(server, record):
                self._notify({"lane": record["alias"], "status": "ownership_refused", "revision": self.revision})
                continue
            try:
                self.model_backend.stop(server)
            except (OSError, subprocess.SubprocessError) as error:
                failure = error
                remaining.append((server, record or {"process": server.process, "pid": server.process.pid,
                                                     "alias": server.alias}))
        self.servers = []
        self.failed_children = remaining
        self.drop_key_file()
        self.key = None
        after = memory_used()
        if after is not None:
            action = "stop" if failure is None else "stop attempt"
            say(f"GPU use after {action}: {after} MiB total.")
        if failure is not None:
            raise failure

    def drop_key_file(self):
        if self.key_file is not None:
            shutil.rmtree(self.key_file.parent, ignore_errors=True)
            self.key_file = None


def fetch_plan(args, info):
    """Download (checked) everything the plan needs. Returns local paths per lane."""
    allow = not args.no_download
    gpu = info["gpu"]
    out = {"adb": None, "binary": None, "models": []}
    if info["runtime"]["type"] == "llama-server":
        out["binary"] = ensure_llama_server(args.runtime_dir, gpu, allow_download=allow)
        for entry in [info["model"], *info["extras"]]:
            out["models"].append(ensure_model(entry["choice"], entry, args.models_dir, allow))
    elif info["runtime"]["type"] == MLX.name:
        out["binary"] = info["runtime"]["binary"]
    out["adb"] = ensure_adb(args.runtime_dir, args.adb, allow)
    return out


def looks_like_text(text: str | None) -> bool:
    """True when a reply holds real words (a broken GPU backend can return blank or junk)."""
    words = re.findall(r"[A-Za-z]{2,}", re.sub(r"<[^>\s]*>", " ", text or ""))
    return len(words) >= 2


def check_lane_output(port: int, key: str | None, alias: str = ALIAS, timeout=60, *, model_backend=LLAMACPP):
    """Ask the lane for a few words. Returns (ok, detail). Catches GPU backends that
    load and run fast but return empty text (seen: Gemma 3 on an RX 580 via MoltenVK)."""
    import http.client
    request = {"model": alias, "max_tokens": 48, "temperature": 0, "stream": False,
               "messages": [{"role": "user", "content": "Say hello to the audience in one short sentence."}]}
    effort = os.environ.get("OPOS_GPU_LINK_REASONING_EFFORT", "none").strip()
    if effort and effort != "default":
        request["reasoning_effort"] = effort
        if effort == "none":
            request["chat_template_kwargs"] = {"enable_thinking": False}
    body = json.dumps(model_backend.chat_payload(request))
    conn = None
    try:
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
        headers = {"Content-Type": "application/json"}
        if key:
            headers["Authorization"] = "Bearer " + key
        conn.request("POST", model_backend.chat_path, body, headers)
        response = conn.getresponse()
        if response.status != 200:
            return False, "the model server returned an error"
        raw = response.read(65537)
        if len(raw) > 65536:
            return False, "the model reply was too long"
        message = json.loads(raw)["choices"][0]["message"]
        content = message.get("content")
        if content is not None and not isinstance(content, str):
            return False, "the model reply was invalid"
    except (OSError, http.client.HTTPException):
        return False, "the model server did not answer"
    except (ValueError, KeyError, IndexError, AttributeError, TypeError):
        return False, "the model reply was invalid"
    finally:
        if conn is not None:
            try:
                conn.close()
            except OSError:
                pass
    return (True, "ok") if looks_like_text(content) else (False, "the reply had no readable words")


def start_runtime(args, info, runner=subprocess.run):
    """Bring up the model server(s). Returns a Runtime (lanes[0] = lead model)."""
    gpu = info["gpu"]
    if info["runtime"]["type"] == MLX.name:
        return start_mlx_runtime(args, info)
    rt = Runtime()
    if info["runtime"]["type"] == "existing":
        url = gpu_link_discover.chat_url(info["runtime"]["url"])
        say(f"Using the model server already running here: {info['runtime']['kind']} at {url}")
        rt.existing = True
        model = info["model"]
        served = served_model_label(model.get("label"), model.get("id"))
        if not served:
            raise RuntimeError("Existing server has no usable model label")
        rt.lanes = [{"id": model.get("id") or "opos-gpu-link", "url": url, "label": served,
                     "maker": display_maker(served, "Local"),
                     "lead_label": served}]
        rt.evidence = ["existing server; GPU use not measured"]
        return rt
    rt.memory_runner = runner
    binary = rt.server_binary = ensure_llama_server(args.runtime_dir, gpu, allow_download=not args.no_download)
    profile = gpu.get("profile")
    env = runtime_env(binary)
    if profile == PROFILE_RX580:
        env = moltenvk_env(env, binary=binary)
    hidden = hide_nvidia() or gpu.get("nvidia_hidden", False)
    if hidden:
        env = hide_nvidia_env(env)
    ok, detail = probe_binary(binary, env, runner)
    if not ok:
        hint = "" if cpu_has_avx() else " This CPU has no AVX."
        raise RuntimeError(f"llama-server cannot run on this computer: {detail}.{hint} "
                           "Set OPOS_LLAMA_SERVER to a llama.cpp build made for this computer "
                           "(see https://github.com/louiscalata/opos-gpu-link/blob/main/companion/SETUP.md#old-computers).")
    devices = classify_devices(list_devices(binary, env, runner), hidden) if gpu["backend"] != "cpu" else []
    device = None
    if gpu["backend"] != "cpu" and not devices:
        message = (f"No usable GPU backend found for {gpu['name']}. "
                   "Running on the CPU with a smaller model (answers will be slower)")
        banner([message])
        override = getattr(args, "budget_mb", None)
        note = message
        if hidden:
            note = "NVIDIA hidden (--hide-nvidia or environment). " + note
        gpu = info["gpu"] = dict(gpu, backend="cpu", budget_mb=CPU_BUDGET_MB if override is None else override,
                                 note=note)
        info["model"], info["extras"] = choose_models(args, gpu, profile)
    else:
        device = pick_vulkan_device(devices, gpu)
        rt.device = device
        if device:
            say(f"Several Vulkan GPUs found; using {device} for {gpu['name']}.")
        elif gpu["backend"] == "vulkan" and sum(1 for d in devices if d.startswith("Vulkan")) > 1:
            if gpu.get("forced"):
                raise RuntimeError(f"--gpu {gpu['forced']}: several Vulkan GPUs found and none matched {gpu['name']}, "
                                   "so llama.cpp could use the wrong one. Not starting. Use --gpu auto, or hide "
                                   "the other GPU.")
            banner([f"WARNING: several Vulkan GPUs found and none matched {gpu['name']}.",
                    "llama.cpp will use its default GPU, which may not be the one you chose."])
        if gpu["backend"] == "vulkan" and devices:
            visible_nvidia = (gpu["vendor"] == "NVIDIA" or gpu.get("nvidia_present")
                              or any(CUDA_DEVICE.match(line) or NVIDIA_NAME.search(line) for line in devices))
            if hidden or not visible_nvidia:
                vulkan = next((line for line in devices if line.startswith("Vulkan")), None)
                if vulkan:
                    name = re.sub(r"\s*\(\d+ MiB.*\)$", "", vulkan.partition(":")[2].strip())
                    say(f"No NVIDIA GPU: using {name} through Vulkan (about {gpu['budget_mb']} MB usable)")
    rt.gpu = gpu
    rt.key = new_key()
    rt.key_file = write_key_file(rt.key)
    os.environ[KEY_ENV] = rt.key  # for the companion in this process only
    lanes = [info["model"], *info["extras"]]
    taken = []
    try:
        for index, entry in enumerate(lanes):
            model_path, label = ensure_model(entry["choice"], entry, args.models_dir, not args.no_download)
            port = choose_port(args.port, taken=taken)
            taken.append(port)
            alias = ALIAS if index == 0 else f"{ALIAS}-{index + 1}"
            label = served_model_label(label, entry.get("name")) or alias
            target = "the CPU" if gpu["backend"] == "cpu" else gpu["name"]
            say(f"Loading {label} on {target}.")
            used_before = vram_used_mb(gpu, runner) if gpu["backend"] != "cpu" else None
            server = launch_llama_server(binary, model_path, port, env, args.log_dir, gpu["backend"],
                                         rt.key_file, alias, profile=profile, device=device)
            rt.servers.append(server)
            healthy = wait_healthy(server)
            if not healthy and index == 0 and gpu["backend"] != "cpu":
                # Usually the GPU's memory is taken by another program. Answer on the CPU rather than not at all.
                say(f"{gpu['name']} could not load {label} (GPU memory busy?); using the CPU for it instead.")
                server.stop(quiet=True)
                rt.servers.pop()
                # Hide the GPUs: with the card's memory full even CUDA/Vulkan start-up fails, CPU-only or not.
                cpu_env = dict(env, CUDA_VISIBLE_DEVICES="", GGML_VK_VISIBLE_DEVICES="")
                server = launch_llama_server(binary, model_path, port, cpu_env, args.log_dir, "cpu",
                                             rt.key_file, alias, profile=profile)
                rt.servers.append(server)
                healthy = wait_healthy(server)
            if not healthy:
                if index == 0:
                    raise RuntimeError(f"llama-server did not become ready; see {server.log_path}")
                say(f"Extra model {label} did not start; continuing without it.")
                server.stop(quiet=True)
                rt.servers.pop()
                continue
            on_gpu, evidence = verify_gpu(server, gpu, runner, devices, used_before=used_before)
            if devices and index == 0:
                evidence.insert(0, "devices: " + "; ".join(devices))
            if index == 0:
                rt.on_gpu, rt.evidence = on_gpu, evidence
            gpu_output_bad = False
            if on_gpu and gpu["backend"] != "cpu":
                good, why = check_lane_output(port, rt.key, alias)
                if not good:
                    gpu_output_bad = True
                    banner([f"The GPU gave unusable output for {label} ({why}).",
                            "Falling back to the CPU for this model (slower, but it answers).",
                            "This is a driver/backend problem, not a setup problem."])
                    server.stop(quiet=True)
                    rt.servers.pop()
                    server = launch_llama_server(binary, model_path, port, env, args.log_dir, "cpu",
                                                 rt.key_file, alias, profile=profile)
                    rt.servers.append(server)
                    if not wait_healthy(server):
                        if index == 0:
                            raise RuntimeError(
                                f"llama-server (CPU fallback) did not become ready; see {server.log_path}")
                        say(f"Extra model {label} did not start on the CPU; continuing without it.")
                        server.stop(quiet=True)
                        rt.servers.pop()
                        continue
                    on_gpu, evidence = False, evidence + ["GPU output was blank; this lane runs on the CPU instead"]
                    if index == 0:
                        rt.on_gpu, rt.evidence = on_gpu, evidence
            if on_gpu:
                say(f"{label} is ready on the GPU.")
            elif gpu_output_bad:
                say(f"{label} is on the CPU (the GPU backend returned blank text).")
            elif gpu["backend"] != "cpu":
                banner([f"RUNNING ON CPU - the GPU is NOT being used for {label}.", *evidence,
                        f"Log: {server.log_path}"])
            served = label
            lane = {"id": alias, "url": LLAMACPP.chat_url(server), "label": served,
                    "maker": display_maker(served, entry.get("maker") or maker_of(entry.get("name") or ""))[:32],
                    "on_gpu": on_gpu, "gpu_output_bad": gpu_output_bad, "port": port, "size_mb": entry["size_mb"]}
            if index == 0:
                lane["lead_label"] = served
            rt.lanes.append(lane)
    except BaseException:
        rt.stop()
        os.environ.pop(KEY_ENV, None)
        raise
    try:
        rt.start_guards(args, gpu)
    except BaseException:
        rt.stop()
        os.environ.pop(KEY_ENV, None)
        raise
    rt.drop_key_file()  # servers have read it; nothing on disk keeps the key
    return rt


def start_mlx_runtime(args, info):
    rt = Runtime(MLX)
    model_path = Path(info["model"]["path"])
    label = info["model"]["label"]
    port = choose_port(args.port)
    say(f"Loading {label} with MLX.")
    try:
        server = MLX.start(info["runtime"]["binary"], model_path, port, os.environ.copy(),
                           args.log_dir, MLX.name, None)
        rt.servers.append(server)
        if not MLX.ready(server):
            raise RuntimeError(f"MLX model server did not become ready; see {server.log_path}")
        MLX.warmup(server, rt.stopping)
        model_id = MLX.model_identity(server)
        rt.lanes = [{"id": model_id, "url": MLX.chat_url(server), "label": label, "lead_label": label,
                     "listed_model": str(model_path), "maker": display_maker(label, "Local"), "port": port, "on_gpu": None}]
        rt.evidence = ["MLX model server"]
        rt.start_guards(args, info["gpu"])
        say(f"{label} is ready with MLX.")
    except BaseException:
        rt.stop()
        raise
    return rt


def companion_args(args, rt, info, adb, serial):
    lead = rt.lanes[0]
    serials = (serial,) if isinstance(serial, str) else serial
    argv = ["--headless", "--always-allow", "--adb", str(adb),
            *(part for value in serials for part in ("--serial", value)),
            "--server", lead["url"], "--model", lead["id"], "--label", safe_label(info["gpu"]),
            *protected_flags(lead["url"])]
    model_backend = getattr(rt, "model_backend", LLAMACPP)
    if model_backend is not LLAMACPP:
        argv += ["--backend", model_backend.name]
    for lane in rt.lanes[1:]:
        label = display_model_label(lane["label"])
        maker = display_maker(label, lane["maker"])
        argv += ["--extra-model", f"{lane['id']}:{label.replace(':', ' ')}:{maker.replace(':', ' ')}",
                 "--model-server", f"{lane['id']}={lane['url']}"]
    return argv + list(args.companion_args)


def print_detect(info, as_json=False):
    if as_json:
        print(json.dumps(info, default=str))
        return
    g = info["gpu"]
    say(f"GPU: {g['name']} ({g['vendor']}, backend {g['backend']}, budget {g['budget_mb']} MB"
        + (f", profile {g['profile']}" if g.get("profile") else "") + ")")
    if g.get("note"):
        say(g["note"])
    say(f"Runtime: {json.dumps(info['runtime'])}")
    say(f"Model: {json.dumps(info['model'])}")
    for extra in info.get("extras", []):
        say(f"Extra: {json.dumps(extra)}")


def selftest() -> int:
    bundled_adb = RESOURCES / "bundled" / "adb" / _exe("adb")
    facts = {"frozen": FROZEN, "python": platform.python_version(), "os": platform.platform(),
             "machine": platform.machine(), "data_dir": str(data_dir()),
             "bundled_adb": str(bundled_adb) if bundled_adb.is_file() else None,
             "bundled_llama": None, "pinned_llama_tag": LLAMA_TAG, "avx": cpu_has_avx(),
             "gpu_hidden_nvidia": hide_nvidia()}
    if bundled_adb.is_file():
        ensure_exec(bundled_adb)
        facts["bundled_adb_version"] = (_run([str(bundled_adb), "version"]) or "").splitlines()[:1]
    llama = find_llama_server(Path("/nonexistent"), which=lambda _: None)
    if llama:
        facts["bundled_llama"] = str(llama)
        env = runtime_env(llama)
        if facts["gpu_hidden_nvidia"]:
            env = hide_nvidia_env(env)
        facts["bundled_llama_probe"] = probe_binary(llama, env)
    pin = pins.NOAVX_VULKAN_MACOS_X64
    if pin:
        archive = bundled_noavx_archive(pin)
        facts["bundled_noavx_vulkan"] = {"name": pin["name"], "present": archive is not None,
                                         "sha256_ok": archive is not None and sha256_file(archive) == pin["sha256"]}
    facts["bundled_llama_archives"] = bundled_llama_archive_facts()
    gpu = detect_gpu()
    facts["gpu"] = {k: gpu.get(k) for k in ("vendor", "name", "backend", "budget_mb", "driver_faked") if k in gpu}
    print(json.dumps(facts, indent=2, default=str))
    return 0


def pause_if_interactive(args, code):
    if FROZEN and not args.no_pause and not args.companion_args and sys.stdin and sys.stdin.isatty():
        try:
            input(f"\nGPU Link stopped (code {code}). Press Return to close this window.")
        except (EOFError, KeyboardInterrupt):
            pass


def main(argv=None) -> int:
    args = arguments(argv)
    if args.hide_nvidia:
        os.environ["OPOS_GPU_LINK_HIDE_NVIDIA"] = "1"
    if args.selftest:
        return selftest()
    if args.e2e:
        import gpu_link_e2e
        return gpu_link_e2e.run(args)
    code = run(args)
    pause_if_interactive(args, code)
    return code


class Terminated(KeyboardInterrupt):
    """SIGTERM (launchd stopping the login agent) unwinds like Ctrl-C so owned servers stop."""


def _raise_terminated(_signum, _frame):
    raise Terminated()


def install_term_handler() -> bool:
    """Turn SIGTERM into Terminated in the main thread. Without this, a SIGTERM during model
    warmup or while waiting for the phone ends Python without cleanup, and the llama-server
    (in its own session) keeps running and holding GPU memory."""
    if threading.current_thread() is not threading.main_thread():
        return False
    signal.signal(signal.SIGTERM, _raise_terminated)
    return True


def setup_error_message(error: Exception, stage: str = "plan", log_dir: Path | None = None) -> str:
    """Give the failed step without exposing paths from unknown errors."""
    message = str(error)
    if message.startswith("No free port in "):
        return "Error: Model ports are busy. Stop a model server using them, then retry."
    if message.startswith("No local model fits"):
        return "Error: No local model fits. Add a model file before running offline."
    if message.startswith(("--mlx-model", "--mlx-python", "MLX model server did not become ready")):
        return f"Error: {message}"
    if "adb not found" in message or "platform-tools download" in message:
        return "Error: USB tools are missing. Install them, then retry."
    if "SHA-256 mismatch" in message or "unpacked files do not match" in message:
        return "Error: A download failed its safety check. Try again."
    if "downloads are disabled" in message:
        return "Error: A model or tool is missing. Add it before running offline."
    if message.startswith(("llama-server did not become ready",
                           "llama-server (CPU fallback) did not become ready")):
        if log_dir is not None:
            return f"Error: Model server did not start. Check logs in {log_dir}, then retry."
        return "Error: Model server did not start. Check its log, then retry."
    if stage == "model":
        return "Error: Model setup stopped. Check the model server log, then retry."
    if stage == "usb":
        return "Error: USB setup stopped. Check the cable and USB tools, then retry."
    if stage == "phone":
        return "Error: Phone connection stopped. Check the cable and USB access, then retry."
    if stage == "link":
        return "Error: GPU Link stopped. Check the phone and model server, then retry."
    return "Error: Could not check this computer. Check its settings, then retry."


def run(args) -> int:
    install_term_handler()
    try:
        info = plan(args)
    except Terminated:
        return 0
    except (OSError, RuntimeError, ValueError) as error:
        say(setup_error_message(error, "plan"))
        return 2
    if args.detect_only:
        print_detect(info, args.json)
        return 0
    if args.prefetch:
        try:
            got = fetch_plan(args, info)
        except (OSError, RuntimeError, ValueError) as error:
            say(setup_error_message(error, "model"))
            return 2
        print_detect(info)
        total = sum(Path(p).stat().st_size for p, _ in got["models"]) if got["models"] else 0
        if info["runtime"]["type"] == MLX.name:
            say("USB tools ready. Using the supplied MLX environment and model directory.")
        else:
            say(f"Prefetch complete: runtime {got['binary']}, adb {got['adb']}, "
                f"{len(got['models'])} model file(s), {total >> 20} MB of models. Everything is SHA-256 verified.")
        return 0
    rt = None
    code = 0
    stage = "model"
    try:
        if info["gpu"].get("note"):
            say(info["gpu"]["note"])
        rt = start_runtime(args, info)
        if args.no_phone:
            stop = threading.Event()
            for sig in (signal.SIGINT, signal.SIGTERM):
                signal.signal(sig, lambda *_: stop.set())

            def log_restart(event):
                if event["status"] == "restarted":
                    for server in rt.servers:
                        if server.alias == event["lane"]:
                            say(model_restart_line(server.process.pid, server.port))
                            break

            rt.listen(log_restart)
            say(NO_PHONE_READY)
            stop.wait()
            code = 0
        else:
            stage = "usb"
            adb = ensure_adb(args.runtime_dir, args.adb, not args.no_download)
            say("USB tools ready.")
            stage = "phone"
            serials = getattr(args, "serials", ())
            serial = serials if len(serials) > 1 else args.serial or wait_for_phone(adb)
            import gpu_link_salad
            import opos_gpu_link
            banner(ready_lines(info["gpu"]["name"], rt.lanes, opos_gpu_link.computer_noun()))
            stage = "link"
            if getattr(rt, "model_backend", LLAMACPP) is LLAMACPP:
                gpu_link_salad.configure(args.runtime_dir, rt.server_binary)
                gpu_link_salad.warm()
            code = opos_gpu_link.main(companion_args(args, rt, info, adb, serial), runtime=rt,
                                      data_dir=args.data_dir, models_dir=args.models_dir)
    except Terminated:
        say("Stopping.")
        code = 0  # a requested stop is clean only if owned servers also stop
    except KeyboardInterrupt:
        code = 130
    except (OSError, RuntimeError, ValueError) as error:
        say(setup_error_message(error, stage, getattr(args, "log_dir", None)))
        code = 2
    finally:
        if rt is not None:
            if args.keep_server:
                rt.stop_supervision()
                rt.drop_key_file()
                rt.key = None
            else:
                try:
                    rt.stop()
                except (OSError, subprocess.SubprocessError):
                    say("Error: Model server did not stop. Check the running server.")
                    code = 2
            os.environ.pop(KEY_ENV, None)
    return code


if __name__ == "__main__":
    raise SystemExit(main())
