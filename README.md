# OPOS GPU Link

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/banner-dark.svg">
  <img src="docs/banner-light.svg" width="1280" height="320" alt="OPOS GPU Link wordmark with a two-part check.">
</picture>

Compare answers from a local phone model and an optional computer model over USB-C. Multiple phone models require the separate OPOS host app and local model files.

[Build from source](#quick-start) · [Galaxy Z Flip6 scoreboard (build 68352ae)](docs/captures/flip6-68352ae-done.png) · [Waiting after Stop](docs/captures/flip6-68352ae-waiting.png) · [Browse the project site](https://louiscalata.github.io/opos-gpu-link/)

![The phone service and computer companion exchange questions and answers over USB-C. The companion uses a local model server such as llama.cpp. The phone app shows answers on the Front Page.](docs/diagrams/system.svg)

The Android app shows each answer in its own row.

## Demo build and measured speeds

The demo build is 608f8e2 with the auto-start integration at e7b1fdb, installed on the Flip6 and Fold 8 since 7:42 AM PST on 8 December 2026. As of 8 December 2026, the demo source has not been pushed to GitHub.

The earlier 6 December 2026 demo build, 751eb7d, was built from the branch polish/band-rows, the open draft pull requests #339, #340 and #326, and further commits that exist only in the local build tree; as of 6 December 2026, GitHub main does not contain it. Compared with 68352ae it adds the redesign (#361, #364, #400), the layouts decided by window size, posture and folding features (#409, #413, #417) and the cleanup #330, which are merged into polish/band-rows but not into main, and the fixes #339 and #340 and the cleanup #326, which are open drafts against polish/band-rows. It also makes the redesign's Ledger look (option C) the default, shows the OPOS logo beside the title and the state of each unfinished row, includes fixes to the main screen and to the Info, History, Settings and Model Selection screens, and shortens the launcher label to GPU Link. The build's code has no wireless connection path (a code search at 751eb7d, not a phone measurement); the 6 December rehearsal used USB-C only. On 6 December 2026 build 751eb7d passed a one-phone and a two-phone mirror rehearsal, each with a live question, and the preflight check reported READY with 0 failures and 7 warnings. Its commit was not pushed to GitHub as of 6 December 2026, so it is not linked here.

Build 751eb7d was built and signed with the official certificate below on 6 December 2026. That day it was installed on the Galaxy Z Flip6 and the Galaxy Z Fold 8, and each installed hash matched the 751eb7d APK SHA-256 below. On each phone, a run of 10 questions was recorded as 10 of 10. On the Fold 8, 39 of the 40 answers held the expected number; the Flip6 answer text was not measured.

Measured on build 68352ae: Galaxy Z Flip6 main passed 10/10 rehearsal steps on 68352ae, with zero lost Sends and zero Send retries. The speeds below were measured on 68352ae and were not re-measured on 751eb7d.

Galaxy Z Flip6 main, connected over USB-C to an M5 Pro MacBook:

| Model | Runs on | Cool decode tok/s | Hot decode tok/s |
| --- | --- | ---: | ---: |
| NVIDIA Llama 3.1 Nemotron Nano 4B | MacBook GPU over USB-C | 81.20 | 81.88 |
| Nemotron 3.5 Bolt | MacBook GPU over USB-C | 62.52 | 63.29 |
| AceInstruct 1.5B | On the phone | 5.16 | 2.53 |

Cool means Android thermal status 0 at Send; hot means status 2 at Send. Bolt’s cool decode rate was 12.12× the on-phone AceInstruct rate. Decode rates measure token generation, not total answer time. MacBook rates pool logged decode samples across matched segments. This compares different models on different devices.

Source: Flip6 USB-C decode measurements, logs, and install and rehearsal receipt for 68352ae. [Facts and source references](docs/facts/gpu-link-facts.json).

APK SHA-256 of the installed demo build (e7b1fdb): `cb27d288031229c9ff0738dd0279118cd6c5c67d611e3886e888d55f8d24305a`.

APK SHA-256 of build 751eb7d: `26e7f8552e161482bf133557e5aa529043116b41f0d6662cc688699645938f15`.

APK SHA-256 of build 68352ae, measured above: `c5e49d4e497316f4ee2bfe490b59d3f561aea2e9ea0f144c89e53fd3c55fa701`.

Official signing certificate SHA-256, all three builds: `341970398ba0be4b007a0054a680eea314a02331e0e20867869071c3200141fb`.

Physical cable disconnect, cover rendering and TalkBack speech were not verified on 68352ae. On 751eb7d, physical cable disconnect and reconnect, a real hand close (keyguard behavior may differ), TalkBack (including speech), the Info screen with no MacBook paired, the midnight date refresh and the look of the mirror window were not verified. A simulated close of the Fold 8 kept the app in front. A simulated close of the Flip6 (`cmd device_state state 0`, twice, 16 to 20 seconds each, then reset) left the app process alive (same pid, crash buffer 0) and the phone awake and unlocked; the cover display showed the phone's own cover home screen, not the OPOS app, and after the reset the app was back in front. Older checks below retain their measured build IDs.

## Status

The only tagged release, `v0.1.0-demo` (26 November 2026), is a historical debug-signed prerelease for sideloading. The scoreboard is available in a [debug APK built from source](#quick-start). See the [draft notes for the next release](docs/RELEASE-NOTES-NEXT.md).

## How it works

- [Pair the computer](docs/how-it-works.md#pairing-and-trust) by comparing codes and tapping **Allow** on the phone.
- [Ask one question](docs/how-it-works.md#one-questions-journey) and follow each model’s answer in its own row. Phone models run one at a time. The computer can run alongside them.
- [See what stays where](docs/how-it-works.md#what-stays-where), including where Notes and Rewrite run.

Local model inference and bundled fonts make the setup offline-capable by design. Install the tools and provision model files before going offline.

In the earlier 3 December 2026 rehearsals on 67d8855, the two computer lanes used Gemma 4 26B-A4B (QAT Q4_0) through llama.cpp Metal on an M5 Pro MacBook and NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context). Both were supervised by launchd. Before the two-lane run on 3 December 2026, Bolt ran through MLX and later llama.cpp. Build d2efd27 used Gemma alone.

The NVIDIA presentation lineup replaces the primary computer lane with NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0. Bolt remains the second computer model. The phone lead is NVIDIA AceInstruct 1.5B and the phone pool contains NVIDIA Nemotron Mini 4B. See the [deployment runbook](docs/demo-runbook.md).

## Historical verification

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or app not responding (ANR) lines and 0.00 MiB swap growth. The build remained installed after the run.

The unsent-Send notice was visible with the composer closed in Dark and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed.

On candidate 7ada976, one soak ask timed out. The draft stayed in place. The cause is unknown.

On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. The phone rows used NVIDIA AceInstruct 1.5B and Nemotron Mini 4B. The computer rows used NVIDIA Nemotron 3.5 Bolt and NVIDIA Llama 3.1 Nemotron Nano 4B. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On the third attempt, with TalkBack on, all nine checked labels were present and all four Done states were exposed to the screen reader. The run did not verify automatic spoken Done announcements or the unsent-Send notice under TalkBack. On the second attempt, on USB power, 10/10 asks reached Done on all four rows. The battery read 100% in every sample and its highest sampled temperature was 34.4 °C. No sample showed thermal throttling. Power draw was not measured.

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. See the [device test procedure](HANDS-ON-RUNSHEET.md) and [results by build](https://louiscalata.github.io/opos-gpu-link/compatibility.html#results).

## What you will see

Build 68352ae uses these rows. The public phone service supports one local model. Multiple phone models require the separate OPOS host app and local model files. Captures show build 68352ae on the Galaxy Z Flip6 main screen (dark theme). The phone owner label is masked. Full-size captures are linked at the top of this page.

| Row | Model | Maker | Role |
| --- | --- | --- | --- |
| Computer | NVIDIA Llama 3.1 Nemotron Nano 4B | NVIDIA | Computer's GPU model |
| Computer | NVIDIA Nemotron 3.5 Bolt E4B Q4_K_M (4,096 context) | NVIDIA | Second computer lane |
| Phone lead | NVIDIA AceInstruct 1.5B | NVIDIA | Lead phone model |
| Phone `m1` | Nemotron Mini 4B | NVIDIA | Phone model |

## Requirements

- Galaxy Z Flip6 or Galaxy Z Fold 8 for the setup described here. The APK requires Android 10 or later.
- For the optional computer link, use a USB-C data cable, Android SDK Platform-Tools (`adb`) and Python 3.10 or later. The [companion launchers](companion/SETUP.md#start-the-companion) connect to a compatible local model server on macOS, Windows and Linux.
- The MLX setup below requires Apple silicon, a native arm64 Python environment with MLX LM, and a local Nemotron 3.5 Bolt MLX model directory. See [MLX setup](companion/SETUP.md#mlx-on-apple-silicon).
- A running phone-side service. The [stand-alone service](phone-service/README.md#start-the-phone-service) uses Termux with Python 3.11 or later and can serve one local phone model when connected to a local model server. The full phone lineup requires the separate OPOS host app and local model files.
- JDK 17, Android SDK platform and build tools, and a debug keystore to [build the APK](CONTRIBUTING.md#build-the-apk).

## Quick start

1. For USB installation or the computer link, enable Developer options and USB debugging on the phone. Unlock it, connect a USB-C data cable and approve the debugging prompt only for a computer you control.
2. [Build and install the debug APK](CONTRIBUTING.md#build-the-apk). Open GPU Link from your app list after installation.
3. Start a compatible model server on the phone, then run `run_link.py` in Termux with the `--phone-url` and `--phone-model` options in the [phone service guide](phone-service/README.md#start-the-phone-service). An example Ask base URL is `http://127.0.0.1:8080/v1`.
4. Open Ask, send a question and check that you can open the completed phone answer.

For optional startup after reboot, see [the Termux:Boot instructions](phone-service/README.md#optional-startup-after-reboot-with-termuxboot).

### Add the computer’s GPU model (optional)

The managed companion defaults to llama.cpp (used on Metal for the two-lane setup). See [companion setup](companion/SETUP.md#start-the-companion) for other local servers. The steps below cover the earlier Nemotron setup with MLX.

1. Launch the companion. For MLX on Apple silicon, start from the checkout root with `MLX_PYTHON` set to the Python executable in your MLX environment and `MLX_MODEL` set to the local model directory.

   ```sh
   python3 companion/gpu_link_autosetup.py \
     --backend mlx --mlx-python "$MLX_PYTHON" --mlx-model "$MLX_MODEL" \
     --offline --own-server --no-extras
   ```

   `--offline` disables downloads and uses runtimes and weights already on disk. `--own-server` starts a local model server. `--no-extras` skips extra computer lanes.

2. Compare the six-digit code in the phone’s “Pair with …?” prompt with the code in the companion’s terminal or, for a windowed launch, its Pairing code dialog. Tap **Allow** on the phone only if they match. Ask a question once the computer's GPU model is ready.

For two phones, connect both and pass `--serial` once per phone when starting the companion. Compare codes and approve pairing on each phone separately. Running both at once has passed simulated checks only and has not been verified on two physical phones. Keep device identifiers out of public reports.

See [companion setup](companion/SETUP.md#start-the-companion) to use a running local model server, and [connection troubleshooting](companion/SETUP.md#unplugging-and-troubleshooting).

## What you can do

- Compare how models explain the same topic, then open the full answer you want to read.
- Save an answer to Notes, open **Rewrite**, and choose **Tidy prose** or **Shorten to bullets** using the phone’s local model. Ask uses your configured phone model endpoint. Rewrite requires the phone model server to be available at `http://127.0.0.1:8080/v1/chat/completions`. Review the rewrite before accepting it.
- Choose Front Page, Bus, or Mixed to change how you scan the scoreboard.

## Accessibility

Model states are shown in text. The [device checklist](HANDS-ON-RUNSHEET.md) includes TalkBack and cover-screen checks. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed. In the Android app, open Info → Display and turn on Reader mode. Choose OpenDyslexic or Atkinson Hyperlegible. Both fonts are bundled and work offline.

## USB debugging and privacy

Approving USB debugging grants the trusted computer Android Debug Bridge access, which can include installing apps and running shell commands. GPU Link uses ADB to forward a connection over USB-C. Comparing pairing codes and choosing **Allow** is a separate step. The paired computer receives the questions sent to it and returns its locally generated answers over USB-C.

Approve debugging on a computer you trust. Android's developer options let you revoke debugging authorizations. Other apps on the phone can read questions and answers and can submit, stop or retry questions. During default first pairing, another app can approve its own computer. See the [security policy](SECURITY.md#known-limits) for recovery steps.

Saved notes live in the Android app’s preferences on the phone. Rewrite sends the selected text to the phone’s local model endpoint. Accept applies the rewrite to the editor. Tap Save to keep it.

## Docs and contributions

Browse the [GPU Link documentation site](https://louiscalata.github.io/opos-gpu-link/) or the [documentation in the repository](docs/README.md).

See [Contributing](CONTRIBUTING.md) for builds, tests, issues, and pull requests and the [security policy](SECURITY.md) for vulnerability reporting.

## Licenses

Project source is [Apache-2.0](LICENSE). See [NOTICE](NOTICE) and [third-party terms](THIRD_PARTY.md) for fonts and dependencies. Model weights are provisioned separately and have their own terms. Review the terms attached to the artifact you use.

## Recorded model files

NVIDIA’s [Bolt model card](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Bolt-E4B-4GB#licenseterms-of-use) identifies Google’s Gemma 4 as the base model and lists Apache-2.0 for Gemma 4 alongside OpenMDW-1.1 for Bolt. For the exact Qwen3.5-2B or Granite 4.1 3B artifact you use, see the model's own page.

This inventory covers previously recorded GGUF files. The MLX quick start uses a separate model directory. Recorded hashes were computed with `shasum -a 256`. Qwen3.5-2B and Granite 4.1 3B have no recorded size or SHA-256 here.

| Where | Model | File | Size | SHA-256 | License |
| --- | --- | --- | --- | --- | --- |
| Second computer lane (Apple silicon, Metal) | [NVIDIA Nemotron 3.5 Bolt E4B 4GB, Q4_K_M](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Bolt-E4B-4GB) | `Nemotron-3.5-Bolt-E4B-Q4_K_M.gguf` | 6.18 GB (6,180,446,208 bytes) | `c8af2b8aea10a690a1d9491db744a9446660173cb38fc489612b556615a69612` | OpenMDW-1.1 |
| Phone lead | [NVIDIA AceInstruct 1.5B, Q4_K_M](https://huggingface.co/bartowski/nvidia_AceInstruct-1.5B-GGUF) (community quant) | `nvidia_AceInstruct-1.5B-Q4_K_M.gguf` | 1.12 GB (1,117,318,944 bytes) | `103b7fa617d2b3c2d6e168a878b9b5e3710d19d178bf4b890acf0fac2abafadb` | CC-BY-NC-4.0 |
| Phone `m1` | [NVIDIA Nemotron Mini 4B Instruct, Q4_K_M](https://huggingface.co/bartowski/Nemotron-Mini-4B-Instruct-GGUF) (community quant) | `Nemotron-Mini-4B-Instruct-Q4_K_M.gguf` | 2.70 GB (2,697,387,072 bytes) | `2bf02846dbd45e9580b9338b90505fb54e00d185713d4b7f06699e2d5d298e48` | NVIDIA Community Model License |
| Earlier phone baseline | [LFM2 1.2B (Liquid AI)](https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF) | `LFM2-1.2B-Q4_K_M.gguf` | 0.73 GB (730,893,248 bytes) | `55175400e3f509a9616227afeffd58d87e80b9f628a5d3d54ada884d85221fed` | [LFM Open License v1.0](https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF/blob/main/LICENSE) |

### Rehearsal computer model

| Where | Model | File | Size | SHA-256 | License |
| --- | --- | --- | --- | --- | --- |
| Computer (rehearsal) | [Gemma 4 26B-A4B QAT Q4_0 (Google)](https://huggingface.co/google/gemma-4-26B-A4B-it-qat-q4_0-gguf) | `gemma-4-26B_q4_0-it.gguf` | 14.44 GB (14,439,363,584 bytes) | `3eca3b8f6d7baf218a7dd6bba5fb59a56ee25fe2d567b6f5f589b4f697eca51d` | Apache-2.0 |

## NVIDIA primary computer model

The GGUF is a community quantization of NVIDIA’s weights.

| Model | File | Size | SHA-256 |
| --- | --- | --- | --- |
| [NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0](https://huggingface.co/bartowski/nvidia_Llama-3.1-Nemotron-Nano-4B-v1.1-GGUF) | `nvidia_Llama-3.1-Nemotron-Nano-4B-v1.1-Q4_0.gguf` | 2.66 GB (2,655,602,208 bytes) | `a7c947a996f6a09d8918b27d5276c799d97a5fdc68c7f9da8d43d0523169d0e6` |
