# SPDX-License-Identifier: Apache-2.0
"""Model selection, cache management, and setup planning for GPU Link."""

from __future__ import annotations

import re
import subprocess
from pathlib import Path

if __package__:
    from .gpu_link_setup_defaults import CTX, MAX_EXTRAS
else:
    from gpu_link_setup_defaults import CTX, MAX_EXTRAS

# NVIDIA first: "Llama-3.1-Nemotron" and "Nemotron-3.5-Bolt" (post-trained from Gemma 4) are NVIDIA models.
MAKERS = (
    ("nemotron", "NVIDIA"),
    ("aceinstruct", "NVIDIA"),
    ("minitron", "NVIDIA"),
    ("gemma", "Google"),
    ("qwen", "Qwen"),
    ("llama", "Meta"),
    ("mistral", "Mistral AI"),
    ("phi", "Microsoft"),
    ("lfm", "Liquid AI"),
    ("smollm", "Hugging Face"),
    ("granite", "IBM"),
    ("deepseek", "DeepSeek"),
    ("glm", "Z.ai"),
)
SKIP_GGUF = re.compile(
    r"(mmproj|embed|rerank|vocab|clip|whisper|-0000[2-9]-of-|dflash|draft|eagle|speculat)",
    re.I,
)
# Coder / math / tool-tuned models are poor demo answerers for general questions.
CODER = re.compile(
    r"(coder|codestral|codegemma|codellama|starcoder|devstral|[-_.]code[-_.]|math|prover)",
    re.I,
)


def estimate_params_b(name: str):
    match = setup.re.search(r"(\d+(?:\.\d+)?)\s*[bB](?![a-z])", name.replace("_", "-"))
    if not match:
        return None
    try:
        value = float(match.group(1))
    except ValueError:
        return None
    return value if 0.1 <= value <= 1000 else None


def is_coder(name: str) -> bool:
    return bool(setup.CODER.search(name))


def choose_server_model(backend, budget_mb):
    """Pick a chat model from an existing server's list, preferring a fit and chat over coder."""
    models = [m for m in backend.get("models", []) if not setup.SKIP_GGUF.search(m)]
    chat = [m for m in models if not setup.is_coder(m)]
    models = chat or models
    if not models:
        return None
    sized = []
    for model in models:
        params = setup.estimate_params_b(model)
        need = int(params * 620 + 1200) if params else None  # ~Q4 + cache
        sized.append((model, params, need))
    fits = [s for s in sized if s[2] is not None and s[2] <= budget_mb]
    if fits:
        return max(fits, key=lambda s: s[1])[0]
    unknown = [s for s in sized if s[2] is None]
    return (unknown or sorted(sized, key=lambda s: s[1] or 0))[0][0]


# -------------------------------------------------------------- models ----


def model_dirs(home=None, here=None):
    home = setup.Path(home or setup.Path.home())
    here = setup.Path(here or setup.data_dir())
    dirs = [
        here / "models",
        home / ".lmstudio" / "models",
        home / ".cache" / "lm-studio" / "models",
        home / ".cache" / "llama.cpp",
        home / "models",
        home / "Models",
    ]
    if not setup.FROZEN:
        dirs.insert(1, setup.HERE.parent / "models")
    extra = setup.os.environ.get("OPOS_GPU_LINK_MODELS_DIR")
    if extra:
        dirs.insert(0, setup.Path(extra))
    local = setup.os.environ.get("LOCALAPPDATA")
    if local:
        dirs.append(setup.Path(local) / "llama.cpp")
    return dirs


def maker_of(name: str) -> str:
    low = name.lower()
    for key, maker in setup.MAKERS:
        if key in low:
            return maker
    return "Local"


_LFM2_DISPLAY = re.compile(
    r"(?<![a-z0-9])lfm2(?:[-_ ](\d+(?:[._]\d+)?[bm]))?(?![a-z0-9]|\.\d)", re.I
)


def display_model_label(name: str) -> str:
    """Use the show names for known files; leave every other model alone."""
    candidate, separator, failed = name.partition(" (fallback for ")
    if setup.re.search(
        r"(?i)(?<![a-z0-9])nemotron[-_. ]*3[._ ]5[-_. ]*bolt(?![a-z0-9])", candidate
    ):
        return "Nemotron 3.5 Bolt"
    lfm = setup._LFM2_DISPLAY.search(candidate)
    if lfm:
        size = lfm.group(1)
        if size:
            return f"LFM2 {size.replace('_', '.').upper()} (baseline)"
        return "LFM2 (baseline)"
    if setup.re.search(
        r"(?i)(?<![a-z0-9])qwen[-_. ]*3[._ ]5[-_. ]*2b(?![a-z0-9])", candidate
    ):
        return "Qwen3.5-2B"
    if setup.re.search(
        r"(?i)(?<![a-z0-9])granite[-_. ]*4[._ ]1[-_. ]*3b(?![a-z0-9])", candidate
    ):
        return "Granite 4.1 3B"
    if separator and failed.endswith(")"):
        original = failed[:-1]
        shown = setup.display_model_label(original)
        if shown != original:
            return f"{candidate} (fallback for {shown})"
    return name


def display_maker(name: str, maker: str) -> str:
    """Show the agreed maker without changing model selection metadata."""
    shown = setup.display_model_label(name)
    if shown == "Nemotron 3.5 Bolt":
        return "NVIDIA"
    primary = name.split(" (fallback for ", 1)[0]
    if setup._LFM2_DISPLAY.search(primary):
        return "Liquid AI"
    if shown == "Qwen3.5-2B":
        return "Qwen (Alibaba)"
    if shown == "Granite 4.1 3B":
        return "IBM"
    if maker == "Qwen" or maker == "Qwen (Alibaba)":
        return "Qwen (Alibaba)"
    if maker == "IBM" or "granite" in name.split(" (fallback for ", 1)[0].lower():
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
        cleaned = setup.re.sub(r"\s+", " ", cleaned).strip()[:64]
        if cleaned:
            return setup.display_model_label(cleaned)[:64].rstrip()
    return None


def label_of(name: str) -> str:
    stem = setup.re.sub(r"(?i)\.gguf$", "", name)
    stem = setup.re.sub(r"(?i)[-_.](q\d\w*|f16|bf16|ud|gguf)\b", "", stem)
    stem = setup.re.sub(r"[^A-Za-z0-9. -]", " ", stem.replace("_", " "))
    return setup.display_model_label(
        setup.re.sub(r"\s+", " ", stem).strip()[:40] or "Local model"
    )


def scan_local_ggufs(dirs, max_depth=5):
    found, seen = [], set()
    for root in dirs:
        root = setup.Path(root)
        if not root.is_dir():
            continue
        base_depth = len(root.parts)
        for dirpath, dirnames, filenames in setup.os.walk(root, followlinks=True):
            if len(setup.Path(dirpath).parts) - base_depth >= max_depth:
                dirnames[:] = []
            for name in filenames:
                if not name.lower().endswith(".gguf") or setup.SKIP_GGUF.search(name):
                    continue
                path = setup.Path(dirpath) / name
                try:
                    real = path.resolve()
                    size = real.stat().st_size
                except OSError:
                    continue
                if real in seen or size < 200 * 1024 * 1024:
                    continue
                seen.add(real)
                found.append(
                    {
                        "path": str(path),
                        "size_mb": size // (1024 * 1024),
                        "name": name,
                        "label": setup.label_of(name),
                        "maker": setup.maker_of(name),
                    }
                )
    return found


# ------------------------------------------------- RX 580 / old Mac profile ----
# Measured on a Mac Pro 5,1 (Intel Mac, RX 580 8 GB, MoltenVK, macOS Monterey): Vulkan with default settings
# returns blank or junk text for Gemma 3 / Qwen3 / any Q4-Q6 K-quant, and junk with flash attention on "auto".
# What does answer correctly on that GPU: Q8_0 files of Qwen2.5 and Llama 3.2 with flash attention OFF
# (about 3x the CPU speed). So on such a Mac we only choose those and add "-fa off".
PROFILE_RX580 = "rx580-old-mac"
RX580_GPU = re.compile(
    r"\bRX\s*(?:4[4-9]0|5[4-9]0)\b", re.I
)  # Polaris: RX 460-490, 540-590
RX580_LOCAL_OK = re.compile(r"(?=.*(?:qwen2\.?5|llama[-_ ]?3\.[12]))(?=.*q8_0)", re.I)


def gpu_profile(gpu, system=None, machine=None, environ=None):
    """Name of the quirk profile for this GPU, or None. OPOS_GPU_LINK_PROFILE=rx580 forces it, =none disables."""
    environ = setup.os.environ if environ is None else environ
    forced = (environ.get("OPOS_GPU_LINK_PROFILE") or "").strip().lower()
    if forced in ("none", "off", "0"):
        return None
    if forced in ("rx580", setup.PROFILE_RX580):
        return setup.PROFILE_RX580
    system = system or setup.platform.system()
    machine = (machine or setup.platform.machine()).lower()
    if (
        system == "Darwin"
        and machine in ("x86_64", "amd64")
        and gpu.get("vendor") == "AMD"
        and setup.RX580_GPU.search(gpu.get("name") or "")
    ):
        return setup.PROFILE_RX580
    return None


def profile_catalog(profile, role):
    if profile == setup.PROFILE_RX580:
        return tuple(
            setup.catalog_entry(r) for r in setup.pins.RX580_MODELS if r["role"] == role
        )
    return None


def profile_local_ok(profile, local):
    """Local files the profile trusts (others are known to give blank/junk text on that GPU)."""
    if profile == setup.PROFILE_RX580:
        return [m for m in local if setup.RX580_LOCAL_OK.search(m["name"])]
    return list(local)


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
    catalog = (
        tuple(catalog)
        if catalog is not None
        else tuple(
            setup.catalog_entry(r) for r in setup.pins.MODELS if r["role"] == "main"
        )
    )
    every_local = list(local)
    if prefer:
        for entry in every_local:
            if prefer.lower() in entry["name"].lower() or prefer == entry["path"]:
                return "local", entry
    chat_local = [m for m in every_local if not setup.is_coder(m["name"])]
    local = chat_local
    if max_mb:
        local = [m for m in local if m["size_mb"] <= max_mb]
        catalog = tuple(c for c in catalog if c["size_mb"] <= max_mb) or catalog[-1:]
    fits = [m for m in local if setup.need_mb(m["size_mb"]) <= budget_mb]
    best_catalog = next(
        (c for c in catalog if setup.need_mb(c["size_mb"]) <= budget_mb), None
    )
    if fits:
        best_local = max(fits, key=lambda m: m["size_mb"])
        # Prefer a local file unless the catalog one is much bigger (better demo).
        if (
            best_catalog is None
            or best_local["size_mb"] >= best_catalog["size_mb"] * 0.5
        ):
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
    catalog = (
        tuple(catalog)
        if catalog is not None
        else tuple(
            setup.catalog_entry(r) for r in setup.pins.MODELS if r["role"] == "extra"
        )
    )
    main_maker = main.get("maker") or setup.maker_of(main.get("name", ""))
    main_path = main.get("path")
    cands = [
        dict(m, choice="local")
        for m in local
        if not setup.is_coder(m["name"]) and m.get("path") != main_path
    ]
    cands += [dict(c, choice="download") for c in catalog]
    cands = [c for c in cands if c["size_mb"] <= main["size_mb"] * 1.1]
    cands.sort(
        key=lambda c: (c["choice"] != "local", -c["size_mb"])
    )  # no download if a local file will do

    def _maker(cand):
        return cand.get("maker") or setup.maker_of(cand["name"])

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
            extra_need = setup.need_mb(cand["size_mb"])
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
        return (
            len(combo),
            sum(1 for c in combo if c.get("choice") == "local"),
            sum(c["size_mb"] for c in combo),
        )

    best = max(feasible, key=score)
    return sorted(best, key=lambda c: (c["choice"] != "local", -c["size_mb"]))


def _model_copy_marker(path: Path) -> Path:
    return path.with_name(path.name + ".opos-copy")


def _model_copy_receipt(path: Path, digest: str) -> str:
    stat = path.stat()
    return f"{digest} {stat.st_dev} {stat.st_ino} {stat.st_size} {stat.st_mtime_ns}\n"


def model_cache_is_inside_data_dir(data_dir: Path, models_dir: Path) -> bool:
    """True when models_dir is a real subdirectory of the companion data directory."""
    try:
        data_dir, models_dir = setup.Path(data_dir), setup.Path(models_dir)
        cache, home = models_dir.resolve(), data_dir.resolve()
    except (OSError, RuntimeError):
        return False
    return not models_dir.is_symlink() and cache != home and cache.is_relative_to(home)


def remove_model_copies(data_dir: Path, models_dir: Path) -> int:
    """Remove only marked downloads in the companion's own model cache."""
    data_dir, models_dir = setup.Path(data_dir), setup.Path(models_dir)
    if not setup.model_cache_is_inside_data_dir(data_dir, models_dir):
        raise ValueError("Model cache must be inside the companion data directory")
    cache = models_dir.resolve()
    if not cache.exists():
        return 0
    removed = 0
    for marker in cache.glob("*.gguf.opos-copy"):
        model = marker.with_name(marker.name[: -len(".opos-copy")])
        if (
            marker.is_symlink()
            or not marker.is_file()
            or model.is_symlink()
            or not model.is_file()
        ):
            continue
        try:
            if marker.stat().st_size > 256:
                continue
            receipt = marker.read_text(encoding="ascii")
        except (OSError, UnicodeError):
            continue
        try:
            digest = receipt.split(" ", 1)[0]
            if (
                not setup.re.fullmatch(r"[0-9a-f]{64}", digest)
                or receipt != setup._model_copy_receipt(model, digest)
                or setup.sha256_file(model) != digest
            ):
                continue
            model.unlink()
            removed += 1
            marker.unlink()
            sidecar = setup._sidecar(model)
            if sidecar.is_file() and not sidecar.is_symlink():
                sidecar.unlink()
        except OSError as error:
            copy_word = "copy" if removed == 1 else "copies"
            raise RuntimeError(
                f"Removed {removed} model {copy_word} from {cache}; cleanup could not be completed"
            ) from error
    return removed


def ensure_model(choice, entry, models_dir: Path, allow_download=True):
    if choice == "local":
        return setup.Path(entry["path"]), entry.get("label") or entry["name"]
    if not allow_download:
        raise RuntimeError(
            "No local model fits and downloads are disabled (--no-download)"
        )
    url = f"https://huggingface.co/{entry['repo']}/resolve/main/{entry['file']}"
    return setup.download(
        url,
        models_dir / entry["file"],
        entry["label"],
        entry["sha256"],
        entry["size"],
        mark_model_copy=True,
    ), entry["label"]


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
        roots.append(setup.Path(models_dir))
    model_path = getattr(args, "model_path", None)
    if model_path:
        path = setup.Path(model_path)
        if path.is_file():
            roots.append(path.parent)
        elif path.is_dir():
            roots.append(path)
    roots.extend(setup.model_dirs(here=getattr(args, "data_dir", None)))
    seen, out = set(), []
    for root in roots:
        try:
            key = str(setup.Path(root).resolve())
        except OSError:
            key = str(setup.Path(root))
        if key not in seen:
            seen.add(key)
            out.append(setup.Path(root))
    return out


def _offline_choice(args):
    """True when --offline (or $OPOS_GPU_LINK_OFFLINE) is on. --no-download alone is not enough:
    start_runtime still records a catalog choice and then refuses the fetch."""
    return bool(getattr(args, "offline", False) or setup.is_offline())


def choose_models(args, gpu, profile):
    local = setup.scan_local_ggufs(setup.scan_roots(args))
    if profile and not args.model_path:
        local = setup.profile_local_ok(
            profile, local
        )  # --model-path still lets you pick anything
    max_mb = None if args.budget_mb is not None else setup.DEMO_MAX_MB
    catalog = setup.profile_catalog(profile, "main")
    # Offline / --no-download cannot fetch the catalog. If any scanned local exists,
    # pass an empty catalog so pick_model will not prefer a download over that file.
    if setup._offline_choice(args) and local:
        catalog = ()
    choice, entry = setup.pick_model(
        gpu["budget_mb"], local, catalog=catalog, prefer=args.model_path, max_mb=max_mb
    )
    keep = (
        "path",
        "name",
        "size_mb",
        "label",
        "file",
        "maker",
        "repo",
        "size",
        "sha256",
    )
    model = {
        "choice": choice,
        **{k: entry[k] for k in entry if k in keep},
        "maker": entry.get("maker") or setup.maker_of(entry.get("name", "")),
        "need_mb": setup.need_mb(entry["size_mb"]),
        "local_found": len(local),
    }
    extras = []
    if gpu["backend"] != "cpu" and not args.no_extras:
        left = gpu["budget_mb"] - setup.need_mb(entry["size_mb"])
        for extra in setup.pick_extras(
            left,
            model,
            local,
            catalog=setup.profile_catalog(profile, "extra"),
            limit=args.extras,
        ):
            extras.append(
                {k: extra[k] for k in extra if k in keep + ("choice",)}
                | {"need_mb": setup.need_mb(extra["size_mb"])}
            )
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
            if driver_major < setup.CUDA_12_4_MIN_DRIVER:
                notes.append("NVIDIA driver older than CUDA 12.4; using Vulkan")
            elif (
                gpu.get("system") == "Linux"
                and driver_major < setup.LINUX_CUDA_12_8_MIN_DRIVER
            ):
                notes.append(
                    "NVIDIA driver too old for the Linux CUDA 12.8 build; using Vulkan"
                )
    elif (
        gpu["backend"] == "vulkan"
        and gpu["vendor"] != "NVIDIA"
        and not gpu.get("nvidia_present")
    ):
        notes.append("No NVIDIA GPU detected, using Vulkan")
    elif gpu["vendor"] == "none":
        notes.append("No usable GPU detected, using the CPU")
    if gpu.get("integrated"):
        notes.append("integrated GPU shares system memory, small model chosen")
    return "; ".join(notes)


def plan(args, runner=subprocess.run):
    """Detect everything without loading a model. Returns a dict (also --detect-only)."""
    gpu = setup.detect_gpu(runner, only=getattr(args, "gpu", None))
    if args.budget_mb is not None:
        gpu["budget_mb"] = args.budget_mb
    gpu["note"] = setup.gpu_note(gpu)
    profile = setup.gpu_profile(gpu)
    if profile:
        gpu["profile"] = profile
    elif setup.no_avx_mac_without_profile(gpu):
        # e.g. a Mac Pro 5,1 with another GPU: the official llama.cpp cannot start there, and the GPU is unverified.
        # Use the bundled no-AVX build on the CPU with a small model rather than a download that cannot run.
        was_gpu = gpu["backend"] != "cpu"
        gpu.update(
            backend="cpu",
            budget_mb=setup.CPU_BUDGET_MB if args.budget_mb is None else args.budget_mb,
            noavx_cpu=True,
        )
        if was_gpu:
            gpu["note"] = (
                f"This Mac's CPU has no AVX and {gpu['name']} is not a GPU that GPU Link has verified on it; "
                "using the CPU with a smaller model"
            )
    result = {"gpu": gpu, "existing": [], "runtime": None, "model": None, "extras": []}
    if not args.own_server:
        result["existing"] = setup.find_existing_servers(args.strict_ports, runner)
    if result["existing"] and not args.own_server:
        backend = result["existing"][0]
        result["runtime"] = {
            "type": "existing",
            "url": backend["url"],
            "kind": backend["kind"],
        }
        result["model"] = {"id": setup.choose_server_model(backend, gpu["budget_mb"])}
        return result
    binary = setup.find_llama_server(args.runtime_dir, gpu=gpu)
    result["runtime"] = {
        "type": "llama-server",
        "binary": str(binary) if binary else None,
        "download": binary is None,
        "asset": setup.llama_asset(
            setup.platform.system(), setup.platform.machine(), gpu
        )[0],
    }
    if setup.wants_noavx_vulkan(gpu) and setup.pins.NOAVX_VULKAN_MACOS_X64:
        pin = setup.pins.NOAVX_VULKAN_MACOS_X64
        ready = args.runtime_dir / pin["dir"] / "bin" / "llama-server"
        bundled = setup.bundled_noavx_archive(pin) is not None
        result["runtime"] = {
            "type": "llama-server",
            "binary": str(ready) if ready.is_file() else None,
            "download": False,
            "asset": pin["name"],
            "source": "bundled"
            if bundled
            else ("mirror" if pin.get("url") else "missing"),
        }
    result["model"], result["extras"] = setup.choose_models(args, gpu, profile)
    return result


if "setup" not in globals():
    if __package__:
        from . import gpu_link_autosetup as setup
    else:
        import gpu_link_autosetup as setup
