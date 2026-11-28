# SPDX-License-Identifier: Apache-2.0
"""Command line parsing and orchestration for GPU Link."""

from __future__ import annotations

from pathlib import Path


def env_flag(value) -> bool:
    return str(value or "").strip().lower() in ("1", "true", "yes", "on")


def is_offline(environ=None) -> bool:
    """True when --offline (or $OPOS_GPU_LINK_OFFLINE) has turned downloads off."""
    environ = setup.os.environ if environ is None else environ
    return setup.env_flag(environ.get(setup.OFFLINE_ENV))


def user_opted_out_of_offline_default(user_argv):
    """True when the user already chose a fetch or download policy flag."""
    argv = [str(a) for a in user_argv]
    return any(a in ("--prefetch", "--offline", "--no-download") for a in argv)


def start_script_argv(user_argv):
    """Flags show-day start scripts prepend. --prefetch stays the at-home fetch path."""
    if setup.user_opted_out_of_offline_default(user_argv):
        return []
    return ["--offline"]


def should_default_offline(user_argv, frozen=None):
    """Frozen one-file apps default to --offline, same contract as the start scripts."""
    if frozen is None:
        frozen = setup.FROZEN
    if not frozen:
        return False
    return not setup.user_opted_out_of_offline_default(user_argv)


def arguments(argv=None):
    base = setup.data_dir()
    p = setup.argparse.ArgumentParser(
        description="Connect this computer's model to your Android phone over USB-C."
    )
    p.add_argument(
        "--hide-nvidia",
        action="store_true",
        help="pretend this computer has no NVIDIA GPU (tests the AMD/Intel/CPU fallback)",
    )
    p.add_argument(
        "--detect-only", action="store_true", help="print what would be used and exit"
    )
    p.add_argument(
        "--prefetch",
        action="store_true",
        help="download everything needed (runtime, adb, models) and exit; do this at home",
    )
    p.add_argument(
        "--selftest",
        action="store_true",
        help="print platform/bundle facts and exit; loads nothing",
    )
    p.add_argument(
        "--e2e",
        action="store_true",
        help="headless end-to-end check with a fake phone lane",
    )
    p.add_argument(
        "--receipt", type=setup.Path, help="where --e2e writes its JSON receipt"
    )
    p.add_argument(
        "--json", action="store_true", help="print --detect-only results as JSON"
    )
    p.add_argument(
        "--strict-ports",
        action="store_true",
        help="skip reserved ports when looking for a model server",
    )
    p.add_argument(
        "--own-server",
        action="store_true",
        help="start a model server here instead of using one already running",
    )
    p.add_argument(
        "--port",
        type=int,
        default=setup.DEFAULT_LAUNCH_PORT,
        help="first port to try for our servers",
    )
    p.add_argument(
        "--model-path",
        help="model file to prefer; another local model may be used if it is missing",
    )
    p.add_argument("--budget-mb", type=int, help="override detected GPU memory budget")
    p.add_argument(
        "--gpu",
        choices=setup.GPU_CHOICES,
        default=setup.normalize_gpu_choice(setup.os.environ.get(setup.GPU_ENV)),
        help="use only this GPU vendor and hide the others (default auto, or $"
        + setup.GPU_ENV
        + "); "
        "'amd'/'intel' take the Vulkan path even when an NVIDIA card is present",
    )
    p.add_argument(
        "--extras",
        type=int,
        default=setup.MAX_EXTRAS,
        choices=(0, 1, 2),
        help="how many smaller extra computer lanes to add automatically (default 2)",
    )
    p.add_argument("--no-extras", action="store_true", help="same as --extras 0")
    p.add_argument(
        "--no-download",
        action="store_true",
        help="do not download llama.cpp, adb or models; fail if they are missing",
    )
    p.add_argument(
        "--offline",
        action="store_true",
        help="show-day mode: do not use the internet (sets --no-download and "
        "refuses any download path). Frozen one-file apps default to this "
        "unless --prefetch, --offline, or --no-download is already passed. "
        "Use --prefetch at home first",
    )
    p.add_argument("--adb", help="adb executable")
    p.add_argument("--serial", help="phone USB serial")
    p.add_argument(
        "--no-phone",
        action="store_true",
        help="set up the GPU models only (for testing); do not wait for a phone",
    )
    p.add_argument(
        "--no-pause",
        action="store_true",
        help="do not wait for Return at exit (bundles)",
    )
    p.add_argument("--data-dir", type=setup.Path, default=base)
    p.add_argument("--runtime-dir", type=setup.Path)
    p.add_argument("--models-dir", type=setup.Path)
    p.add_argument("--log-dir", type=setup.Path)
    p.add_argument(
        "--keep-server",
        action="store_true",
        help="leave our llama-server running on exit",
    )
    args, rest = p.parse_known_args(argv)
    if not 1 <= args.port <= setup.MAX_LAUNCH_START_PORT:
        p.error(f"--port must be between 1 and {setup.MAX_LAUNCH_START_PORT}")
    incoming = list(argv) if argv is not None else list(setup.sys.argv[1:])
    if setup.should_default_offline(incoming):
        args.offline = True
    if args.offline or setup.is_offline():
        if args.prefetch:
            p.error(
                "--offline and --prefetch cannot be used together; "
                "run --prefetch at home, then start with --offline at the venue"
            )
        args.offline = True
        args.no_download = True
        setup.os.environ[setup.OFFLINE_ENV] = "1"
    args.runtime_dir = args.runtime_dir or args.data_dir / "runtime"
    args.models_dir = args.models_dir or args.data_dir / "models"
    args.log_dir = args.log_dir or args.data_dir / "logs"
    args.companion_args = rest
    return args


def companion_args(args, rt, info, adb, serial):
    lead = rt.lanes[0]
    argv = [
        "--headless",
        "--always-allow",
        "--adb",
        str(adb),
        "--serial",
        serial,
        "--server",
        lead["url"],
        "--model",
        lead["id"],
        "--label",
        setup.safe_label(info["gpu"]),
        *setup.protected_flags(lead["url"]),
    ]
    for lane in rt.lanes[1:]:
        label = setup.display_model_label(lane["label"])
        maker = setup.display_maker(label, lane["maker"])
        argv += [
            "--extra-model",
            f"{lane['id']}:{label.replace(':', ' ')}:{maker.replace(':', ' ')}",
            "--model-server",
            f"{lane['id']}={lane['url']}",
        ]
    return argv + list(args.companion_args)


def print_detect(info, as_json=False):
    if as_json:
        print(setup.json.dumps(info, default=str))
        return
    g = info["gpu"]
    setup.say(
        f"GPU: {g['name']} ({g['vendor']}, backend {g['backend']}, budget {g['budget_mb']} MB"
        + (f", profile {g['profile']}" if g.get("profile") else "")
        + ")"
    )
    if g.get("note"):
        setup.say(g["note"])
    setup.say(f"Runtime: {setup.json.dumps(info['runtime'])}")
    setup.say(f"Model: {setup.json.dumps(info['model'])}")
    for extra in info.get("extras", []):
        setup.say(f"Extra: {setup.json.dumps(extra)}")


def selftest() -> int:
    bundled_adb = setup.RESOURCES / "bundled" / "adb" / setup._exe("adb")
    facts = {
        "frozen": setup.FROZEN,
        "python": setup.platform.python_version(),
        "os": setup.platform.platform(),
        "machine": setup.platform.machine(),
        "data_dir": str(setup.data_dir()),
        "bundled_adb": str(bundled_adb) if bundled_adb.is_file() else None,
        "bundled_llama": None,
        "pinned_llama_tag": setup.LLAMA_TAG,
        "avx": setup.cpu_has_avx(),
        "gpu_hidden_nvidia": setup.hide_nvidia(),
    }
    if bundled_adb.is_file():
        setup.ensure_exec(bundled_adb)
        facts["bundled_adb_version"] = (
            setup._run([str(bundled_adb), "version"]) or ""
        ).splitlines()[:1]
    llama = setup.find_llama_server(setup.Path("/nonexistent"), which=lambda _: None)
    if llama:
        facts["bundled_llama"] = str(llama)
        env = setup.runtime_env(llama)
        if facts["gpu_hidden_nvidia"]:
            env = setup.hide_nvidia_env(env)
        facts["bundled_llama_probe"] = setup.probe_binary(llama, env)
    pin = setup.pins.NOAVX_VULKAN_MACOS_X64
    if pin:
        archive = setup.bundled_noavx_archive(pin)
        facts["bundled_noavx_vulkan"] = {
            "name": pin["name"],
            "present": archive is not None,
            "sha256_ok": archive is not None
            and setup.sha256_file(archive) == pin["sha256"],
        }
    facts["bundled_llama_archives"] = setup.bundled_llama_archive_facts()
    gpu = setup.detect_gpu()
    facts["gpu"] = {
        k: gpu.get(k)
        for k in ("vendor", "name", "backend", "budget_mb", "driver_faked")
        if k in gpu
    }
    print(setup.json.dumps(facts, indent=2, default=str))
    return 0


def pause_if_interactive(args, code):
    if (
        setup.FROZEN
        and not args.no_pause
        and not args.companion_args
        and setup.sys.stdin
        and setup.sys.stdin.isatty()
    ):
        try:
            input(
                f"\nGPU Link stopped (code {code}). Press Return to close this window."
            )
        except (EOFError, KeyboardInterrupt):
            pass


def main(argv=None) -> int:
    args = setup.arguments(argv)
    if args.hide_nvidia:
        setup.os.environ["OPOS_GPU_LINK_HIDE_NVIDIA"] = "1"
    if args.selftest:
        return setup.selftest()
    if args.e2e:
        import gpu_link_e2e

        return gpu_link_e2e.run(args)
    code = setup.run(args)
    setup.pause_if_interactive(args, code)
    return code


class Terminated(KeyboardInterrupt):
    """SIGTERM (launchd stopping the login agent) unwinds like Ctrl-C so owned servers stop."""


def _raise_terminated(_signum, _frame):
    raise setup.Terminated()


def install_term_handler() -> bool:
    """Turn SIGTERM into Terminated in the main thread. Without this, a SIGTERM during model
    warmup or while waiting for the phone ends Python without cleanup, and the llama-server
    (in its own session) keeps running and holding GPU memory."""
    if setup.threading.current_thread() is not setup.threading.main_thread():
        return False
    setup.signal.signal(setup.signal.SIGTERM, setup._raise_terminated)
    return True


def setup_error_message(
    error: Exception, stage: str = "plan", log_dir: Path | None = None
) -> str:
    """Give the failed step without exposing paths from unknown errors."""
    message = str(error)
    if message.startswith("No free port in "):
        return (
            "Error: Model ports are busy. Stop a model server using them, then retry."
        )
    if message.startswith("No local model fits"):
        return "Error: No local model fits. Add a model file before running offline."
    if "adb not found" in message or "platform-tools download" in message:
        return "Error: USB tools are missing. Install them, then retry."
    if "SHA-256 mismatch" in message or "unpacked files do not match" in message:
        return "Error: A download failed its safety check. Try again."
    if "downloads are disabled" in message:
        return "Error: A model or tool is missing. Add it before running offline."
    if message.startswith(
        (
            "llama-server did not become ready",
            "llama-server (CPU fallback) did not become ready",
        )
    ):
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
    setup.install_term_handler()
    try:
        info = setup.plan(args)
    except setup.Terminated:
        return 0
    except (OSError, RuntimeError, ValueError) as error:
        setup.say(setup.setup_error_message(error, "plan"))
        return 2
    if args.detect_only:
        setup.print_detect(info, args.json)
        return 0
    if args.prefetch:
        try:
            got = setup.fetch_plan(args, info)
        except (OSError, RuntimeError, ValueError) as error:
            setup.say(setup.setup_error_message(error, "model"))
            return 2
        setup.print_detect(info)
        total = (
            sum(setup.Path(p).stat().st_size for p, _ in got["models"])
            if got["models"]
            else 0
        )
        setup.say(
            f"Prefetch complete: runtime {got['binary']}, adb {got['adb']}, "
            f"{len(got['models'])} model file(s), {total >> 20} MB of models. Everything is SHA-256 verified."
        )
        return 0
    rt = None
    code = 0
    stage = "model"
    try:
        if info["gpu"].get("note"):
            setup.say(info["gpu"]["note"])
        rt = setup.start_runtime(args, info)
        if args.no_phone:
            setup.say("Models ready. Phone link is off. Press Ctrl-C to stop.")
            stop = setup.threading.Event()
            for sig in (setup.signal.SIGINT, setup.signal.SIGTERM):
                setup.signal.signal(sig, lambda *_: stop.set())
            stop.wait()
            code = 0
        else:
            stage = "usb"
            adb = setup.ensure_adb(args.runtime_dir, args.adb, not args.no_download)
            setup.say("USB tools ready.")
            stage = "phone"
            serial = args.serial or setup.wait_for_phone(adb)
            import opos_gpu_link

            setup.banner(
                setup.ready_lines(
                    info["gpu"]["name"], rt.lanes, opos_gpu_link.computer_noun()
                )
            )
            stage = "link"
            code = opos_gpu_link.main(
                setup.companion_args(args, rt, info, adb, serial),
                runtime=rt,
                data_dir=args.data_dir,
                models_dir=args.models_dir,
            )
    except setup.Terminated:
        setup.say("Stopping.")
        code = 0  # a requested stop is clean only if owned servers also stop
    except KeyboardInterrupt:
        code = 130
    except (OSError, RuntimeError, ValueError) as error:
        setup.say(
            setup.setup_error_message(error, stage, getattr(args, "log_dir", None))
        )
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
                except (OSError, setup.subprocess.SubprocessError):
                    setup.say(
                        "Error: Model server did not stop. Check the running server."
                    )
                    code = 2
            setup.os.environ.pop(setup.KEY_ENV, None)
    return code


if "setup" not in globals():
    if __package__:
        from . import gpu_link_autosetup as setup
    else:
        import gpu_link_autosetup as setup
