# OPOS GPU Link

Ask one question on a Galaxy foldable and compare answers from local models on the phone and a USB-C-connected MacBook.

## Status

| Status | What it covers |
| --- | --- |
| Available today from source with local models configured | On Galaxy Z Flip6 and Galaxy Z Fold 8, one question can go to several models. Small phone models run one at a time. The MacBook GPU runs NVIDIA Nemotron 3.5 Bolt through MLX. The scoreboard gives each answer a framed row in Front Page, Bus, or Mixed. Open the full answer, save it to Notes, or rewrite a saved note. Two phones can pair separately with one MacBook. |
| In verification | A dyslexia-friendly reader mode and the Credits screen are implemented on a branch and undergoing verification. |
| Being designed | Adding and removing models from Settings. |

The only published build is an older debug-signed pre-release. Build from source to use the current checkout. See the [draft notes for the next release](docs/RELEASE-NOTES-NEXT.md).

## How it works

The phone sends the same question to the selected models. The MacBook can work while the phone processes its local queue. Rows show queued, answering, done, or error. Unplugging the cable pauses the MacBook row and keeps the text already shown. The scoreboard also marks Fastest and Longest.

Local model inference and bundled fonts make the setup offline-capable by design. Install the tools and provision model files before going offline.

[Follow the question and answer flow](docs/how-it-works.md).

## Requirements

- Galaxy Z Flip6 or Galaxy Z Fold 8 for the setup described here. The APK requires Android 10 or later.
- Apple silicon MacBook, USB-C data cable, and Android SDK Platform-Tools (`adb`).
- Python 3.10 or later for the companion, plus a native arm64 Python environment with MLX LM and a local Nemotron 3.5 Bolt MLX model directory. See [MLX setup](companion/SETUP.md#mlx-on-apple-silicon).
- A running phone-side service. The [stand-alone service](phone-service/README.md#start-the-phone-service) needs Python 3.11 or later and can serve one local phone model when connected to a local model server. The full phone lineup requires the full OPOS phone setup and its model files.
- JDK 17, Android SDK platform and build tools, and a debug keystore to [build the APK](CONTRIBUTING.md#build-the-apk).

## Quick start

1. Connect the phone with a USB-C data cable. Unlock it, enable USB debugging, and approve the prompt for your MacBook.
2. [Build and install the debug APK](CONTRIBUTING.md#build-the-apk), then start the [phone-side service](phone-service/README.md#start-the-phone-service). To include a phone answer with the stand-alone service, start its local model server too.
3. From the checkout root, set `MLX_PYTHON` to the Python executable in your MLX environment and `MLX_MODEL` to the local model directory. Start the companion.

   ```sh
   python3 companion/gpu_link_autosetup.py \
     --backend mlx --mlx-python "$MLX_PYTHON" --mlx-model "$MLX_MODEL" \
     --offline --own-server --no-extras
   ```

4. Compare the six-digit codes shown on the phone and MacBook. Tap **Allow** on the phone if they match. Ask a question once the MacBook model is ready.

For two phones, connect both and pass `--serial` once per phone when starting the companion. Compare codes and approve pairing on each phone separately. Keep device identifiers out of public reports.

See [companion setup](companion/SETUP.md#start-the-companion) for other systems and [connection troubleshooting](companion/SETUP.md#unplugging-and-troubleshooting).

## What you can do

- Compare how models explain the same topic, then open the full answer you want to read.
- Save a useful answer to a notebook and use **Tidy** or **Shorten**. Review the rewrite before accepting it.
- Choose Front Page, Bus, or Mixed to change how you scan the scoreboard.

## Accessibility

Model states are shown in text. The [device checklist](HANDS-ON-RUNSHEET.md) includes TalkBack and cover-screen checks. Reader mode is in verification.

## USB debugging and privacy

Approving USB debugging grants the trusted computer Android Debug Bridge access, which can include installing apps and running shell commands. GPU Link uses ADB to forward a connection over USB-C. Comparing pairing codes and choosing **Allow** is a separate step. The paired MacBook receives the questions sent to it and the answers it generates locally.

Approve debugging on a computer you trust. Android's developer options let you revoke debugging authorizations. Other apps on the phone can access questions and answers through the local service, and first pairing has limits described in the [security policy](SECURITY.md#known-limits).

## Docs and contributions

The GitHub Pages docs site is planned. Pages is not enabled yet, so [browse the documentation in the repository](docs/) for now.

See [Contributing](CONTRIBUTING.md) for builds, tests, issues, and pull requests. Report vulnerabilities privately using the [security reporting instructions](SECURITY.md).

## Licenses

Project source is [Apache-2.0](LICENSE). See [NOTICE](NOTICE) and [third-party terms](THIRD_PARTY.md) for fonts and dependencies. Model weights are provisioned separately and have their own terms. Nemotron 3.5 Bolt is based on Gemma 4 E4B, so check both the NVIDIA model terms and the Gemma terms before redistributing weights.

## What you will see

The full OPOS setup can show these model rows. The stand-alone phone service supports one local phone model.

| Card | Model | Maker | Role |
| --- | --- | --- | --- |
| Computer | Nemotron 3.5 Bolt | NVIDIA | Primary; runs on the computer GPU |
| Phone lead | AceInstruct 1.5B | NVIDIA | Lead phone model |
| Phone `m1` | Nemotron Mini 4B | NVIDIA | Phone model |
| Phone `m2` | Qwen3.5-2B | Qwen (Alibaba) | Phone model |
| Phone `m3` | LFM2 1.2B (baseline) | Liquid AI | Baseline (comparison) |
| Phone `m4` | Granite 4.1 3B | IBM | Phone model |

## Recorded model files

This inventory covers previously recorded GGUF files. The MLX quick start uses a separate model directory. Recorded hashes were computed with `shasum -a 256`. Qwen3.5-2B and Granite 4.1 3B have no recorded size or SHA-256 here.

| Where | Model | File | Size | SHA-256 | License |
| --- | --- | --- | --- | --- | --- |
| MacBook (Metal) | [NVIDIA Nemotron 3.5 Bolt E4B 4GB, Q4_K_M](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Bolt-E4B-4GB) | `Nemotron-3.5-Bolt-E4B-Q4_K_M.gguf` | 6.18 GB (6,180,446,208 bytes) | `c8af2b8aea10a690a1d9491db744a9446660173cb38fc489612b556615a69612` | OpenMDW-1.1 |
| Phone lead | [NVIDIA AceInstruct 1.5B, Q4_K_M](https://huggingface.co/bartowski/nvidia_AceInstruct-1.5B-GGUF) (community quant) | `nvidia_AceInstruct-1.5B-Q4_K_M.gguf` | 1.12 GB (1,117,318,944 bytes) | `103b7fa617d2b3c2d6e168a878b9b5e3710d19d178bf4b890acf0fac2abafadb` | CC-BY-NC-4.0 |
| Phone `m1` | [NVIDIA Nemotron Mini 4B Instruct, Q4_K_M](https://huggingface.co/bartowski/Nemotron-Mini-4B-Instruct-GGUF) (community quant) | `Nemotron-Mini-4B-Instruct-Q4_K_M.gguf` | 2.70 GB (2,697,387,072 bytes) | `2bf02846dbd45e9580b9338b90505fb54e00d185713d4b7f06699e2d5d298e48` | NVIDIA Open Model License |
| Phone `m3` (baseline) | [LFM2 1.2B (Liquid AI)](https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF) | `LFM2-1.2B-Q4_K_M.gguf` | 0.73 GB (730,893,248 bytes) | `55175400e3f509a9616227afeffd58d87e80b9f628a5d3d54ada884d85221fed` | [LFM Open License v1.0](https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF/blob/main/LICENSE) |

### Comparison model

Only the Gemma file's size was recorded in that inventory.

| Where | Model | File | Size | SHA-256 | License |
| --- | --- | --- | --- | --- | --- |
| MacBook, comparison only | [Gemma 4 26B (Google)](https://huggingface.co/google/gemma-4-26B-A4B-it-qat-q4_0-gguf) | `gemma-4-26B_q4_0-it.gguf` | 14.44 GB (14,439,363,584 bytes) | Not recorded | Apache-2.0 |
