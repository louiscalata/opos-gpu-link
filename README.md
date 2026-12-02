# OPOS GPU Link

Ask one question on a Galaxy Z Flip6 or on the outer screen of a Galaxy Z Fold 8. Compare answers from small models that take turns on the phone. Pair a computer over USB-C to add an optional answer from the computer's GPU model.

## Status

| Status | What it covers |
| --- | --- |
| Available in the full linked configuration | On Galaxy Z Flip6 and Galaxy Z Fold 8, one question can go to several models. Small phone models run one at a time. The computer's GPU model can answer while the phone works through its queue. The scoreboard gives each answer a framed row in Front Page, Bus, or Mixed. Open the full answer, save it to Notes, or rewrite a saved note. Two phones can pair separately with one computer. |
| Available in Info | Open Info → Credits to find the author, licenses and sources offline. The app bundles the full font license texts. |
| Available in Info → Display | Reader mode uses bundled OpenDyslexic or Atkinson Hyperlegible offline. |

A debug APK built from current source includes the scoreboard. The stand-alone service runs on the phone and supports one configured phone model. A paired computer can add an answer. Running several models on the phone requires local model files and the separate OPOS host app, which is maintained outside this public repository.

The only tagged release, `v0.1.0-demo` (26 November 2026), is a historical debug-signed prerelease for sideloading. It predates the later source changes. Build a debug APK from current source. No production-signed release is available. See the [draft notes for the next release](docs/RELEASE-NOTES-NEXT.md).

## How it works

The phone sends the same question to the selected models. The computer can work while the phone processes its local queue. Rows show queued, answering, done, or error. Use Retry on an eligible row to rerun that model's answer. The Front Page device band shows the computer, link status, and phone. After the USB-C link times out, the computer row pauses and keeps the text already shown. Reconnect while the companion and paused turn are still available to let the computer generate a continuation from the retained text. Fastest compares measured elapsed times for completed answers. Longest answer compares current word counts, including partial answers. Both rankings are provisional while answers are pending.

Local model inference and bundled fonts make the setup offline-capable by design. Install the tools and provision model files before going offline. Airplane-mode operation has no published verification.

In the demo, an M5 Pro MacBook ran NVIDIA Nemotron 3.5 Bolt through MLX on Apple silicon. The Flip6 passed two consecutive 10-step scripted rehearsals with phone models and the computer's GPU model. The Fold 8 answered one real six-model question on its outer screen. Build-linked records for those runs are unavailable here. See the [device test procedure](HANDS-ON-RUNSHEET.md) and [question and answer flow](docs/how-it-works.md).

## Requirements

- Galaxy Z Flip6 or Galaxy Z Fold 8 for the setup described here. The APK requires Android 10 or later.
- For the optional computer link, use a USB-C data cable, Android SDK Platform-Tools (`adb`) and Python 3.10 or later. The [companion launchers](companion/SETUP.md#start-the-companion) connect to a compatible local model server on macOS, Windows and Linux.
- The MLX setup below requires Apple silicon, a native arm64 Python environment with MLX LM, and a local Nemotron 3.5 Bolt MLX model directory. See [MLX setup](companion/SETUP.md#mlx-on-apple-silicon).
- A running phone-side service. The [stand-alone service](phone-service/README.md#start-the-phone-service) needs Python 3.11 or later and can serve one local phone model when connected to a local model server. The full phone lineup requires the full OPOS phone setup and its model files.
- JDK 17, Android SDK platform and build tools, and a debug keystore to [build the APK](CONTRIBUTING.md#build-the-apk).

## Quick start

1. [Build and install the debug APK](CONTRIBUTING.md#build-the-apk). For a phone answer, start a compatible model server on the phone, then run `run_link.py` from an on-device Python 3.11 or later terminal with the `--phone-url` and `--phone-model` startup options in the [phone service guide](phone-service/README.md#start-the-phone-service). Open Ask and check that the phone row completes.
   With Termux:Boot installed and an executable startup script configured, Termux can start the local model server and phone service after a reboot. See [startup after reboot](phone-service/README.md#optional-startup-after-reboot-with-termuxboot).

2. To add the computer's GPU model, enable Developer options and USB debugging on the phone. Unlock it, connect a USB-C data cable and approve the debugging prompt only for a computer you control.
3. For MLX on Apple silicon, open a terminal at the checkout root and set `MLX_PYTHON` to the Python executable in your MLX environment and `MLX_MODEL` to the local model directory. Start the companion.

   ```sh
   python3 companion/gpu_link_autosetup.py \
     --backend mlx --mlx-python "$MLX_PYTHON" --mlx-model "$MLX_MODEL" \
     --offline --own-server --no-extras
   ```

   `--offline` disables downloads and uses runtimes and weights already on disk. `--own-server` starts a local model server. `--no-extras` skips extra computer lanes.

4. Compare the six-digit codes shown on the phone and computer. Tap **Allow** on the phone only if they match. Ask a question once the computer's GPU model is ready.

For two phones, connect both and pass `--serial` once per phone when starting the companion. Compare codes and approve pairing on each phone separately. Keep device identifiers out of public reports.

See [companion setup](companion/SETUP.md#start-the-companion) to use a running local model server, and [connection troubleshooting](companion/SETUP.md#unplugging-and-troubleshooting).

## What you can do

- Compare how models explain the same topic, then open the full answer you want to read.
- Save a copy in the app’s Notes and use **Tidy** or **Shorten** with a local on-device model. Ask uses your configured phone model endpoint. Rewrite requires the phone model server to be available at the endpoint specified by `RewriteModel.ENDPOINT`. Review the rewrite before accepting it.
- Choose Front Page, Bus, or Mixed to change how you scan the scoreboard.

## Accessibility

Model states are shown in text. The [device checklist](HANDS-ON-RUNSHEET.md) includes TalkBack and cover-screen checks. In the Android app, open Info → Display and turn on Reader mode. Choose OpenDyslexic or Atkinson Hyperlegible. Both fonts are bundled and work offline.

## USB debugging and privacy

Approving USB debugging grants the trusted computer Android Debug Bridge access, which can include installing apps and running shell commands. GPU Link uses ADB to forward a connection over USB-C. Comparing pairing codes and choosing **Allow** is a separate step. The paired computer receives the questions sent to it and the answers it generates locally.

Approve debugging on a computer you trust. Android's developer options let you revoke debugging authorizations. Other apps on the phone can read questions and answers and can submit, stop or retry questions. During default first pairing, another app can approve its own computer. See the [security policy](SECURITY.md#known-limits) for recovery steps.

Saved notes live in the Android app’s preferences on the phone. Rewrite sends the selected text to the phone’s local model endpoint. Applying the preview saves the replacement text to the same note.

## Docs and contributions

Browse the [GPU Link documentation site](https://louiscalata.github.io/opos-gpu-link/) or the [documentation in the repository](docs/).

See [Contributing](CONTRIBUTING.md) for builds, tests, issues, and pull requests. Report vulnerabilities privately using the [security reporting instructions](SECURITY.md).

## Licenses

Project source is [Apache-2.0](LICENSE). See [NOTICE](NOTICE) and [third-party terms](THIRD_PARTY.md) for fonts and dependencies. Model weights are provisioned separately and have their own terms. Review the terms attached to the artifact you use.

## What you will see

The full OPOS setup used in the demo shows these model rows. The stand-alone phone service supports one local phone model.

| Card | Model | Maker | Role |
| --- | --- | --- | --- |
| Computer | Nemotron 3.5 Bolt | NVIDIA | Computer's GPU model |
| Phone lead | AceInstruct 1.5B | NVIDIA | Lead phone model |
| Phone `m1` | Nemotron Mini 4B | NVIDIA | Phone model |
| Phone `m2` | Qwen3.5-2B | Qwen (Alibaba) | Phone model |
| Phone `m3` | LFM2 1.2B (baseline) | Liquid AI | Baseline (comparison) |
| Phone `m4` | Granite 4.1 3B | IBM | Phone model |

## Recorded model files

NVIDIA’s [Bolt model card](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Bolt-E4B-4GB#licenseterms-of-use) identifies Google’s Gemma 4 as the base model and lists Apache-2.0 for Gemma 4 alongside OpenMDW-1.1 for Bolt. For the exact Qwen3.5-2B or Granite 4.1 3B artifact you use, see the model's own page.

This inventory covers previously recorded GGUF files. The MLX quick start uses a separate model directory. Recorded hashes were computed with `shasum -a 256`. Qwen3.5-2B and Granite 4.1 3B have no recorded size or SHA-256 here.

| Where | Model | File | Size | SHA-256 | License |
| --- | --- | --- | --- | --- | --- |
| Apple silicon (Metal) | [NVIDIA Nemotron 3.5 Bolt E4B 4GB, Q4_K_M](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Bolt-E4B-4GB) | `Nemotron-3.5-Bolt-E4B-Q4_K_M.gguf` | 6.18 GB (6,180,446,208 bytes) | `c8af2b8aea10a690a1d9491db744a9446660173cb38fc489612b556615a69612` | OpenMDW-1.1 |
| Phone lead | [NVIDIA AceInstruct 1.5B, Q4_K_M](https://huggingface.co/bartowski/nvidia_AceInstruct-1.5B-GGUF) (community quant) | `nvidia_AceInstruct-1.5B-Q4_K_M.gguf` | 1.12 GB (1,117,318,944 bytes) | `103b7fa617d2b3c2d6e168a878b9b5e3710d19d178bf4b890acf0fac2abafadb` | CC-BY-NC-4.0 |
| Phone `m1` | [NVIDIA Nemotron Mini 4B Instruct, Q4_K_M](https://huggingface.co/bartowski/Nemotron-Mini-4B-Instruct-GGUF) (community quant) | `Nemotron-Mini-4B-Instruct-Q4_K_M.gguf` | 2.70 GB (2,697,387,072 bytes) | `2bf02846dbd45e9580b9338b90505fb54e00d185713d4b7f06699e2d5d298e48` | NVIDIA Community Model License |
| Phone `m3` (baseline) | [LFM2 1.2B (Liquid AI)](https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF) | `LFM2-1.2B-Q4_K_M.gguf` | 0.73 GB (730,893,248 bytes) | `55175400e3f509a9616227afeffd58d87e80b9f628a5d3d54ada884d85221fed` | [LFM Open License v1.0](https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF/blob/main/LICENSE) |

### Comparison model

Only the Gemma file's size was recorded in that inventory.

| Where | Model | File | Size | SHA-256 | License |
| --- | --- | --- | --- | --- | --- |
| Computer, comparison only | [Gemma 4 26B (Google)](https://huggingface.co/google/gemma-4-26B-A4B-it-qat-q4_0-gguf) | `gemma-4-26B_q4_0-it.gguf` | 14.44 GB (14,439,363,584 bytes) | Not recorded | Apache-2.0 |
