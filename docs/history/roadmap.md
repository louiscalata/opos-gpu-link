Historical roadmap. The companion accepts repeated serial options, with simultaneous use verified in simulation only. Both MLX and llama.cpp are implemented. The managed launcher defaults to llama.cpp.

# GPU Link roadmap

## Multi-phone companion

- Finding: the login agent, autosetup, and companion select one serial; `Companion` owns one phone's forward, pairing, health, and worker state.
- Change: carry repeated serials through all three entry points and coordinate one `Companion` per selected phone while sharing the existing model runtime.
- Change: queue bounded model-generation turns so a long answer yields to another phone, and identify each phone in status and logs.
- Test: add failing fake-adb and fake-server behavior tests, then run the companion suite and Ruff. Native phone and live-install checks remain for a separate host session.

Status: implementation and fake-device checks are complete on `companion/multi-phone`. The next gate is a deliberate login-agent reinstall and two-phone device check by the host owner.

## Mac model backend

- Finding: the managed companion needed an MLX server path without GGUF fallback models, llama.cpp slot controls, or a live-install dependency.
- Change: route model HTTP and managed readiness through `ModelBackend`; start local `mlx_lm.server`, stage an existing MLX environment and model inside a deployment tree, and keep llama.cpp as the default.
- Test: run both fake-server contracts, the unchanged companion and tools suites, a real MLX stream/cancel/restart smoke test, a temporary deployment check, and a 50-round two-phone simulated soak.

Status: local backend, packaging, and simulated-soak checks are complete on `companion/model-backend`. The live login-agent switch and physical phone checks remain for an explicitly authorized host operation.

## MLX hardening

- Warm start: generate a tiny answer after each owned MLX launch and restart. The fake contract, real MLX stream/cancel/restart smoke, companion suite, tools suite, and Ruff passed. On this Mac, the first content token took 1.017 s without warmup and 0.048 s after warmup in separate fresh-server runs.
- Prompt cache: installed `mlx-lm` 0.32.2 reuses repeated system prefixes. The owned server now sets a two-entry cache. A 5,301-token prompt took 1.716 s for the first content token with 4 cached tokens and 0.056 s on repeat with 5,289 cached tokens. The installed server does not apply `--prompt-cache-bytes` as a persistent cache limit, so the memory guard uses the entry count and MLX allocator limits.
- Memory guard: the managed wrapper applies a 12 GiB memory and wired limit and a 512 MiB free allocator cache limit on this 64 GiB Mac, then prevents `mlx-lm` from raising the wired limit during generation. Real MLX checks confirmed the configured values and that an invalid model leaves the owned process stopped. MLX documents its memory limit as a guideline, so this is not a hard guarantee against system swap.
- Crash recovery: a real MLX child was killed after first answer text. The companion sent `error=server` for that lease, presented the restart as an error, observed `restart_pending` and `restarted`, then completed a new answer through `RuntimeSource` and `AnswerWorker`. The existing llama.cpp resume path remains covered separately.
- Long answers: ten overlapping pairs from two simulated phones completed 20 of 20 real MLX answers, each at least 1,043 bytes, with no stuck states. First-token p50/p95 was 0.051/1.061 s; completion p50/p95 was 7.803/8.896 s. The owned server stopped, and the system-wide swapout counter did not increase during the run.
