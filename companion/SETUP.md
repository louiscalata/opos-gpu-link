# OPOS GPU Link setup

## Before you connect

- Use Python 3.10 or later and Android SDK Platform-Tools. The headless companion uses the Python standard library. Install Tk only if you want the optional desktop window. On macOS and Linux, the companion uses `lsof` to verify that adb owns the loopback forward. Windows uses PowerShell's TCP connection and process commands for that check.
- The companion sends questions to the computer's GPU model through a compatible local model server. For the direct launchers below, start the server first. Choose an available port such as 1235 or 8000 and note the model ID it reports. The [MLX quick start](../README.md#quick-start) starts its own server on Apple silicon.
- On the phone, enable Developer options and USB debugging. Use a data-capable USB cable, unlock the phone, and approve the computer's USB debugging prompt. Run `adb devices -l` to check for an authorized USB device. When using an explicit adb path, use that same executable for the check and for the companion. On Linux, your account needs permission to access the USB device. If access is denied, consult your distribution's Android USB or udev setup.
- Start the launcher as your regular user. Pairing defaults to `~/.config/opos-gpu-link` on macOS/Linux and `%LOCALAPPDATA%\OPOS\GPU Link` on Windows. New POSIX pairing directories use mode 0700 and saved key files use mode 0600. If you supply an existing POSIX directory, ensure that it is yours and has mode 0700. On Windows the saved pairing is encrypted with current-user DPAPI. For a custom Windows directory, make a best-effort check in **Properties → Security** that its ACL limits access to your user, subject to system or administrator policies.

The two computer lanes used Gemma 4 26B-A4B (QAT Q4_0) through llama.cpp Metal on an M5 Pro MacBook and NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context). Both ran under launchd. See the [operator runbook](../docs/demo-runbook.md) for two-lane preflight and the Gemma-only fallback.

## Start the companion

Run the commands from `companion/` and replace `MODEL_ID` with the ID your server reports.

| Platform | Command |
| --- | --- |
| macOS | `./run-mac.sh --model MODEL_ID` |
| Windows PowerShell | `.\run-windows.ps1 --model MODEL_ID` |
| Linux | `./run-linux.sh --model MODEL_ID` |

The launchers pass `--headless --always-allow`. Linux runs directly in the terminal without systemd or sudo. All three accept `--key-dir DIRECTORY`, `--serial SERIAL` and `--adb PATH`. Use `--serial` if multiple authorized USB phones are attached. Windows accepts the full path to `adb.exe` and the other platforms accept the path to `adb`. Linux checks `PATH`, then `~/Android/Sdk/platform-tools/adb`, then `/usr/bin/adb`. The `OPOS_GPU_LINK_PYTHON` environment variable overrides the launcher's Python executable.

In `start-windows.ps1`, set `OPOS_GPU_LINK_PYTHON` to a command name or the full path to an executable or `.ps1` script. This launcher checks for Python 3.10 or newer.

Use `--lm-url http://localhost:8000/v1` to choose a model server, or pass the full chat-completions route with `--server`. If neither is set, the companion uses a model server it finds only when there is exactly one on an allowed port. Otherwise it keeps the existing 1235 default. Continue to pass `--model` or set `OPOS_GPU_LINK_MODEL`.

On first pairing, compare the six-digit code in the phone’s “Pair with …?” prompt with the companion’s code, then tap **Allow** on the phone. The headless terminal prints “Compare code NNN NNN on the phone. Tap Allow there.” The windowed companion shows a **Pairing code** dialog. While no computer is paired, Allow needs no pairing key, so a fresh phone or a phone after Forget can pair. A reconnect can reuse a trust grant that is still active. If the grant has expired, the launcher needs permission again. Press Ctrl-C to stop the launcher and let it remove its own forward.

The companion also gives the phone app its pairing key over USB. After each connect it asks the phone service for the key over the signed link (the phone service makes a new key whenever the paired computer changes, so the companion never reuses an old one), then writes it into the GPU Link app's private storage with `run-as`. The key goes only on adb's standard input; it is never shown, logged or saved on this computer. Once a computer is paired, Allow, Not now, Reopen and Forget on the phone need that key; without it the app says "Plug the phone into the paired computer with the companion running, then try again." If it cannot be delivered, the status line says "Phone app could not get its pairing key; Allow and Forget on the phone will not work until it does." and answering continues. This happens with an older phone service, or when the app is not debuggable. While connected, the companion retries key delivery after 5 seconds. After further failures, it waits 15 seconds, then 60 seconds, then 5 minutes between later attempts. Answers can continue during retries. It stops when the phone disconnects and tries delivery again after reconnecting. When a retry succeeds the status line returns to "Ready for questions on the phone."

## Start at login (macOS)

To have the companion running whenever you sign in to your Mac, install the per-user LaunchAgent from `companion/`:

```
python3 gpu_link_login_agent.py install --model-path /path/to/model.gguf --serial SERIAL --adb /path/to/adb
```

It writes `~/Library/LaunchAgents/os.opos.gpulink.companion.plist` and starts the companion now and at later logins. It runs `gpu_link_autosetup.py --offline --strict-ports --own-server --no-extras --no-pause --port PORT` from this checkout, restarts after a crash (not after a clean exit), and logs to `~/Library/Logs/OPOS GPU Link/`. PORT is the configured companion port. Add `--no-start` to install it for the next login only. No admin rights are needed. `status` shows whether it is loaded, `print` shows the plist without installing it, and `uninstall` stops and removes it. The phone still asks once before it uses a new computer.

## Deploy from an SSH host

From a checkout, run `tools/demo-deploy.sh REF SSH_HOST [ADB_SERIAL [ADB_PATH [MODEL_PATH]]]`. `REF` is the branch or commit to deploy and `SSH_HOST` is the SSH host alias of your own Mac; the remaining values identify the authorized phone and its Bolt model on the host. Set `DEMO_SSH_CONFIG` or pass `--ssh-config FILE` when the host alias is in a separate SSH config. It exports the ref, builds and verifies the APK using the host's own debug keystore, backs up app data, installs with `adb install -r`, installs the login agent, and waits for the companion readiness line. JDK 17 and Android SDK build-tools 37.0.0 are detected in common locations; pass `--java-home DIR` and `--android-sdk DIR` to select them explicitly. The previous companion plist and runtime are retained for recovery if the new agent does not become ready. Add `--smoke-question TEXT` to send a question on the inner display and confirm the answer-started log line. `--dry-run` prints the host commands without connecting. The host needs Python 3.10 or newer, `grep`, and the macOS `plutil` and `launchctl` tools.

## Find local model servers

Append `--discover` to any launcher. For example:

```sh
./run-linux.sh --discover --probe-url http://localhost:9001/v1 --json
```

This search checks each explicit `--probe-url`, a loopback `OPENAI_BASE_URL`, and the built-in loopback ports 1235 and 8000. It sends only `GET /v1/models` with a two-second timeout per address. Each result includes the server address, a best-effort server kind and model IDs. A generic result is common when a server omits identifying details. The same report shows whether `lms`, `llama-server` and `ollama` are on `PATH` and where they were found. The programs are never run.

Ports 1234, 1236, 8080, 8081, 8765, 8767, 11434, 11435 and 4173 require both an exact `--probe-url URL` and `--allow-protected-port`. To use a model server on one of these ports, also pass that same URL to `--lm-url` or `--server`. Automatic selection always skips protected ports.

## Models and memory

Keep the lead computer model in `--model`. Add up to three more models from the same OpenAI-compatible chat endpoint with repeatable `--extra-model ID:LABEL:MAKER` flags. Replace the placeholders below with IDs, labels, and makers from your local server. Quote an entry when its label or maker contains spaces. Model IDs may contain slashes. All three launchers forward the flags unchanged:

```sh
./run-linux.sh --model MODEL_ID \
  --extra-model 'EXTRA_ID:EXTRA_LABEL:EXTRA_MAKER'
```

On macOS use `./run-mac.sh` with the same arguments. On Windows PowerShell use `.\run-windows.ps1 --model MODEL_ID --extra-model 'EXTRA_ID:EXTRA_LABEL:EXTRA_MAKER'`. Use `--models-file models.json` instead of the flags to load an ordered JSON object:

```json
{"models":[{"id":"EXTRA_ID","label":"EXTRA_LABEL","maker":"EXTRA_MAKER"}]}
```

The optional `gpu` field on each JSON model can describe its computer GPU with `name` (up to 64 printable characters), `memory_mb` (nonnegative integer), and `driver` (up to 32 printable characters). The list is limited to three unique IDs, distinct from the lead model ID, and a 2,048-byte JSON file. The phone shows these models as `g1`–`g3` next to the lead `gpu` lane. A single question can start the lead, all ready extra computer lanes, and the phone lanes together. Each computer lane owns its stream and saved byte offset; the companion sends at most one text post per second per lane when fan-out is enabled, keeping the phone's existing four-posts-per-second limit.

The lead model still gets a one-token streamed check at its server. Extra model IDs use the existing `--lm-url` or `--server` address; the companion never calls a load or unload API. Each extra model gets that check only on first use. While an extra model loads for the first time, its phone card says **Waiting for its turn…**. If an extra model fails that check or its stream, only that lane fails with the safe `server` code. `OPOS_GPU_LINK_REASONING_EFFORT` applies to every stream and preflight request; its default is `none`. Set it to `default` to omit the field.

LM Studio can load an available model on the first inference request when just-in-time (JIT) loading is enabled. That first request can take longer than later requests, so check that the companion's warmup completes. A standard single-model `llama-server` process loads the model it was configured with at startup. Use separately configured instances for separate models in that mode. If your llama.cpp build offers router mode, loading behavior depends on its router configuration.

Approximate starting points for one model with roughly 4-bit weights and modest context:

| Available hardware | Model size to try | Sizing considerations |
| --- | --- | --- |
| 12 GB VRAM | 7–8B | Start with one model and a short context. |
| 16 GB VRAM | 8–14B | Check headroom for cache growth before increasing context. |
| 24 GB VRAM | 14–24B | Larger models can fit depending on quantization, context and runtime overhead. |
| 64 GB unified memory | 30–32B | Leave room for the OS and other applications. Check the accelerator's working-set limit. |

Include weights, KV cache, and runtime buffers for every model that may be resident together. Reduce context, concurrency, or quantization size if warmup hits memory pressure. These ranges are estimates, not measured results.

## Unplugging and troubleshooting

If you unplug during a computer answer, the row can show Paused and keep the text already shown. When you plug back in, the answer can continue from the saved text if the companion reconnects and the paused turn is still available. Phone answers can continue. A new generation uses the saved text as context, so the continuation can differ from an uninterrupted answer. If no extra models are configured, the original single-lane protocol remains in use. A companion configured with extras falls back to the lead lane when an older phone refuses the extension.

- **Waiting for a phone** — check the cable and USB debugging approval. If multiple devices are authorized, use the intended USB serial explicitly.
- **Cannot verify a forward** — check that `lsof` is on `PATH` on macOS/Linux, or that Windows PowerShell can inspect local listener owners. Use the same adb executable that owns the listener.
- **No model server found** — confirm the running server's address and port and add its URL with `--probe-url`. The search expects an unauthenticated OpenAI-compatible models response. Check the port restrictions above.
- **Checking the model.** — compare the reported ID with `--model`. Check whether the model server can stream answers and has memory to load the model.
- **Replug doesn't continue the answer** — confirm that the companion is still running and that the phone retained the paused turn. See [Start the companion](README.md#start-the-companion) for pairing rejection.

## Old computers

Before it loads a model, the companion runs `llama-server --version`. If that fails, it stops with **llama-server cannot run on this computer** and the reason, for example an illegal instruction or a missing library. On an older computer the usual cause is a CPU without AVX, which the official llama.cpp builds need.

- **Intel Mac without AVX** — the official macOS x64 llama.cpp cannot start there. The Intel Mac bundle carries GPU Link's own no-AVX llama.cpp build and checks it against its pinned SHA-256 before use. If the Mac's graphics card is not one GPU Link has verified, the companion uses the CPU with a smaller model. When you run from this checkout instead of the bundle, that build is not included.
- **Any other computer** — set `OPOS_LLAMA_SERVER` to the full path of a `llama-server` built for this computer, then start the companion again. When it is set, the companion uses that file instead of its bundled or downloaded runtime.

To make an Intel Mac bundle, run `pack_noavx_vulkan.py` once on an Intel Mac that built `llama.cpp` so it writes the complete pin, including the SHA-256 of every file, into `gpu_link_pins.py`.

First build llama.cpp in its checkout with Vulkan on and every AVX option off:

```sh
cmake -B build-vulkan -DGGML_VULKAN=ON -DGGML_NATIVE=OFF -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF
cmake --build build-vulkan --config Release --target llama-server
```

The packer copies these settings from `CMakeCache.txt` into `MANIFEST.json` under `cmake`, but it does not check them. Before you use the pin, open `MANIFEST.json` and confirm each AVX option reads `OFF`.

Set the four path variables below for your build, SDK, source and output directories. Then package it.

```sh
python pack_noavx_vulkan.py \
  --build "$LLAMA_BUILD_DIR" \
  --sdk "$VULKAN_SDK_DIR" \
  --llama-src "$LLAMA_SOURCE_DIR" \
  --out "$BUNDLE_OUTPUT_DIR" \
  --pins gpu_link_pins.py
```


The summary it prints leaves out that file list, so do not paste it by hand; if you need to copy the pin, use `pin.json` in the `--out` folder. Then pass the archive to `build_bundle.py --noavx-vulkan`.

## Checks

Host tests and the public unit suites are documented in this repository ([companion tests](README.md#tests) and `android/scripts/run-host-tests.sh`). The fake LM Studio HTTP test binds an ephemeral loopback port when the host permits it. The Windows test run, USB unplug/replug, real LM Studio loading, and device rendering remain operator checks.

## LM Studio note: preload extra computer models

LM Studio's just-in-time loading keeps only one auto-loaded model at a time. If two extra models are both cold when a question arrives, loading one can evict the other and one lane fails. Before asking a question, load each extra model explicitly with `lms load EXTRA_ID`. Explicitly loaded models stay resident next to the lead model. Check with `lms ps`.

## Answer checks and recovery

See [Streamed answer checks](README.md#streamed-answer-checks) and [Model recovery and validation](README.md#model-recovery-and-validation) in the companion guide.

## MLX on Apple silicon

The managed launcher defaults to llama.cpp. To use MLX, supply a local directory
with MLX weights, tokenizer and config, and a native arm64 Python environment
with [mlx-lm 0.32.2](https://github.com/ml-explore/mlx-lm/releases/tag/v0.32.2).
Stage both existing local assets inside the deployment's `companion/runtime/`
directory, then test startup without a phone. Staging copies on Apple silicon
use APFS clones when available and never fetch packages or models.

```sh
python3 gpu_link_mlx_stage.py \
  --mlx-python /absolute/path/to/mlx-venv/bin/python \
  --mlx-model /absolute/path/to/mlx-model \
  --runtime-dir runtime
python3 gpu_link_autosetup.py --backend mlx \
  --mlx-python "$PWD/runtime/mlx-venv/bin/python" \
  --mlx-model "$PWD/runtime/mlx-models/mlx-model" --no-phone --offline
```

The server binds to loopback on a free port and uses the supplied directory
offline. It serves one model and exposes no slot or prompt-cache controls to the
companion. The llama.cpp GGUF catalog, fallback swaps and perplexity judge
apply to the llama.cpp backend.

The staged manifest lets `gpu_link_login_agent.py print --backend mlx` resolve
both paths in the deployment tree. Use `install` in place of `print` when ready
to switch the login agent. Remove `--no-phone` to link a phone. The deployment
helper accepts host-local `--backend mlx --mlx-python PATH --mlx-model DIR`
and stages both assets before installing its agent. A bundle can carry the same
sidecar runtime without a download:

```sh
python3 build_bundle.py --no-adb --with-mlx \
  --mlx-python /absolute/path/to/mlx-venv/bin/python \
  --mlx-model /absolute/path/to/mlx-model
```

The bundle's `runtime/` sidecar contains the copied environment and model.
Pass those paths with `--backend mlx --mlx-python … --mlx-model …` to its
launcher. Run the real-server smoke test with the staged Python from
`companion/` to verify streaming, cancellation and restart.

```sh
OPOS_GPU_LINK_MLX_SMOKE_MODEL="$PWD/runtime/mlx-models/mlx-model" \
  runtime/mlx-venv/bin/python -B -m unittest test_gpu_link_backend.MlxSmoke -v
```
