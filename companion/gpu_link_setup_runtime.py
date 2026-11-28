# SPDX-License-Identifier: Apache-2.0
"""Startup and supervision of the model lanes for GPU Link."""

from __future__ import annotations

import subprocess

if __package__:
    from .gpu_link_setup_defaults import ALIAS
else:
    from gpu_link_setup_defaults import ALIAS


class Runtime:
    """What start_runtime brought up: lanes[0] is the lead model."""

    def __init__(self):
        self.lanes, self.servers, self.key, self.key_file = [], [], None, None
        self.gpu, self.memory_runner = None, setup.subprocess.run
        self.on_gpu, self.evidence, self.existing, self.device = None, [], False, None
        self.lock = setup.threading.RLock()
        self.state_lock = setup.threading.RLock()
        self.stopping = setup.threading.Event()
        self.supervisor = self.watchdog = self.fallback_plan = None
        self.launches, self.models, self.catalog_entries = {}, {}, {}
        self.failure_attempts, self.fallback_threads, self.callbacks = set(), [], []
        self.failed_children = []
        self.pending = set()
        self.crashes, self.revision = {}, 0

    def stop_supervision(self):
        self.stopping.set()
        with self.state_lock:
            threads = [self.supervisor, *self.fallback_threads]
        for thread in threads:
            if thread is not None and thread is not setup.threading.current_thread():
                thread.join()

    def listen(self, callback):
        with self.state_lock:
            self.callbacks.append(callback)

    def unlisten(self, callback):
        with self.state_lock:
            if callback in self.callbacks:
                self.callbacks.remove(callback)

    def _notify(self, event):
        # Events contain only slot/status/revision, never argv, env, key or text.
        for callback in tuple(self.callbacks):
            try:
                callback(dict(event))
            except Exception:
                pass

    def lane(self, lane_id):
        with self.state_lock:
            return next(
                (dict(lane) for lane in self.lanes if lane["id"] == lane_id), None
            )

    def _watch_event(self, event):
        if event["status"] in {
            "restart_pending",
            "restarted",
            "gave_up",
            "port_busy",
            "ownership_refused",
        }:
            alias = self.launches[event["port"]]["alias"]
            if event["status"] == "restart_pending":
                self.crashes[alias] = self.crashes.get(alias, 0) + 1
            self._notify(
                {"lane": alias, "status": event["status"], "revision": self.revision}
            )

    def _restart_owned(self, argv, **_options):
        port = int(argv[argv.index("--port") + 1])
        record = self.launches.get(port)
        if (
            self.existing
            or self.stopping.is_set()
            or record is None
            or port in setup.LAUNCH_FORBIDDEN
            or tuple(argv) != record["argv"]
            or not any(s.port == port and self._owns(s, record) for s in self.servers)
        ):
            raise ValueError("Restart requires our recorded slot and command")
        key_file = setup.write_key_file(self.key)
        command = list(record["argv"])
        command[command.index("--api-key-file") + 1] = str(key_file)
        process = child_pid = None
        try:
            with record["log_path"].open("ab") as log:
                process = setup.subprocess.Popen(
                    command,
                    stdout=log,
                    stderr=setup.subprocess.STDOUT,
                    env=record["env"],
                    **record["options"],
                )
                child_pid = process.pid
            child = setup.LaunchedServer(
                process, port, record["log_path"], record["alias"]
            )
            if not setup.wait_healthy(child, cancelled=self.stopping.is_set):
                raise OSError("Owned model restart did not become ready")
            # The watchdog replays the canonical recorded argv, not the expired
            # temporary credential pathname used by this individual child.
            process.args = list(record["argv"])
            record["process"] = process
            record["pid"] = process.pid
            return process
        except BaseException:
            if process is not None:
                self._cleanup_child(
                    setup.LaunchedServer(
                        process, port, record["log_path"], record["alias"]
                    ),
                    child_pid,
                )
            raise
        finally:
            setup.shutil.rmtree(key_file.parent, ignore_errors=True)

    def _cleanup_child(self, server, pid):
        """Retain failed cleanup ownership so shutdown can try again safely."""
        record = {"process": server.process, "pid": pid, "alias": server.alias}
        if not self._owns(server, record):
            self._notify(
                {
                    "lane": server.alias,
                    "status": "ownership_refused",
                    "revision": self.revision,
                }
            )
            return
        try:
            server.stop(quiet=True)
        except (OSError, setup.subprocess.SubprocessError):
            with self.state_lock:
                self.failed_children.append((server, record))
            self._notify(
                {
                    "lane": server.alias,
                    "status": "cleanup_failed",
                    "revision": self.revision,
                }
            )

    def start_guards(self, args, gpu):
        if self.existing or setup.FallbackPlan is None:
            return
        if not any(
            isinstance(getattr(server, "launch", None), dict) for server in self.servers
        ):
            return
        self.args, self.gpu = args, dict(gpu)
        available = []
        rows = [
            *(
                setup.profile_catalog(gpu.get("profile"), "main")
                or tuple(
                    setup.catalog_entry(row)
                    for row in setup.pins.MODELS
                    if row["role"] == "main"
                )
            ),
            *(
                setup.profile_catalog(gpu.get("profile"), "extra")
                or tuple(
                    setup.catalog_entry(row)
                    for row in setup.pins.MODELS
                    if row["role"] == "extra"
                )
            ),
        ]
        local = setup.scan_local_ggufs(
            [args.models_dir, *setup.model_dirs(here=args.data_dir)]
        )
        paths = {
            setup.Path(entry["path"]).name: setup.Path(entry["path"]) for entry in local
        }
        catalog = []
        for row in rows:
            path = paths.get(row["file"], args.models_dir / row["file"])
            good = (
                path.is_file()
                and path.stat().st_size == row["size"]
                and setup.verified_file(path, row["sha256"])
            )
            model = setup.Model(
                row["label"],
                row["size"],
                path if good else None,
                sha256=row["sha256"],
                available=good,
            )
            self.catalog_entries[model.name] = row
            (available if good else catalog).append(model)
        for server, lane in zip(self.servers, self.lanes):
            record = getattr(server, "launch", None)
            if not isinstance(
                record, dict
            ):  # A partial/legacy launcher cannot be supervised.
                continue
            self.launches[server.port] = record
            self.models[lane["id"]] = setup.Model(
                lane["label"],
                record["size"],
                record["model_path"],
                known_good=False,
                available=True,
            )
        self.fallback_plan = setup.FallbackPlan(
            available, catalog, offline=args.no_download or setup.is_offline()
        )
        if self.launches and setup.Watchdog is not None and setup.watchdog_enabled():
            self.watchdog = setup.Watchdog(
                self,
                process_factory=self._restart_owned,
                allowed_ports=frozenset(self.launches),
                spawn_options={
                    port: dict(row["options"], env=row["env"])
                    for port, row in self.launches.items()
                },
                notify=self._watch_event,
            )

            def supervise():
                while not self.stopping.wait(1):
                    try:
                        with self.lock:
                            self.watchdog.tick()
                    except (
                        OSError,
                        ValueError,
                        RuntimeError,
                        setup.subprocess.SubprocessError,
                    ):
                        self._notify(
                            {"status": "supervisor_error", "revision": self.revision}
                        )

            self.supervisor = setup.threading.Thread(
                target=supervise, name="opos-model-watchdog", daemon=True
            )
            self.supervisor.start()

    @staticmethod
    def _owns(server, record):
        return (
            server.process is record["process"]
            and server.process.pid == record["pid"]
            and isinstance(server.process.pid, int)
            and server.process.pid > 0
            and server.process.pid not in setup.PROTECTED_PIDS
        )

    def record_failure(self, lane_id, job, reason):
        with self.state_lock:
            if (
                self.stopping.is_set()
                or self.fallback_plan is None
                or lane_id not in self.models
            ):
                return None
            attempt = lane_id, job.get("lease"), job["question"]
            if attempt in self.failure_attempts:
                return self.fallback_plan.status(lane_id)
            self.failure_attempts.add(attempt)
            offer = self.fallback_plan.record_failure(
                lane_id, job["question"], self.models[lane_id], reason
            )
            if offer is not None:
                candidate, _label = offer
                self.pending.add(lane_id)
                thread = setup.threading.Thread(
                    target=self._fallback,
                    args=(lane_id, job["question"], candidate),
                    name="opos-model-fallback",
                    daemon=True,
                )
                self.fallback_threads.append(thread)
                thread.start()
            return self.fallback_plan.status(lane_id)

    def _fallback(self, lane_id, question, candidate):
        if self.stopping.is_set():
            with self.state_lock:
                self.pending.discard(lane_id)
            return
        key_file = new_server = new_pid = None
        try:
            with self.lock:
                server = next(s for s in self.servers if s.alias == lane_id)
                old = self.launches[server.port]
                original = self.models[lane_id]
                if not self._owns(server, old):
                    raise ValueError("Refusing an unowned fallback target")
                # Release the slot before slow work; other watchdog slots and
                # phone lane readers continue while this one recovers.
                if self.watchdog is not None:
                    self.watchdog.release(server)
            row = self.catalog_entries[candidate.name]
            allow_download = not (self.args.no_download or setup.is_offline())
            path = candidate.path
            if path is None:
                path, _ = setup.ensure_model(
                    "download", row, self.args.models_dir, allow_download
                )
            if (
                not path.is_file()
                or path.stat().st_size != candidate.size
                or not setup.verified_file(path, candidate.sha256)
            ):
                raise RuntimeError("Fallback file is missing or unverified")
            if self.stopping.is_set():
                raise RuntimeError("Runtime stopping")
            server.stop(quiet=True)
            from gpu_link_health import port_available

            if not port_available(server.port, allowed_ports=frozenset(self.launches)):
                raise RuntimeError("Owned fallback port unavailable")
            key_file = setup.write_key_file(self.key)
            command = setup.server_command(
                old["argv"][0],
                path,
                server.port,
                key_file,
                lane_id,
                old["backend"],
                old["ctx"],
                old["profile"],
                old["device"],
            )
            with old["log_path"].open("ab") as log:
                child = setup.subprocess.Popen(
                    command,
                    stdout=log,
                    stderr=setup.subprocess.STDOUT,
                    env=old["env"],
                    **old["options"],
                )
                new_pid = child.pid
            new_server = setup.LaunchedServer(
                child, server.port, old["log_path"], lane_id
            )
            if not setup.wait_healthy(new_server, cancelled=self.stopping.is_set):
                raise RuntimeError("Fallback model did not become ready")
            if self.stopping.is_set():
                raise RuntimeError("Runtime stopping")
            canonical = list(command)
            canonical[canonical.index("--api-key-file") + 1] = old["argv"][
                old["argv"].index("--api-key-file") + 1
            ]
            child.args = canonical
            record = dict(
                old,
                argv=tuple(canonical),
                model_path=path,
                size=candidate.size,
                process=child,
                pid=child.pid,
            )
            with self.lock:
                server.process, server.launch = child, record
                self.launches[server.port] = record
                if self.watchdog is not None:
                    self.watchdog.adopt(
                        server, dict(record["options"], env=record["env"])
                    )
            with self.state_lock:
                self.models[lane_id] = candidate
                lane = next(lane for lane in self.lanes if lane["id"] == lane_id)
                shown = setup.display_model_label(candidate.name)
                fallback_label = (
                    shown
                    if shown != candidate.name
                    else f"{candidate.name[:23]} (fallback for {setup.display_model_label(original.name)[:23]})"
                )
                lane.update(
                    label=fallback_label,
                    maker=setup.display_maker(
                        candidate.name, setup.maker_of(candidate.name)
                    ),
                    size_mb=candidate.size >> 20,
                    on_gpu=None,
                )
                if self.lanes[0]["id"] == lane_id:
                    lane["lead_label"] = lane["label"]
                    self.on_gpu, self.evidence = None, ["fallback GPU use not measured"]
                self.revision += 1
            self._notify(
                {"lane": lane_id, "status": "fallback", "revision": self.revision}
            )
        except (
            OSError,
            ValueError,
            RuntimeError,
            KeyError,
            StopIteration,
            setup.subprocess.SubprocessError,
        ):
            if new_server is not None:
                self._cleanup_child(new_server, new_pid)
            self.fallback_plan.record_failure(
                lane_id, question, candidate, "model_start"
            )
            self._notify(
                {
                    "lane": lane_id,
                    "status": "fallback_failed",
                    "revision": self.revision,
                }
            )
        finally:
            if key_file is not None:
                setup.shutil.rmtree(key_file.parent, ignore_errors=True)
            with self.state_lock:
                self.pending.discard(lane_id)

    def stop(self):
        gpu = self.gpu if self.servers and not self.existing else None

        def memory_used():
            if gpu is None or gpu.get("backend") == "cpu":
                return None
            try:
                return setup.vram_used_mb(gpu, self.memory_runner)
            except (Exception, KeyboardInterrupt):
                return (
                    None  # A diagnostic must not prevent owned servers from stopping.
                )

        self.stop_supervision()
        failure = None
        children = [
            (server, self.launches.get(server.port))
            for server in reversed(self.servers)
        ]
        children.extend(self.failed_children)
        remaining, seen = [], set()
        for server, record in children:
            if id(server.process) in seen:
                continue
            seen.add(id(server.process))
            if record is not None and not self._owns(server, record):
                self._notify(
                    {
                        "lane": record["alias"],
                        "status": "ownership_refused",
                        "revision": self.revision,
                    }
                )
                continue
            try:
                server.stop()
            except (OSError, setup.subprocess.SubprocessError) as error:
                failure = error
                remaining.append(
                    (
                        server,
                        record
                        or {
                            "process": server.process,
                            "pid": server.process.pid,
                            "alias": server.alias,
                        },
                    )
                )
        self.servers = []
        self.failed_children = remaining
        self.drop_key_file()
        self.key = None
        after = memory_used()
        if after is not None:
            action = "stop" if failure is None else "stop attempt"
            setup.say(f"GPU use after {action}: {after} MiB total.")
        if failure is not None:
            raise failure

    def drop_key_file(self):
        if self.key_file is not None:
            setup.shutil.rmtree(self.key_file.parent, ignore_errors=True)
            self.key_file = None


def fetch_plan(args, info):
    """Download (checked) everything the plan needs. Returns local paths per lane."""
    allow = not args.no_download
    gpu = info["gpu"]
    out = {"adb": None, "binary": None, "models": []}
    if info["runtime"]["type"] == "llama-server":
        out["binary"] = setup.ensure_llama_server(
            args.runtime_dir, gpu, allow_download=allow
        )
        for entry in [info["model"], *info["extras"]]:
            out["models"].append(
                setup.ensure_model(entry["choice"], entry, args.models_dir, allow)
            )
    out["adb"] = setup.ensure_adb(args.runtime_dir, args.adb, allow)
    return out


def looks_like_text(text: str | None) -> bool:
    """True when a reply holds real words (a broken GPU backend can return blank or junk)."""
    words = setup.re.findall(
        r"[A-Za-z]{2,}", setup.re.sub(r"<[^>\s]*>", " ", text or "")
    )
    return len(words) >= 2


def check_lane_output(port: int, key: str, alias: str = ALIAS, timeout=60):
    """Ask the lane for a few words. Returns (ok, detail). Catches GPU backends that
    load and run fast but return empty text (seen: Gemma 3 on an RX 580 via MoltenVK)."""
    import http.client

    request = {
        "model": alias,
        "max_tokens": 48,
        "temperature": 0,
        "stream": False,
        "messages": [
            {
                "role": "user",
                "content": "Say hello to the audience in one short sentence.",
            }
        ],
    }
    effort = setup.os.environ.get("OPOS_GPU_LINK_REASONING_EFFORT", "none").strip()
    if effort and effort != "default":
        request["reasoning_effort"] = effort
        if effort == "none":
            request["chat_template_kwargs"] = {"enable_thinking": False}
    body = setup.json.dumps(request)
    conn = None
    try:
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=timeout)
        conn.request(
            "POST",
            "/v1/chat/completions",
            body,
            {"Content-Type": "application/json", "Authorization": "Bearer " + key},
        )
        response = conn.getresponse()
        if response.status != 200:
            return False, "the model server returned an error"
        raw = response.read(65537)
        if len(raw) > 65536:
            return False, "the model reply was too long"
        message = setup.json.loads(raw)["choices"][0]["message"]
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
    return (
        (True, "ok")
        if setup.looks_like_text(content)
        else (False, "the reply had no readable words")
    )


def start_runtime(args, info, runner=subprocess.run):
    """Bring up the model server(s). Returns a Runtime (lanes[0] = lead model)."""
    gpu = info["gpu"]
    rt = setup.Runtime()
    if info["runtime"]["type"] == "existing":
        url = setup.gpu_link_discover.chat_url(info["runtime"]["url"])
        setup.say(
            f"Using the model server already running here: {info['runtime']['kind']} at {url}"
        )
        rt.existing = True
        model = info["model"]
        served = setup.served_model_label(model.get("label"), model.get("id"))
        if not served:
            raise RuntimeError("Existing server has no usable model label")
        rt.lanes = [
            {
                "id": model.get("id") or "opos-gpu-link",
                "url": url,
                "label": served,
                "maker": setup.display_maker(served, "Local"),
                "lead_label": served,
            }
        ]
        rt.evidence = ["existing server; GPU use not measured"]
        return rt
    rt.memory_runner = runner
    binary = setup.ensure_llama_server(
        args.runtime_dir, gpu, allow_download=not args.no_download
    )
    profile = gpu.get("profile")
    env = setup.runtime_env(binary)
    if profile == setup.PROFILE_RX580:
        env = setup.moltenvk_env(env, binary=binary)
    hidden = setup.hide_nvidia() or gpu.get("nvidia_hidden", False)
    if hidden:
        env = setup.hide_nvidia_env(env)
    ok, detail = setup.probe_binary(binary, env, runner)
    if not ok:
        hint = "" if setup.cpu_has_avx() else " This CPU has no AVX."
        raise RuntimeError(
            f"llama-server cannot run on this computer: {detail}.{hint} "
            "Set OPOS_LLAMA_SERVER to a llama.cpp build made for this computer "
            "(see PLUG-AND-PLAY.md, 'Old computers')."
        )
    devices = (
        setup.classify_devices(setup.list_devices(binary, env, runner), hidden)
        if gpu["backend"] != "cpu"
        else []
    )
    device = None
    if gpu["backend"] != "cpu" and not devices:
        message = (
            f"No usable GPU backend found for {gpu['name']}. "
            "Running on the CPU with a smaller model (answers will be slower)"
        )
        setup.banner([message])
        override = getattr(args, "budget_mb", None)
        note = message
        if hidden:
            note = "NVIDIA hidden (--hide-nvidia or environment). " + note
        gpu = info["gpu"] = dict(
            gpu,
            backend="cpu",
            budget_mb=setup.CPU_BUDGET_MB if override is None else override,
            note=note,
        )
        info["model"], info["extras"] = setup.choose_models(args, gpu, profile)
    else:
        device = setup.pick_vulkan_device(devices, gpu)
        rt.device = device
        if device:
            setup.say(f"Several Vulkan GPUs found; using {device} for {gpu['name']}.")
        elif (
            gpu["backend"] == "vulkan"
            and sum(1 for d in devices if d.startswith("Vulkan")) > 1
        ):
            if gpu.get("forced"):
                raise RuntimeError(
                    f"--gpu {gpu['forced']}: several Vulkan GPUs found and none matched {gpu['name']}, "
                    "so llama.cpp could use the wrong one. Not starting. Use --gpu auto, or hide "
                    "the other GPU."
                )
            setup.banner(
                [
                    f"WARNING: several Vulkan GPUs found and none matched {gpu['name']}.",
                    "llama.cpp will use its default GPU, which may not be the one you chose.",
                ]
            )
        if gpu["backend"] == "vulkan" and devices:
            visible_nvidia = (
                gpu["vendor"] == "NVIDIA"
                or gpu.get("nvidia_present")
                or any(
                    setup.CUDA_DEVICE.match(line) or setup.NVIDIA_NAME.search(line)
                    for line in devices
                )
            )
            if hidden or not visible_nvidia:
                vulkan = next(
                    (line for line in devices if line.startswith("Vulkan")), None
                )
                if vulkan:
                    name = setup.re.sub(
                        r"\s*\(\d+ MiB.*\)$", "", vulkan.partition(":")[2].strip()
                    )
                    setup.say(
                        f"No NVIDIA GPU: using {name} through Vulkan (about {gpu['budget_mb']} MB usable)"
                    )
    rt.gpu = gpu
    rt.key = setup.new_key()
    rt.key_file = setup.write_key_file(rt.key)
    setup.os.environ[setup.KEY_ENV] = rt.key  # for the companion in this process only
    lanes = [info["model"], *info["extras"]]
    taken = []
    try:
        for index, entry in enumerate(lanes):
            model_path, label = setup.ensure_model(
                entry["choice"], entry, args.models_dir, not args.no_download
            )
            port = setup.choose_port(args.port, taken=taken)
            taken.append(port)
            alias = setup.ALIAS if index == 0 else f"{setup.ALIAS}-{index + 1}"
            label = setup.served_model_label(label, entry.get("name")) or alias
            target = "the CPU" if gpu["backend"] == "cpu" else gpu["name"]
            setup.say(f"Loading {label} on {target}.")
            used_before = (
                setup.vram_used_mb(gpu, runner) if gpu["backend"] != "cpu" else None
            )
            server = setup.launch_llama_server(
                binary,
                model_path,
                port,
                env,
                args.log_dir,
                gpu["backend"],
                rt.key_file,
                alias,
                profile=profile,
                device=device,
            )
            rt.servers.append(server)
            if not setup.wait_healthy(server):
                if index == 0:
                    raise RuntimeError(
                        f"llama-server did not become ready; see {server.log_path}"
                    )
                setup.say(f"Extra model {label} did not start; continuing without it.")
                server.stop(quiet=True)
                rt.servers.pop()
                continue
            on_gpu, evidence = setup.verify_gpu(
                server, gpu, runner, devices, used_before=used_before
            )
            if devices and index == 0:
                evidence.insert(0, "devices: " + "; ".join(devices))
            if index == 0:
                rt.on_gpu, rt.evidence = on_gpu, evidence
            gpu_output_bad = False
            if on_gpu and gpu["backend"] != "cpu":
                good, why = setup.check_lane_output(port, rt.key, alias)
                if not good:
                    gpu_output_bad = True
                    setup.banner(
                        [
                            f"The GPU gave unusable output for {label} ({why}).",
                            "Falling back to the CPU for this model (slower, but it answers).",
                            "This is a driver/backend problem, not a setup problem.",
                        ]
                    )
                    server.stop(quiet=True)
                    rt.servers.pop()
                    server = setup.launch_llama_server(
                        binary,
                        model_path,
                        port,
                        env,
                        args.log_dir,
                        "cpu",
                        rt.key_file,
                        alias,
                        profile=profile,
                    )
                    rt.servers.append(server)
                    if not setup.wait_healthy(server):
                        raise RuntimeError(
                            f"llama-server (CPU fallback) did not become ready; see {server.log_path}"
                        )
                    on_gpu, evidence = (
                        False,
                        evidence
                        + ["GPU output was blank; this lane runs on the CPU instead"],
                    )
                    if index == 0:
                        rt.on_gpu, rt.evidence = on_gpu, evidence
            if on_gpu:
                setup.say(f"{label} is ready on the GPU.")
            elif gpu_output_bad:
                setup.say(
                    f"{label} is on the CPU (the GPU backend returned blank text)."
                )
            elif gpu["backend"] != "cpu":
                setup.banner(
                    [
                        f"RUNNING ON CPU - the GPU is NOT being used for {label}.",
                        *evidence,
                        f"Log: {server.log_path}",
                    ]
                )
            served = label
            lane = {
                "id": alias,
                "url": f"{server.base_url}/v1/chat/completions",
                "label": served,
                "maker": setup.display_maker(
                    served,
                    entry.get("maker") or setup.maker_of(entry.get("name") or ""),
                )[:32],
                "on_gpu": on_gpu,
                "gpu_output_bad": gpu_output_bad,
                "port": port,
                "size_mb": entry["size_mb"],
            }
            if index == 0:
                lane["lead_label"] = served
            rt.lanes.append(lane)
    except BaseException:
        rt.stop()
        setup.os.environ.pop(setup.KEY_ENV, None)
        raise
    try:
        rt.start_guards(args, gpu)
    except BaseException:
        rt.stop()
        setup.os.environ.pop(setup.KEY_ENV, None)
        raise
    rt.drop_key_file()  # servers have read it; nothing on disk keeps the key
    return rt


if "setup" not in globals():
    if __package__:
        from . import gpu_link_autosetup as setup
    else:
        import gpu_link_autosetup as setup
