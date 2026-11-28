# SPDX-License-Identifier: Apache-2.0
"""GPU detection and memory budgets for GPU Link."""

from __future__ import annotations

import re
import shutil
import subprocess
from pathlib import Path

# ---------------------------------------------------------------- GPU ----


def cpu_has_avx(runner=subprocess.run, system=None) -> bool:
    system = system or setup.platform.system()
    if setup.platform.machine().lower() in ("arm64", "aarch64"):
        return True  # AVX is an x86 feature; Arm builds do not need it
    if system == "Linux":
        try:
            return (
                " avx "
                in " "
                + setup.Path("/proc/cpuinfo")
                .read_text()
                .split("flags", 1)[1]
                .split("\n", 1)[0]
                + " "
            )
        except (OSError, IndexError):
            return True
    if system == "Darwin":
        feats = (setup._run(["sysctl", "-n", "machdep.cpu.features"], runner) or "") + (
            setup._run(["sysctl", "-n", "machdep.cpu.leaf7_features"], runner) or ""
        )
        return "AVX1.0" in feats or "AVX2" in feats
    return True


VENDOR_IDS = {0x10DE: "NVIDIA", 0x1002: "AMD", 0x8086: "Intel"}
NVIDIA_NAME = re.compile(
    r"\b(?:NVIDIA|GeForce|Quadro|Tesla)\b|\b(?:RTX|GTX)(?=\b|\d)", re.I
)
NVIDIA_ICD = re.compile(r"nvidia|nouveau", re.I)
CUDA_DEVICE = re.compile(r"^\s*CUDA\d*\s*:", re.I)
SOFTWARE_GPU = re.compile(r"\b(?:llvmpipe|lavapipe|software|swrast)\b", re.I)
VIRTUAL_GPU = re.compile(
    r"\b(?:VMware|QEMU|virtio|Red Hat|Microsoft Hyper-V|ASPEED|Matrox)\b", re.I
)
VENDOR_NAMES = {
    "NVIDIA": NVIDIA_NAME,
    "AMD": re.compile(
        r"Advanced Micro Devices|\[AMD/ATI\]|\b(?:AMD|ATI|Radeon)\b", re.I
    ),
    "Intel": re.compile(r"\b(?:Intel|Arc)\b", re.I),
}
DISCRETE_NAMES = {
    "AMD": re.compile(
        r"\b(?:Radeon (?:RX|Pro|VII)\b|Radeon (?:R9|R7|HD)\b|Instinct|FirePro\b)", re.I
    ),
    "Intel": re.compile(r"\b(?:Arc|DG1|DG2|Battlemage|BMG|Data Center GPU)\b", re.I),
}
PCI_SLOT = re.compile(r"[\da-f]{4}:[\da-f]{2}:[\da-f]{2}\.[0-7]", re.I)
PCI_GPU = re.compile(
    r"^\s*((?:[\da-f]{4}:)?[\da-f]{2}:[\da-f]{2}\.[0-7])\s+"
    r"(?:VGA|3D|Display)\b[^:]*:\s*(.+)$",
    re.I,
)
DRM_ROOT = Path("/sys/class/drm")


def hide_nvidia(environ=None) -> bool:
    environ = setup.os.environ if environ is None else environ
    return environ.get("OPOS_GPU_LINK_HIDE_NVIDIA", "").strip().lower() in (
        "1",
        "true",
        "yes",
        "on",
    ) or environ.get("CUDA_VISIBLE_DEVICES", "0").strip() in ("", "-1", "NoDevFiles")


def describe_gpu(name):
    """Classify a PCI or Windows display adapter by its reported name."""
    if setup.VIRTUAL_GPU.search(name) or setup.SOFTWARE_GPU.search(name):
        return None
    for vendor, pattern in setup.VENDOR_NAMES.items():
        if pattern.search(name):
            return {
                "vendor": vendor,
                "name": name,
                "discrete": vendor == "NVIDIA"
                or bool(setup.DISCRETE_NAMES[vendor].search(name)),
            }
    return None


def pci_gpus(text):
    for line in text.splitlines():
        match = setup.PCI_GPU.match(line)
        if match:
            slot, name = match.groups()
            gpu = setup.describe_gpu(
                setup.re.sub(
                    r"\s*\(rev [\da-f]+\)\s*$", "", name, flags=setup.re.I
                ).strip()
            )
            if gpu:
                yield slot.lower(), gpu


def parse_lspci(text):
    return [gpu for _, gpu in setup.pci_gpus(text)]


def read_int(path, base=10):
    try:
        return int(path.read_text().strip(), base)
    except (OSError, ValueError):
        return None


def read_drm_cards(drm_root=DRM_ROOT):
    """Read optional memory counters on primary DRM nodes in MiB."""
    cards = []
    try:
        entries = sorted(setup.Path(drm_root).iterdir())
    except OSError:
        return cards
    for entry in entries:
        if not setup.re.fullmatch(r"card[0-9]+", entry.name):
            continue
        device = entry / "device"
        vendor = setup.VENDOR_IDS.get(setup.read_int(device / "vendor", 16))
        if not vendor:
            continue
        try:
            slot = device.resolve().name.lower()
        except (OSError, RuntimeError):
            slot = None
        card = {
            "card": entry.name,
            "vendor": vendor,
            "slot": slot,
            "boot_vga": setup.read_int(device / "boot_vga"),
        }
        for kind in ("vram", "gtt"):
            for field in ("total", "used"):
                value = setup.read_int(device / f"mem_info_{kind}_{field}")
                card[f"{kind}_{field}_mb"] = setup.bytes_to_mb(value)
        cards.append(card)
    return cards


def bytes_to_mb(value):
    try:
        return max(0, int(value) // (1024 * 1024))
    except (TypeError, ValueError, OverflowError):
        return None


def parse_rocm_cards(text):
    try:
        data = setup.json.loads(text)
    except ValueError:
        return {}
    if not isinstance(data, dict):
        return {}
    cards = {}
    for card, fields in data.items():
        if setup.re.fullmatch(r"card[0-9]+", card) and isinstance(fields, dict):
            total = setup.bytes_to_mb(fields.get("VRAM Total Memory (B)"))
            if total is not None:
                cards[card] = {
                    "total_mb": total,
                    "used_mb": setup.bytes_to_mb(
                        fields.get("VRAM Total Used Memory (B)")
                    ),
                }
    return cards


def parse_rocm_smi(text):
    return list(setup.parse_rocm_cards(text).values())


def parse_vulkaninfo_summary(text):
    """Parse physical device records with numeric vendor IDs and short device types."""
    devices = []
    for block in setup.re.split(r"^\s*GPU[0-9]+\s*:", text, flags=setup.re.M)[1:]:
        fields = dict(
            setup.re.findall(
                r"^\s*(deviceName|deviceType|vendorID)\s*=\s*([^\r\n]+)",
                block,
                setup.re.M,
            )
        )
        try:
            devices.append(
                {
                    "name": fields["deviceName"].strip(),
                    "type": fields["deviceType"]
                    .strip()
                    .removeprefix("PHYSICAL_DEVICE_TYPE_"),
                    "vendor_id": int(fields["vendorID"].strip(), 16),
                }
            )
        except (KeyError, ValueError):
            continue
    return devices


def integrated_budget(gtt_mb):
    limits = [setup.IGPU_BUDGET_CAP_MB]
    try:
        match = setup.re.search(
            r"^MemAvailable:\s+(\d+)\s+kB",
            setup.Path("/proc/meminfo").read_text(),
            setup.re.M,
        )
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
        matching = [
            card
            for card in matching
            if not setup.PCI_SLOT.fullmatch(card["slot"] or "")
        ]
    return matching[0] if len(matching) == vendor_count == 1 else {}


def detect_vulkan_gpu(system, runner, which, hidden, drm_root, environ, only="auto"):
    """The best non-NVIDIA (or, without nvidia-smi, any) GPU seen through lspci/sysfs/ROCm/Vulkan/Windows.

    `hidden` (--hide-nvidia) ignores NVIDIA cards and masks its Vulkan driver; `only` ("amd"/"intel") ignores
    NVIDIA cards without masking the driver, so a mixed PC can be tested on its AMD or Intel GPU."""
    if only == "nvidia":
        return setup._forced_unavailable("nvidia")
    drop_nvidia = hidden or only in ("amd", "intel")
    candidates = []
    cards = []
    if system == "Linux":
        # Older callers inject a runner that handles the bare lspci command.
        candidates = list(
            setup.pci_gpus(setup._run([which("lspci") or "lspci"], runner) or "")
        )
        cards = setup.read_drm_cards(setup.DRM_ROOT if drm_root is None else drm_root)
    elif system == "Windows":
        names = (
            setup._run(
                [
                    which("powershell") or "powershell",
                    "-NoProfile",
                    "-Command",
                    "(Get-CimInstance Win32_VideoController).Name",
                ],
                runner,
            )
            or ""
        )
        candidates = [
            (None, gpu)
            for line in names.splitlines()
            if (gpu := setup.describe_gpu(line.strip()))
        ]

    candidates = [
        (slot, gpu)
        for slot, gpu in candidates
        if not (drop_nvidia and gpu["vendor"] == "NVIDIA")
    ]
    vulkan = []
    tool = which("vulkaninfo")
    if tool:
        env = setup.hide_nvidia_env(environ, system=system) if hidden else None
        for device in setup.parse_vulkaninfo_summary(
            setup._run([tool, "--summary"], runner, env=env) or ""
        ):
            vendor = setup.VENDOR_IDS.get(device["vendor_id"])
            if (
                vendor
                and not (hidden and vendor == "NVIDIA")
                and device["type"] in ("DISCRETE_GPU", "INTEGRATED_GPU")
                and not setup.SOFTWARE_GPU.search(device["name"])
                and not setup.VIRTUAL_GPU.search(device["name"])
            ):
                vulkan.append(
                    {
                        "vendor": vendor,
                        "name": device["name"],
                        "discrete": vendor == "NVIDIA"
                        or device["type"] == "DISCRETE_GPU",
                    }
                )
    if not candidates:
        candidates = [
            (None, gpu)
            for gpu in vulkan
            if not (drop_nvidia and gpu["vendor"] == "NVIDIA")
        ]
    if only in ("amd", "intel"):
        candidates = [
            (slot, gpu) for slot, gpu in candidates if gpu["vendor"].lower() == only
        ]
    windows_rows = (
        setup.windows_gpu_memory(runner) if system == "Windows" and candidates else []
    )

    rocm_cards = {}
    if system == "Linux" and any(gpu["vendor"] == "AMD" for _, gpu in candidates):
        tool = which("rocm-smi")
        if tool:
            rocm_cards = setup.parse_rocm_cards(
                setup._run([tool, "--showmeminfo", "vram", "--json"], runner) or ""
            )

    results = []
    for slot, gpu in candidates:
        vendor = gpu["vendor"]
        vendor_count = sum(other["vendor"] == vendor for _, other in candidates)
        peers = [other for other in vulkan if other["vendor"] == vendor]
        # A unique vendor match can classify a differently named PCI device.
        classified = next(
            (other for other in peers if other["name"].lower() in gpu["name"].lower()),
            None,
        )
        if not classified and len(peers) == vendor_count == 1:
            classified = peers[0]
        integrated = not (classified or gpu)["discrete"]
        card = setup.card_for_gpu(cards, gpu, slot, vendor_count)
        rocm = rocm_cards.get(card.get("card")) if vendor == "AMD" else None
        if (
            vendor == "AMD"
            and rocm is None
            and not card
            and vendor_count == len(rocm_cards) == 1
            and sum(card["vendor"] == "AMD" for card in cards) <= 1
        ):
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
            row = setup.match_adapter(windows_rows, gpu["name"])
            if (
                row
                and row["total_mb"] >= setup.MIN_MEASURED_VRAM_MB
                and row.get("used_mb") is not None
            ):
                total, used, source = (
                    row["total_mb"],
                    row["used_mb"],
                    row.get("source", "windows-gpu-counters"),
                )
        free = max(0, total - (used or 0)) if total is not None else None
        measured_windows = system == "Windows" and source == "windows-gpu-counters"
        budget = (
            setup.integrated_budget(card.get("gtt_total_mb"))
            if integrated and not measured_windows
            else 3500
            if free is None
            else max(0, free - setup.VRAM_MARGIN_MB)
        )
        if vendor == "NVIDIA":
            budget = 3500  # no nvidia-smi measurements for this path
        result = {
            "vendor": vendor,
            "name": gpu["name"],
            "total_mb": total,
            "free_mb": free,
            "driver": "",
            "backend": "vulkan",
            "budget_mb": budget,
            "integrated": integrated,
            "rocm": bool(rocm),
            "vram_source": source,
        }
        if source != "assumed":
            result["memory_source"] = source
        if card:
            result["drm_card"] = card["card"]
        results.append(result)
    if only in ("amd", "intel"):
        results = [gpu for gpu in results if gpu["vendor"].lower() == only]
    if results:
        best = max(
            results, key=lambda gpu: (not gpu["integrated"], gpu["total_mb"] or 0)
        )
        if best["vendor"] != "NVIDIA" and any(
            gpu["vendor"] == "NVIDIA" for gpu in results + vulkan
        ):
            best["nvidia_present"] = True
        if only in ("amd", "intel"):
            best["forced"] = only
        return best
    if only != "auto":
        return setup._forced_unavailable(only)
    return {
        "vendor": "none",
        "name": "CPU only",
        "total_mb": None,
        "free_mb": None,
        "driver": "",
        "backend": "cpu",
        "budget_mb": setup.CPU_BUDGET_MB,
    }


def normalize_gpu_choice(value) -> str:
    value = (value or "auto").strip().lower()
    return value if value in setup.GPU_CHOICES else "auto"


def fake_driver_version(environ=None):
    """Test hook: OPOS_GPU_LINK_FAKE_NVIDIA_DRIVER=551.61 makes detect_gpu behave as if that driver is installed.
    Only digits and dots are accepted; anything else is ignored. The real driver is never changed."""
    environ = setup.os.environ if environ is None else environ
    value = (environ.get(setup.FAKE_DRIVER_ENV) or "").strip()
    return value if setup.re.fullmatch(r"\d{1,4}(\.\d{1,4}){0,2}", value) else None


def _vulkan_gpu(vendor, name, memory=None):
    """A Vulkan-backend GPU. `memory` is a measured {total_mb, used_mb} (Windows/Linux) or None.

    With a measured dedicated size the budget is the memory that is really free minus the usual margin, like
    NVIDIA. Without a measurement (or on an iGPU) the old fixed 3.5 GB is kept."""
    gpu = {
        "vendor": vendor,
        "name": name,
        "total_mb": None,
        "free_mb": None,
        "driver": "",
        "backend": "vulkan",
        "budget_mb": 3500,
    }
    if (
        memory
        and (memory.get("total_mb") or 0) >= setup.MIN_MEASURED_VRAM_MB
        and memory.get("used_mb") is not None
    ):
        free = max(0, memory["total_mb"] - memory["used_mb"])
        gpu.update(
            total_mb=memory["total_mb"],
            free_mb=free,
            budget_mb=max(0, free - setup.VRAM_MARGIN_MB),
            memory_source=memory.get("source", "measured"),
        )
    return gpu


def _detect_mac(runner, machine, hidden=False):
    """Apple Silicon (Metal), an AMD/Intel GPU in an Intel Mac (Metal), or the CPU."""
    mem = setup._run(["sysctl", "-n", "hw.memsize"], runner)
    total_mb = (
        int(mem.strip()) // (1024 * 1024) if mem and mem.strip().isdigit() else 8192
    )
    brand = (
        setup._run(["sysctl", "-n", "machdep.cpu.brand_string"], runner) or "Mac"
    ).strip()
    if machine in ("arm64", "aarch64"):
        # Metal's default working-set limit is ~2/3 (<=36 GB) to 3/4 of RAM;
        # keep headroom for macOS and the apps already running.
        budget = int(total_mb * (0.60 if total_mb <= 36864 else 0.70)) - 1024
        return {
            "vendor": "Apple",
            "name": brand or "Apple GPU",
            "total_mb": total_mb,
            "free_mb": None,
            "driver": "",
            "backend": "metal",
            "budget_mb": max(0, budget),
        }
    sp = setup._run(["system_profiler", "SPDisplaysDataType"], runner, timeout=20) or ""
    if hidden:
        blocks = setup.re.split(r"(?=^[ \t]*Chipset Model:)", sp, flags=setup.re.M)
        sp = "".join(
            block
            for block in blocks
            if not setup.NVIDIA_NAME.search(block.partition("\n")[0])
        )
    chip = setup.re.search(r"Chipset Model:\s*(.+)", sp)
    vram = setup.re.search(r"VRAM[^:]*:\s*(\d+)\s*(GB|MB)", sp)
    if chip and vram:
        vram_mb = int(vram.group(1)) * (1024 if vram.group(2) == "GB" else 1)
        name = chip.group(1).strip()
        if "AMD" in name or "Radeon" in name:
            return {
                "vendor": "AMD",
                "name": name,
                "total_mb": vram_mb,
                "free_mb": None,
                "driver": "",
                "backend": "metal",
                "budget_mb": max(0, vram_mb - 1500),
                "cpu": brand,
            }
        # An Intel iGPU (about 1.5 GB of shared memory) or an old NVIDIA card: no Metal path of ours has been
        # verified on them, and the VRAM budget would be ~0, so answer on the CPU like any computer without a GPU.
        return {
            "vendor": "Intel Mac GPU",
            "name": name,
            "total_mb": vram_mb,
            "free_mb": None,
            "driver": "",
            "backend": "cpu",
            "budget_mb": setup.CPU_BUDGET_MB,
            "cpu": brand,
            "note": f"{name}: GPU Link has not verified this GPU on a Mac; using the CPU",
        }
    return {
        "vendor": "Intel Mac",
        "name": brand,
        "total_mb": total_mb,
        "free_mb": None,
        "driver": "",
        "backend": "cpu",
        "budget_mb": max(0, total_mb // 3),
    }


def _forced_unavailable(only):
    """A vendor was requested with --gpu but this computer has none: use the CPU rather than another GPU."""
    label = {"amd": "AMD", "intel": "Intel", "nvidia": "NVIDIA"}.get(only, only)
    return {
        "vendor": "none",
        "name": f"CPU only (no {label} GPU found)",
        "total_mb": None,
        "free_mb": None,
        "driver": "",
        "backend": "cpu",
        "budget_mb": 2000,
        "forced": only,
    }


def detect_gpu(
    runner=subprocess.run,
    system=None,
    machine=None,
    which=shutil.which,
    only=None,
    environ=None,
    drm_root=None,
):
    """Return {vendor, name, total_mb, free_mb, driver, backend, budget_mb}.

    `only` (or OPOS_GPU_LINK_GPU / --gpu) restricts detection to one vendor: "amd" and "intel" ignore a
    present NVIDIA card (so the Vulkan path can be used and tested on a mixed PC), "nvidia" ignores the
    others, "cpu" uses no GPU. "auto" prefers NVIDIA, then Apple/AMD/Intel as before.

    --hide-nvidia (OPOS_GPU_LINK_HIDE_NVIDIA, or CUDA_VISIBLE_DEVICES="") is separate: it pretends there is no
    NVIDIA card at all (nvidia-smi, PCI, Vulkan driver) and works together with `only`."""
    system = system or setup.platform.system()
    machine = (machine or setup.platform.machine()).lower()
    environ = setup.os.environ if environ is None else environ
    only = setup.normalize_gpu_choice(
        only if only is not None else environ.get(setup.GPU_ENV)
    )
    hidden = setup.hide_nvidia(environ)
    visibility = {"nvidia_hidden": True} if hidden else {}
    if only == "cpu":
        return {
            "vendor": "none",
            "name": "CPU only (forced)",
            "total_mb": None,
            "free_mb": None,
            "driver": "",
            "backend": "cpu",
            "budget_mb": setup.CPU_BUDGET_MB,
            "forced": "cpu",
            **visibility,
        }
    smi = (
        which("nvidia-smi")
        if only in ("auto", "nvidia") and system != "Darwin" and not hidden
        else None
    )
    if (
        smi is None
        and system == "Windows"
        and only in ("auto", "nvidia")
        and not hidden
    ):
        candidate = (
            setup.Path(
                environ.get("SystemRoot")
                or setup.os.environ.get("SystemRoot", r"C:\Windows")
            )
            / "System32"
            / "nvidia-smi.exe"
        )
        smi = str(candidate) if candidate.exists() else None
    if smi:
        out = setup._run(
            [
                smi,
                "--query-gpu=name,memory.total,memory.free,driver_version",
                "--format=csv,noheader,nounits",
            ],
            runner,
        )
        rows = [r for r in (out or "").splitlines() if r.count(",") >= 3]
        best = None
        for row in rows:
            name, total, free, driver = [f.strip() for f in row.split(",")[:4]]
            try:
                total_mb, free_mb = int(float(total)), int(float(free))
            except (ValueError, OverflowError):
                continue
            if best is None or free_mb > best["free_mb"]:
                best = {
                    "vendor": "NVIDIA",
                    "name": name,
                    "total_mb": total_mb,
                    "free_mb": free_mb,
                    "driver": driver,
                    "backend": "cuda",
                    "system": system,
                }
        if best:
            fake = setup.fake_driver_version(environ)
            if fake:
                best["driver_real"], best["driver"], best["driver_faked"] = (
                    best["driver"],
                    fake,
                    True,
                )
            best["cuda_variant"] = setup.cuda_variant(system, best["driver"])
            if best["cuda_variant"] is None:
                best["backend"] = "vulkan"
            best["budget_mb"] = max(0, best["free_mb"] - setup.VRAM_MARGIN_MB)
            if only == "nvidia":
                best["forced"] = "nvidia"
            return best
    if system == "Darwin" and only != "auto":
        # macOS has Apple GPUs (Metal) and, on old Intel Macs, an AMD card: only "amd" can match, via the branch below.
        result = setup._detect_mac(runner, machine, hidden) if only == "amd" else None
        if result and result["vendor"] == "AMD":
            result["forced"] = only
            return result
        return setup._forced_unavailable(only)
    if system == "Darwin":
        return setup._detect_mac(runner, machine, hidden) | visibility
    return (
        setup.detect_vulkan_gpu(system, runner, which, hidden, drm_root, environ, only)
        | visibility
    )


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
    out = (
        setup._run(
            ["powershell", "-NoProfile", "-Command", setup.WINDOWS_GPU_MEMORY_SCRIPT],
            runner,
            timeout=30,
        )
        or ""
    )
    start = out.find("[")
    if start < 0:
        return []
    try:
        rows = setup.json.loads(out[start : out.rindex("]") + 1])
    except ValueError:
        return []
    result = []
    for row in rows if isinstance(rows, list) else []:
        try:
            result.append(
                {
                    "name": str(row["name"]),
                    "total_mb": int(row["total_mb"]),
                    "used_mb": int(row["used_mb"]),
                    "source": "windows-gpu-counters",
                }
            )
        except (KeyError, TypeError, ValueError):
            continue
    return result


def _name_key(name: str) -> str:
    return setup.re.sub(
        r"[^a-z0-9]", "", setup.re.sub(r"\((?:r|tm)\)", "", (name or "").lower())
    )


def match_adapter(rows, name):
    """The one row whose adapter name is `name` (ignoring case, punctuation and (R)/(TM)); None if there is no
    match or several (two identical cards cannot be told apart by name, so no measurement is better than a guess)."""
    key = setup._name_key(name)
    hits = [
        row
        for row in rows
        if key
        and setup._name_key(row.get("name"))
        and (key in setup._name_key(row["name"]) or setup._name_key(row["name"]) in key)
    ]
    return hits[0] if len(hits) == 1 else None


def linux_amd_memory(drm_root="/sys/class/drm"):
    """Dedicated VRAM of the AMD GPU with the most memory (the discrete card, not an iGPU carve-out), from
    amdgpu's sysfs files, or None. lspci names are not mapped to sysfs cards, so the biggest card is assumed."""
    root = setup.Path(drm_root)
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
        row = {
            "total_mb": total // (1024 * 1024),
            "used_mb": used // (1024 * 1024),
            "source": "amdgpu-sysfs",
        }
        if best is None or row["total_mb"] > best["total_mb"]:
            best = row
    return best


def vendor_memory(vendor, name, runner=subprocess.run, system=None):
    """Measured {total_mb, used_mb} for a non-NVIDIA GPU, or None when this OS cannot say."""
    system = system or setup.platform.system()
    if system == "Windows":
        return setup.match_adapter(setup.windows_gpu_memory(runner), name)
    if system == "Linux" and vendor == "AMD":
        return setup.linux_amd_memory()
    return None


def vram_used_mb(gpu, runner=subprocess.run):
    """Dedicated VRAM currently in use on the chosen GPU (MiB), or None if it cannot be measured here."""
    if gpu.get("vendor") == "NVIDIA":
        return setup.nvidia_total_used_mb(runner)
    if gpu.get("backend") == "vulkan":
        if setup.platform.system() == "Linux" and gpu.get("vendor") == "AMD":
            used = setup.gpu_memory_used_mb(
                gpu, runner
            )  # the exact DRM card detect_gpu chose, GTT included for an iGPU
            if used is not None or gpu.get("drm_card"):
                return used
        memory = setup.vendor_memory(gpu.get("vendor"), gpu.get("name"), runner)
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
        return (
            "ubuntu-cuda-12.8-x64"
            if major >= setup.LINUX_CUDA_12_8_MIN_DRIVER
            else None
        )
    if system == "Windows":
        if major >= 580:
            return "win-cuda-13.5-x64"
        return "win-cuda-12.4-x64" if major >= setup.CUDA_12_4_MIN_DRIVER else None
    return None


def moltenvk_env(env, system=None, home=None, binary=None):
    """Point the Vulkan loader at MoltenVK when the caller has not set up Vulkan themselves; without it
    llama.cpp lists no GPU and silently uses the CPU. The MoltenVK that ships next to our own no-AVX build
    (<runtime>/share/vulkan/icd.d, see ensure_noavx_vulkan) wins over the LunarG SDK in ~/VulkanSDK/macOS."""
    system = system or setup.platform.system()
    if system != "Darwin" or env.get("VK_ICD_FILENAMES") or env.get("VK_DRIVER_FILES"):
        return env
    roots = []
    if binary is not None:
        roots.append(setup.Path(binary).resolve().parent.parent)
    roots.append(setup.Path(home or setup.Path.home()) / "VulkanSDK" / "macOS")
    for root in roots:
        icd = root / "share" / "vulkan" / "icd.d" / "MoltenVK_icd.json"
        if icd.is_file():
            env = dict(env)
            env["VK_ICD_FILENAMES"] = env["VK_DRIVER_FILES"] = str(icd)
            lib = str(root / "lib")
            env["DYLD_LIBRARY_PATH"] = lib + (
                setup.os.pathsep + env["DYLD_LIBRARY_PATH"]
                if env.get("DYLD_LIBRARY_PATH")
                else ""
            )
            return env
    return env


if "setup" not in globals():
    if __package__:
        from . import gpu_link_autosetup as setup
    else:
        import gpu_link_autosetup as setup
