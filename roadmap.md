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
