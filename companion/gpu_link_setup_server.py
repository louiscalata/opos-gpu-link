# SPDX-License-Identifier: Apache-2.0
"""Model server discovery, runtime installation, and owned server processes."""

from __future__ import annotations

import re
import shutil
import subprocess
from pathlib import Path

if __package__:
    from .gpu_link_setup_defaults import ALIAS, CTX
else:
    from gpu_link_setup_defaults import ALIAS, CTX

DEFAULT_LAUNCH_PORT = 18090
LAUNCH_PORT_SPAN = 10
MAX_LAUNCH_START_PORT = 65536 - LAUNCH_PORT_SPAN


# ----------------------------------------------------- existing servers ----


def port_owner_name(port: int, runner=subprocess.run, system=None) -> str:
    """Return only the *process name* listening on a loopback port (never argv)."""
    system = system or setup.platform.system()
    if system == "Windows":
        out = setup._run(
            [
                "powershell",
                "-NoProfile",
                "-Command",
                f"$c=Get-NetTCPConnection -State Listen -LocalPort {int(port)} -ErrorAction SilentlyContinue|"
                "Select-Object -First 1; if($c){(Get-Process -Id $c.OwningProcess).ProcessName}",
            ],
            runner,
        )
        return (out or "").strip()
    out = setup._run(
        ["lsof", "-nP", f"-iTCP:{int(port)}", "-sTCP:LISTEN", "-Fc"], runner
    )
    for line in (out or "").splitlines():
        if line.startswith("c"):
            return line[1:].strip()
    return ""


def looks_like_lmstudio(name: str) -> bool:
    low = name.lower().replace(" ", "")
    return (
        "lmstudio" in low or low in ("lms", "lm-studio") or low.startswith("lmstudio")
    )


def find_existing_servers(
    strict_ports=False, runner=subprocess.run, discover=None, owner=None
):
    """Probe loopback candidates; protected ports only if clearly LM Studio."""
    discover = discover or setup.gpu_link_discover.discover
    owner = owner or (lambda port: setup.port_owner_name(port, runner))
    urls = [f"http://127.0.0.1:{port}" for port in setup.CANDIDATE_PORTS]
    allow_protected = False
    if not strict_ports and setup.looks_like_lmstudio(
        owner(setup.LMSTUDIO_DEFAULT_PORT)
    ):
        urls.insert(0, f"http://127.0.0.1:{setup.LMSTUDIO_DEFAULT_PORT}")
        allow_protected = True
    found = discover(tuple(urls), allow_protected)
    return [b for b in found if b.get("kind") != "Ollama"]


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
            return (
                "ubuntu-vulkan-arm64.tar.gz" if arm else "ubuntu-vulkan-x64.tar.gz"
            ), None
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
    suffix, cudart = setup.llama_asset(system, machine, gpu)
    names = [f"llama-{setup.LLAMA_TAG}-bin-{suffix}"]
    if cudart:
        names.append(cudart.format(tag=setup.LLAMA_TAG))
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
        return (
            {"backend": "vulkan"},
            {"backend": "cuda", "cuda_variant": "win-cuda-13.5-x64"},
        )
    if system == "Linux" and machine in ("x86_64", "amd64"):
        return (
            {"backend": "vulkan"},
            {"backend": "cuda", "cuda_variant": "ubuntu-cuda-12.8-x64"},
        )
    return ()


def official_bundle_llama_archives(system: str, machine: str) -> list[str]:
    names, seen = [], set()
    for gpu in setup.official_bundle_llama_gpus(system, machine):
        for name in setup.llama_archive_names(system, machine, gpu):
            if name not in seen:
                seen.add(name)
                names.append(name)
    return names


def bundled_llama_archive(name: str, resources=None) -> Path | None:
    root = setup.Path(resources) if resources is not None else setup.RESOURCES
    path = root / "bundled" / "llama-archives" / name
    return path if path.is_file() else None


def bundled_llama_archive_facts(resources=None) -> list[dict]:
    root = setup.Path(resources) if resources is not None else setup.RESOURCES
    folder = root / "bundled" / "llama-archives"
    if not folder.is_dir():
        return []
    rows = []
    for path in sorted(folder.iterdir()):
        if not path.is_file():
            continue
        pin = setup.pins.LLAMA.get(path.name)
        digest = setup.sha256_file(path)
        rows.append(
            {
                "name": path.name,
                "present": True,
                "sha256_ok": bool(pin) and digest == pin["sha256"],
                "size": path.stat().st_size,
            }
        )
    return rows


def _exe(name, system=None):
    """Suffix .exe when the *target* OS is Windows, including tests run on another OS."""
    windows = (system == "Windows") if system is not None else (setup.os.name == "nt")
    return name + (".exe" if windows else "")


def _llama_server_names(system=None):
    """Filenames find_llama_server should accept. Windows prefers .exe but also a
    suffix-less file (hand-placed trees and tests run on another OS)."""
    if (system or setup.platform.system()) == "Windows":
        return ("llama-server.exe", "llama-server")
    return ("llama-server",)


def ensure_exec(path: Path) -> None:
    """Bundled files may lose their execute bit when unpacked; restore it."""
    if setup.os.name != "nt":
        try:
            if path.is_dir():
                for f in path.rglob("*"):
                    if (
                        f.is_file()
                        and not f.is_symlink()
                        and (f.name.startswith("llama") or f.name == "adb")
                    ):
                        f.chmod(f.stat().st_mode | 0o755)
            elif path.is_file():
                path.chmod(path.stat().st_mode | 0o755)
        except OSError:
            pass


_RUNTIME_DIR = re.compile(
    r"^llama-b\d+-(.+)$"
)  # folders this launcher downloads: llama-<tag>-<variant>


def _runtime_variant(runtime_dir: Path, binary: Path):
    """The variant folder name (e.g. "win-vulkan-x64") a downloaded runtime lives in, else None."""
    try:
        first = binary.relative_to(runtime_dir).parts[0]
    except (ValueError, IndexError):
        return None
    match = setup._RUNTIME_DIR.match(first)
    return match.group(1) if match else None


def find_llama_server(
    runtime_dir: Path, which=shutil.which, gpu=None, system=None, machine=None
):
    """Locate llama-server. With `gpu`, only a runtime built for that GPU's variant counts: a cached Vulkan
    build must not be used for a CUDA plan (it ran on both GPUs and ignored the CUDA choice), nor the reverse.
    A runtime placed in the folder by hand (not a llama-<tag>-<variant> folder) is still accepted."""
    system = system or setup.platform.system()
    env = setup.os.environ.get("OPOS_LLAMA_SERVER")
    if env and setup.Path(env).is_file():
        return setup.Path(env)
    if runtime_dir.is_dir():
        hits = sorted(
            h
            for name in setup._llama_server_names(system)
            for h in runtime_dir.rglob(name)
        )
        if gpu is not None:
            try:
                suffix = setup.llama_asset(
                    system or setup.platform.system(),
                    machine or setup.platform.machine(),
                    gpu,
                )[0]
            except RuntimeError:
                suffix = None
            wanted = setup.re.sub(r"[.](tar[.]gz|zip)$", "", suffix) if suffix else None
            mine = [
                h
                for h in hits
                if wanted and setup._runtime_variant(runtime_dir, h) == wanted
            ]
            hits = mine or [
                h for h in hits if setup._runtime_variant(runtime_dir, h) is None
            ]
        if hits:
            return hits[-1]
    bundled = setup.RESOURCES / "bundled" / "llama"
    if bundled.is_dir():
        hits = sorted(
            h for name in setup._llama_server_names(system) for h in bundled.rglob(name)
        )
        if hits:
            setup.ensure_exec(bundled)
            return hits[-1]
    path = which("llama-server")
    return setup.Path(path) if path else None


def library_dirs(binary: Path, extra_roots=()):
    """Every directory next to/under the runtime that holds shared libraries."""
    dirs = []
    roots = [binary.parent, binary.parent.parent, *extra_roots]
    for root in roots:
        root = setup.Path(root)
        if not root.is_dir():
            continue
        for candidate in [root, *[p for p in root.iterdir() if p.is_dir()]]:
            try:
                names = setup.os.listdir(candidate)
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
    system = system or setup.platform.system()
    env = dict(base_env if base_env is not None else setup.os.environ)
    env.pop(
        setup.KEY_ENV, None
    )  # the key goes to the server only through a private file
    dirs = [str(d) for d in setup.library_dirs(binary)]
    key = {"Linux": "LD_LIBRARY_PATH", "Windows": "PATH"}.get(
        system, "DYLD_LIBRARY_PATH"
    )
    if dirs:
        env[key] = setup.os.pathsep.join(dirs + ([env[key]] if env.get(key) else []))
    return env


def no_avx_mac_without_profile(
    gpu, system=None, machine=None, environ=None, avx=None
) -> bool:
    """An Intel Mac whose CPU lacks AVX and whose GPU has no profile (and no OPOS_LLAMA_SERVER override)."""
    system = system or setup.platform.system()
    machine = (machine or setup.platform.machine()).lower()
    environ = setup.os.environ if environ is None else environ
    if (
        system != "Darwin"
        or machine not in ("x86_64", "amd64")
        or environ.get("OPOS_LLAMA_SERVER")
        or gpu.get("profile")
    ):
        return False
    return not (setup.cpu_has_avx() if avx is None else avx)


def wants_noavx_vulkan(gpu, system=None, machine=None, environ=None) -> bool:
    """An Intel Mac with the RX 580 profile, or any Intel Mac without AVX (CPU lane): the official macOS x64
    llama.cpp has no Vulkan and needs AVX, so both use GPU Link's own no-AVX build."""
    system = system or setup.platform.system()
    machine = (machine or setup.platform.machine()).lower()
    environ = setup.os.environ if environ is None else environ
    if environ.get("OPOS_LLAMA_SERVER"):
        return False
    return (
        system == "Darwin"
        and machine in ("x86_64", "amd64")
        and (gpu.get("profile") == setup.PROFILE_RX580 or bool(gpu.get("noavx_cpu")))
    )


def bundled_noavx_archive(pin=None):
    pin = pin or setup.pins.NOAVX_VULKAN_MACOS_X64
    if not pin:
        return None
    path = setup.RESOURCES / "bundled" / pin["name"]
    return path if path.is_file() else None


def noavx_tree_ok(root: Path, pin) -> bool:
    """Every file of the pinned artifact is present with the pinned SHA-256 (and nothing else is trusted)."""
    for rel, digest in pin["files"].items():
        path = root / rel
        if not path.is_file() or path.is_symlink() or setup.sha256_file(path) != digest:
            return False
    return True


def ensure_noavx_vulkan(runtime_dir: Path, allow_download=True, pin=None, archive=None):
    """Return the llama-server of GPU Link's own no-AVX Vulkan/MoltenVK build, unpacking it on first use.

    Source of the .tar.gz: the copy packed into this bundle, else the pinned mirror URL (if any).
    The archive must match its pinned SHA-256 before anything is unpacked, and each unpacked file is checked
    against the pinned list, every run. Returns None when this program carries no such artifact (run from
    source); raises RuntimeError when an artifact is there but fails a check (it is never used)."""
    pin = pin or setup.pins.NOAVX_VULKAN_MACOS_X64
    if not pin:
        return None
    target = runtime_dir / pin["dir"]
    binary = target / "bin" / "llama-server"
    if binary.is_file() and setup.noavx_tree_ok(target, pin):
        setup.ensure_exec(target)
        return binary
    archive = (
        archive
        if archive is not None and setup.Path(archive).is_file()
        else setup.bundled_noavx_archive(pin)
    )
    cleanup = False
    if archive is None:
        if not (pin.get("url") and allow_download):
            return None
        archive = setup.download(
            pin["url"],
            runtime_dir / pin["name"],
            pin["name"],
            pin["sha256"],
            pin.get("size"),
        )
        cleanup = True
    if setup.sha256_file(archive) != pin["sha256"]:
        raise RuntimeError(f"{pin['name']}: SHA-256 mismatch, not unpacked (not used)")
    runtime_dir.mkdir(parents=True, exist_ok=True)
    staging = setup.Path(setup.tempfile.mkdtemp(prefix=".unpack-", dir=runtime_dir))
    try:
        setup.extract(archive, staging)
        unpacked = staging / pin["dir"]
        if not setup.noavx_tree_ok(unpacked, pin):
            raise RuntimeError(
                f"{pin['name']}: unpacked files do not match the pinned list (not used)"
            )
        setup.shutil.rmtree(target, ignore_errors=True)
        unpacked.replace(target)
    finally:
        setup.shutil.rmtree(staging, ignore_errors=True)
        if cleanup:
            archive.unlink(missing_ok=True)
            setup._sidecar(archive).unlink(missing_ok=True)
    for path in target.rglob("*"):
        if path.is_file() and not path.is_symlink():
            path.chmod(
                path.stat().st_mode | (0o755 if path.parent.name == "bin" else 0o644)
            )
    if setup.platform.system() == "Darwin":
        setup.subprocess.run(
            ["xattr", "-dr", "com.apple.quarantine", str(target)],
            stdout=setup.subprocess.DEVNULL,
            stderr=setup.subprocess.DEVNULL,
            check=False,
        )
    return binary


def ensure_bundled_llama_archives(runtime_dir: Path, gpu, system=None, machine=None):
    """Unpack the matching bundled llama.cpp archives into runtime_dir. Return llama-server or None.

    None means this program does not carry a complete archive set for this GPU (run from source,
    or a CUDA 12.4 Windows driver). Raises RuntimeError when an archive is present but fails its
    checksum, or unpacks without llama-server; it is never used in that case.
    """
    system = system or setup.platform.system()
    machine = machine or setup.platform.machine()
    try:
        names = setup.llama_archive_names(system, machine, gpu)
        suffix = setup.llama_asset(system, machine, gpu)[0]
    except RuntimeError:
        return None
    archives = []
    for name in names:
        archive = setup.bundled_llama_archive(name)
        pin = setup.pins.LLAMA.get(name)
        if archive is None or not pin:
            return None
        if setup.sha256_file(archive) != pin["sha256"]:
            raise RuntimeError(f"{name}: SHA-256 mismatch, not unpacked (not used)")
        archives.append(archive)
    # Already unpacked from a previous start? Don't touch PATH or OPOS_LLAMA_SERVER here.
    found = setup.find_llama_server(
        runtime_dir, which=lambda _: None, gpu=gpu, system=system, machine=machine
    )
    if found is not None:
        return found
    runtime_dir.mkdir(parents=True, exist_ok=True)
    target = (
        runtime_dir
        / f"llama-{setup.LLAMA_TAG}-{setup.re.sub(r'[.](tar[.]gz|zip)$', '', suffix)}"
    )
    staging = setup.Path(
        setup.tempfile.mkdtemp(prefix=".unpack-llama-", dir=runtime_dir)
    )
    try:
        for archive in archives:
            setup.extract(archive, staging)
        setup.shutil.rmtree(target, ignore_errors=True)
        staging.replace(target)
    finally:
        setup.shutil.rmtree(staging, ignore_errors=True)
    found = setup.find_llama_server(
        runtime_dir, which=lambda _: None, gpu=gpu, system=system, machine=machine
    )
    if found is None:
        raise RuntimeError("bundled llama.cpp did not contain llama-server")
    setup.ensure_exec(target)
    return found


def ensure_llama_server(
    runtime_dir: Path, gpu, system=None, machine=None, allow_download=True
):
    system = system or setup.platform.system()
    machine = machine or setup.platform.machine()
    if setup.wants_noavx_vulkan(gpu, system, machine):
        binary = setup.ensure_noavx_vulkan(runtime_dir, allow_download)
        if binary is not None:
            return binary
    binary = setup.find_llama_server(
        runtime_dir, gpu=gpu, system=system, machine=machine
    )
    if binary is not None:
        return binary
    bundled = setup.ensure_bundled_llama_archives(runtime_dir, gpu, system, machine)
    if bundled is not None:
        return bundled
    if not allow_download:
        raise RuntimeError("llama-server not found and downloads are disabled")
    suffix, cudart = setup.llama_asset(system, machine, gpu)
    target = (
        runtime_dir
        / f"llama-{setup.LLAMA_TAG}-{setup.re.sub(r'[.](tar[.]gz|zip)$', '', suffix)}"
    )
    names = [f"llama-{setup.LLAMA_TAG}-bin-{suffix}"] + (
        [cudart.format(tag=setup.LLAMA_TAG)] if cudart else []
    )
    for name in names:
        pin = setup.pins.LLAMA.get(name)
        if not pin:
            raise RuntimeError(
                f"{name}: no pinned checksum for this platform; use OPOS_LLAMA_SERVER"
            )
        archive = setup.download(
            setup.GITHUB_RELEASE.format(tag=setup.LLAMA_TAG, name=name),
            runtime_dir / name,
            name,
            pin["sha256"],
            pin["size"],
        )
        setup.extract(archive, target)
        archive.unlink(missing_ok=True)
        setup._sidecar(archive).unlink(missing_ok=True)
    binary = setup.find_llama_server(
        runtime_dir, gpu=gpu, system=system, machine=machine
    )
    if binary is None:
        raise RuntimeError("llama.cpp download did not contain llama-server")
    return binary


def extract(archive: Path, target: Path) -> None:
    target.mkdir(parents=True, exist_ok=True)
    root = target.resolve()
    if archive.name.endswith(".zip"):
        with setup.zipfile.ZipFile(archive) as z:
            for info in z.infolist():
                dest = (target / info.filename).resolve()
                if root not in dest.parents and dest != root:
                    raise RuntimeError("unsafe path in archive")
                z.extract(info, target)
                mode = (info.external_attr >> 16) & 0o777
                if mode:
                    setup.os.chmod(dest, mode)
    else:
        with setup.tarfile.open(archive) as t:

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
                            pending = list(setup.Path(links[next_path]).parts) + pending
                            current = next_path.parent
                        else:
                            current = next_path.resolve()
                    if not inside_root(current):
                        raise RuntimeError("unsafe path in archive")
                return current

            for member in t.getmembers():
                name = setup.Path(member.name)
                if name.is_absolute() or setup.PureWindowsPath(member.name).drive:
                    raise RuntimeError("unsafe path in archive")
                dest = checked_path(root / name, follow_last=not member.issym())
                if member.issym():
                    link = setup.Path(member.linkname)
                    base = dest.parent
                    if (
                        not member.linkname
                        or link.is_absolute()
                        or setup.PureWindowsPath(member.linkname).drive
                    ):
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
    if setup.os.name != "nt":
        for path in target.rglob("*"):
            if path.is_file() and (
                path.name.startswith(("llama", "adb", "fastboot"))
                and "." not in path.name
            ):
                path.chmod(path.stat().st_mode | 0o755)
        if setup.platform.system() == "Darwin":
            setup.subprocess.run(
                ["xattr", "-dr", "com.apple.quarantine", str(target)],
                stdout=setup.subprocess.DEVNULL,
                stderr=setup.subprocess.DEVNULL,
                check=False,
            )


def probe_binary(binary: Path, env, runner=subprocess.run):
    """Run `llama-server --version`. Returns (ok, detail); detail names why it cannot run."""
    try:
        result = runner(
            [str(binary), "--version"],
            stdout=setup.subprocess.PIPE,
            stderr=setup.subprocess.STDOUT,
            timeout=60,
            check=False,
            env=env,
        )
    except (OSError, setup.subprocess.TimeoutExpired) as error:
        return False, f"could not run: {type(error).__name__}"
    text = result.stdout.decode("utf-8", "replace")
    if result.returncode == 0:
        lines = text.strip().splitlines()
        return True, lines[-1] if lines else ""
    if result.returncode in (-4, 132, 3221225501):
        return (
            False,
            "illegal instruction (this CPU lacks instructions the build needs, e.g. AVX)",
        )
    loader = next(
        (
            l.strip()
            for l in text.splitlines()
            if setup.re.search(
                r"Symbol not found|Library not loaded|cannot open shared object|"
                r"version `GLIBC|DLL was not found|entry point",
                l,
            )
        ),
        "",
    )
    if loader:
        return False, "the system libraries are too old or missing: " + loader[:160]
    return False, f"crashed with code {result.returncode}"


def list_devices(binary: Path, env, runner=subprocess.run):
    """Devices llama.cpp can actually use with this env (CUDA0, MTL0, Vulkan0...)."""
    out = setup._run([str(binary), "--list-devices"], runner, timeout=60, env=env) or ""
    return [
        line.strip()
        for line in out.splitlines()
        if setup.re.match(r"\s*(CUDA|MTL|Metal|Vulkan|ROCm|HIP|SYCL)\d*\s*:", line)
    ]


def pick_vulkan_device(devices, gpu):
    """The `VulkanN` id of the chosen GPU when several Vulkan devices exist (e.g. an AMD and an NVIDIA card).

    Without it llama.cpp uses Vulkan0, which may be the card we did not choose. Returns None when there is
    one device, when the backend is not Vulkan, or when no device name matches (the caller then warns)."""
    if gpu.get("backend") != "vulkan":
        return None
    vulkan = []
    for line in devices or []:
        m = setup.re.match(r"\s*(Vulkan\d+)\s*:\s*(.*?)\s*(?:\(\d+ MiB.*)?$", line)
        if m:
            vulkan.append((m.group(1), m.group(2)))
    if len(vulkan) < 2:
        return None
    wanted = setup._name_key(gpu.get("name"))
    hits = [
        dev
        for dev, name in vulkan
        if wanted
        and (wanted in setup._name_key(name) or setup._name_key(name) in wanted)
    ]
    if len(hits) == 1:
        return hits[0]
    vendor_words = {
        "AMD": ("amd", "radeon"),
        "NVIDIA": ("nvidia", "geforce"),
        "Intel": ("intel", "arc"),
    }.get(gpu.get("vendor"), ())
    hits = [dev for dev, name in vulkan if any(w in name.lower() for w in vendor_words)]
    return hits[0] if len(hits) == 1 else None


def classify_devices(lines, hide=False):
    return [
        line
        for line in lines
        if not setup.SOFTWARE_GPU.search(line)
        and not setup.re.match(
            r"\s*\w+\d*\s*:\s*CPU\s*(?:\(.*\))?\s*$", line, setup.re.I
        )  # a bare "CPU" device, not "...Processor"
        and not (
            hide and (setup.NVIDIA_NAME.search(line) or setup.CUDA_DEVICE.match(line))
        )
    ]


def hide_nvidia_env(env, *, system=None, icd_dirs=None):
    """Mask CUDA and restrict the Linux Vulkan loader to non-NVIDIA ICDs."""
    env = dict(env, CUDA_VISIBLE_DEVICES="")
    if (system or setup.platform.system()) != "Linux":
        return env
    if icd_dirs is None:
        icd_dirs = (
            setup.Path("/etc/vulkan/icd.d"),
            setup.Path("/usr/share/vulkan/icd.d"),
            setup.Path("/usr/local/share/vulkan/icd.d"),
            setup.Path.home() / ".local/share/vulkan/icd.d",
        )
    manifests = []
    for directory in icd_dirs:
        try:
            files = sorted(setup.Path(directory).glob("*.json"))
        except OSError:
            continue
        for path in files:
            if setup.NVIDIA_ICD.search(path.name):
                continue
            try:
                library = setup.json.loads(path.read_text())["ICD"]["library_path"]
            except (OSError, ValueError, KeyError, TypeError):
                continue
            if (
                isinstance(library, str)
                and library
                and not setup.NVIDIA_ICD.search(library)
            ):
                manifests.append(str(path.absolute()))
    drivers = (
        setup.os.pathsep.join(dict.fromkeys(manifests))
        or "/nonexistent/opos-no-nvidia-icd.json"
    )
    env["VK_DRIVER_FILES"] = env["VK_ICD_FILENAMES"] = drivers
    if "GGML_VK_VISIBLE_DEVICES" in env:
        env["GGML_VK_VISIBLE_DEVICES"] = (
            "0"  # indices now refer to the filtered driver set
        )
    return env


def port_free(port: int) -> bool:
    with setup.socket.socket(setup.socket.AF_INET, setup.socket.SOCK_STREAM) as s:
        if (
            setup.os.name != "nt"
        ):  # allow reuse of our own just-stopped server's port (TIME_WAIT)
            s.setsockopt(setup.socket.SOL_SOCKET, setup.socket.SO_REUSEADDR, 1)
        try:
            s.bind(("127.0.0.1", port))
        except OSError:
            return False
    with setup.socket.socket(setup.socket.AF_INET, setup.socket.SOCK_STREAM) as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", port)) != 0


def choose_port(
    start=DEFAULT_LAUNCH_PORT, span=LAUNCH_PORT_SPAN, free=port_free, taken=()
):
    if start < 1 or span < 1 or start + span - 1 > 65535:
        raise ValueError("Model port search must stay between 1 and 65535")
    for port in range(start, start + span):
        if port not in setup.LAUNCH_FORBIDDEN and port not in taken and free(port):
            return port
    raise RuntimeError(f"No free port in {start}-{start + span - 1}")


class LaunchedServer:
    def __init__(self, process, port, log_path, alias=ALIAS):
        self.process, self.port, self.log_path, self.alias = (
            process,
            port,
            log_path,
            alias,
        )

    @property
    def base_url(self):
        return f"http://127.0.0.1:{self.port}"

    def stop(self, quiet=False):
        if self.process.poll() is None:
            try:
                if setup.os.name == "nt":
                    self.process.terminate()
                else:
                    self.process.send_signal(setup.signal.SIGTERM)
                self.process.wait(15)
            except ProcessLookupError:
                pass  # The owned child exited between poll and signal.
            except setup.subprocess.TimeoutExpired:
                try:
                    self.process.kill()
                    self.process.wait(5)
                except ProcessLookupError:
                    pass
        if not quiet:
            setup.say("Model server stopped.")


def new_key() -> str:
    return setup.secrets.token_urlsafe(32)


def write_key_file(key: str, directory: Path | None = None) -> Path:
    """A private file for llama-server's --api-key-file (mode 0600 in a 0700 folder)."""
    base = setup.Path(setup.tempfile.mkdtemp(prefix="opos-gl-", dir=directory))
    path = base / "k"
    fd = setup.os.open(
        path, setup.os.O_WRONLY | setup.os.O_CREAT | setup.os.O_EXCL, 0o600
    )
    with setup.os.fdopen(fd, "w") as f:
        f.write(key + "\n")
    return path


def server_command(
    binary,
    model_path,
    port,
    key_file,
    alias,
    backend,
    ctx=CTX,
    profile=None,
    device=None,
    generation_overrides=None,
    environ=None,
):
    from gpu_link_gen import generation_flags

    ngl = "0" if backend == "cpu" else "999"
    # rx580-old-mac: "-fa off" (flash attention breaks Q8_0 lanes there) and "--no-kv-offload": with the KV cache on
    # the RX 580 both lanes turn to garbage ("@@@@", "8888", looped fragments) after about 540 generated tokens
    # (Mac Pro lab, receipts/macpro-rx580-long/); keeping the KV cache in system RAM stays correct (about 15 tok/s).
    quirks = ["-fa", "off", "--no-kv-offload"] if profile == setup.PROFILE_RX580 else []
    if device and backend != "cpu" and setup.re.fullmatch(r"[A-Za-z]+\d+", device):
        quirks += ["--device", device]
    return [
        str(binary),
        "-m",
        str(model_path),
        "--host",
        "127.0.0.1",
        "--port",
        str(port),
        "-ngl",
        ngl,
        "-c",
        str(ctx),
        "--alias",
        alias,
        "-np",
        str(setup.SLOTS),
        "--jinja",
        "--api-key-file",
        str(key_file),
        "--cors-origins",
        "localhost",
        "--no-webui",
        "--no-slots",
        "-lv",
        "4",
        *quirks,
        *generation_flags(model_path, profile, generation_overrides, environ),
    ]  # -lv 4 does not log prompts


JOB_GROUP_ENV = "OPOS_GPU_LINK_JOB_GROUP"


def server_session_options(environ=None) -> dict:
    """POSIX Popen options for an owned llama-server. Normally it gets its own session so a
    terminal Ctrl-C reaches only the companion, which then stops it cleanly. Under the login
    agent (OPOS_GPU_LINK_JOB_GROUP=1) it stays in the launchd job's process group, so even a
    crash or SIGKILL of the companion lets launchd stop the server instead of orphaning it."""
    environ = setup.os.environ if environ is None else environ
    if environ.get(setup.JOB_GROUP_ENV) == "1":
        return {}
    return {"start_new_session": True}


def launch_llama_server(
    binary,
    model_path,
    port,
    env,
    log_dir: Path,
    backend,
    key_file,
    alias=ALIAS,
    ctx=CTX,
    profile=None,
    device=None,
):
    if port in setup.LAUNCH_FORBIDDEN:
        raise ValueError("Refusing a protected launch port")
    log_dir.mkdir(parents=True, exist_ok=True)
    log_path = log_dir / f"llama-server-{port}.log"
    cmd = setup.server_command(
        binary, model_path, port, key_file, alias, backend, ctx, profile, device
    )
    model_size = setup.Path(model_path).stat().st_size
    log = log_path.open("wb")
    kwargs = (
        {"creationflags": 0x08000000}
        if setup.os.name == "nt"
        else setup.server_session_options()
    )
    kwargs["cwd"] = setup.os.getcwd()
    try:
        process = setup.subprocess.Popen(
            cmd, stdout=log, stderr=setup.subprocess.STDOUT, env=env, **kwargs
        )
    finally:
        log.close()
    server = setup.LaunchedServer(process, port, log_path, alias)
    server.launch = {
        "argv": tuple(cmd),
        "env": dict(env),
        "log_path": log_path,
        "model_path": setup.Path(model_path),
        "size": model_size,
        "alias": alias,
        "port": port,
        "options": kwargs,
        "process": process,
        "pid": process.pid,
        "backend": backend,
        "profile": profile,
        "device": device,
        "ctx": ctx,
    }
    return server


def wait_healthy(server: LaunchedServer, timeout=240, cancelled=lambda: False):
    import http.client

    deadline = setup.time.monotonic() + timeout
    while setup.time.monotonic() < deadline:
        if cancelled():
            return False
        if server.process.poll() is not None:
            return False
        conn = http.client.HTTPConnection("127.0.0.1", server.port, timeout=2)
        try:
            conn.request("GET", "/health")
            status = conn.getresponse().status
            if status == 200:
                return True
        except (OSError, http.client.HTTPException):
            pass
        finally:
            conn.close()
        setup.time.sleep(1)
    return False


OFFLOAD = re.compile(r"offloaded (\d+)/(\d+) layers to GPU")
GPU_BUFFER = re.compile(
    r"(CUDA\d|MTL\d|Metal|Vulkan\d|ROCm\d)\S*\s+model buffer size\s*=\s*([\d.]+) MiB"
)


def parse_offload_log(text: str):
    layers = None
    match = setup.OFFLOAD.search(text)
    if match:
        layers = (int(match.group(1)), int(match.group(2)))
    buffers = [(m.group(1), float(m.group(2))) for m in setup.GPU_BUFFER.finditer(text)]
    return {
        "layers": layers,
        "gpu_buffers_mib": buffers,
        "cpu_fallback_hint": (
            "no usable GPU found" in text.lower()
            or "ggml_cuda_init: failed" in text.lower()
            or "cuda error" in text.lower()
        ),
    }


def nvidia_pid_memory(pid: int, runner=subprocess.run):
    out = (
        setup._run(
            [
                "nvidia-smi",
                "--query-compute-apps=pid,used_memory",
                "--format=csv,noheader,nounits",
            ],
            runner,
        )
        or ""
    )
    for line in out.splitlines():
        parts = [p.strip() for p in line.split(",")]
        if len(parts) == 2 and parts[0] == str(pid):
            try:
                return int(parts[1])
            except ValueError:
                return None
    # Windows (WDDM) lists processes without per-process VRAM, or not at all: that is "unknown", not "zero".
    return 0 if out and setup.platform.system() != "Windows" else None


def nvidia_total_used_mb(runner=subprocess.run):
    """Total VRAM in use on the best NVIDIA GPU (MiB), or None. Used where per-process VRAM is not reported."""
    out = (
        setup._run(
            ["nvidia-smi", "--query-gpu=memory.used", "--format=csv,noheader,nounits"],
            runner,
        )
        or ""
    )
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
        return setup.nvidia_total_used_mb(runner)
    if gpu["vendor"] != "AMD" or (
        drm_root is None and setup.platform.system() != "Linux"
    ):
        return None
    cards = [
        card
        for card in setup.read_drm_cards(
            setup.DRM_ROOT if drm_root is None else drm_root
        )
        if card["vendor"] == "AMD"
    ]
    name = gpu.get("drm_card")
    card = (
        next((card for card in cards if card["card"] == name), None)
        if name
        else (cards[0] if len(cards) == 1 else None)
    )
    if card is None:
        return None
    values = [card["vram_used_mb"]]
    if gpu.get("integrated"):
        values.append(card["gtt_used_mb"])
    measured = [value for value in values if value is not None]
    return sum(measured) if measured else None


def verify_gpu(
    server: LaunchedServer, gpu, runner=subprocess.run, devices=None, used_before=None
):
    """Decide from evidence whether the model is on the GPU.

    "offloaded N/N layers" alone is NOT proof: llama.cpp prints it even when no
    GPU backend loaded (seen on the RTX 5080 without LD_LIBRARY_PATH). Require a
    GPU model buffer in the log, or VRAM held by this server's PID.
    """
    try:
        text = server.log_path.read_text("utf-8", "replace")
    except OSError:
        text = ""
    info = setup.parse_offload_log(text)
    evidence = []
    if info["layers"]:
        evidence.append(
            "offloaded {}/{} layers (not proof by itself)".format(*info["layers"])
        )
    gpu_buffer = any(m > 0 for _, m in info["gpu_buffers_mib"])
    if info["gpu_buffers_mib"]:
        evidence.append(
            ", ".join(
                f"{d} model buffer {m:.0f} MiB" for d, m in info["gpu_buffers_mib"]
            )
        )
    else:
        evidence.append("no GPU model buffer in the log")
    on_gpu = gpu_buffer
    if gpu["vendor"] == "NVIDIA" and gpu.get("backend") != "cpu":
        used = setup.nvidia_pid_memory(server.process.pid, runner)
        if used is not None:
            evidence.append(f"nvidia-smi: {used} MiB for this server")
            on_gpu = (
                used > 256
            )  # VRAM held by this very process is direct proof either way
        elif used_before is not None:
            now = setup.nvidia_total_used_mb(runner)
            if now is not None:
                rise = now - used_before
                evidence.append(
                    f"nvidia-smi: total VRAM rose {rise} MiB after loading (per-process VRAM not reported)"
                )
                on_gpu = rise > 256
    elif gpu.get("backend") == "vulkan" and used_before is not None:
        now = setup.vram_used_mb(gpu, runner)
        if now is not None:
            rise = now - used_before
            evidence.append(
                f"dedicated VRAM on {gpu.get('name')} rose {rise} MiB after loading"
            )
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


if "setup" not in globals():
    if __package__:
        from . import gpu_link_autosetup as setup
    else:
        import gpu_link_autosetup as setup
