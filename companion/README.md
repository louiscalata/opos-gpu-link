# OPOS GPU Link computer companion

This companion waits for authorized USB phones. It pairs each phone with a six-digit code, then signs requests between that phone and computer. A saved pairing is reused after replug; a rejected pairing stops that phone's session. The direct launchers below need a running local model server. For a first run that starts its own server, use the [quick start](../README.md#quick-start).

Before it says it is ready, the companion asks the selected server and model for a one-token streamed answer. A completed stream passes even if it has no text. This checks the server route. It does not prove which GPU ran the model or whether an answer will continue after unplugging.

## Setup

See the [cross-platform setup guide](SETUP.md) for the macOS, Windows and Linux launchers,
USB debugging, finding local model servers, model sizing and troubleshooting.

## Start the companion

Set `OPOS_GPU_LINK_MODEL` to the ID at your local model server, or pass `--model MODEL_ID`. Then start one of these commands on your Mac, Windows computer, or Linux computer:

```sh
OPOS_GPU_LINK_MODEL=MODEL_ID ./run-mac.sh
```

```powershell
$env:OPOS_GPU_LINK_MODEL = "MODEL_ID"
.\run-windows.ps1
```

Without `--serial`, the scripts wait for an authorized USB phone. They check every two seconds and select it when only one is connected. Network connections, emulators, and unauthorized USB phones are excluded. Pass `--serial SERIAL` for one phone, or repeat it for several. Each selected phone can appear after startup; an unplugged phone remains listed as paused while the other sessions continue. `--phone-name SERIAL=NAME` gives each status line a readable name; without it, the serial is shown. With no explicit server, startup uses a local model server it finds only when there is exactly one on an allowed port; otherwise it keeps `http://127.0.0.1:1235/v1/chat/completions`. Use `--lm-url URL` for a server base URL or `--server URL` for a full chat-completions route. Pass `--adb PATH` if platform tools are not on `PATH`. No port scan, installation, model download, server startup, login item, or firewall change is performed.

With several selected phones, each has its own USB forward, pairing, link checks and answer worker. They share one model request queue. A streamed answer uses bounded generation turns so a waiting phone gets a turn before the first answer finishes; the companion resumes the first answer from its accumulated text. This continuation depends on the selected model server's chat template, so check the completed answers on the phones. One `--serial` retains the uncapped single-phone request path.

The companion says **Checking the model.** before the first answer. If a model is still starting when an answer begins, it says **Loading the model.** TCP connect has a two-second limit; response headers and first stream event can take up to 90 seconds total, followed by up to 10 seconds for the finish and `[DONE]`. Stop or phone detach cancels that wait. Only one preflight is in flight. A failed check retries after 3, 6, then every 10 seconds while the same phone attachment keeps its checked forward and avoids another app launch. Detach or a lost forward begins a new attachment session.

The scripts explicitly opt into `--headless --always-allow`. Headless prints a six-digit compare code for first pairing and waits up to 60 seconds for **Allow** on the phone (the button names this computer, for example **Allow this MacBook**); it never prints the key or question/answer text. On later plugs it uses the saved per-phone key without a prompt on the computer. Starting the process grants use for that process; Ctrl-C or SIGTERM stops the worker and removes its own forward. Without `--always-allow`, a headless grant expires after 120 seconds unplugged and requires a restart. The Tk window remains available by running `python3 -B opos_gpu_link.py --model MODEL_ID` without `--headless` when Tk is installed.

The saved key is written only after signed proof of phone Allow. Windows uses current-user DPAPI; macOS and Linux use a user-owned mode-0600 key file. A per-phone lock prevents two companion processes using the same key directory from claiming the same forward. Pairing and grant retention are separate: Stop ends the running grant but does not delete the key. Signed companion requests already carry a stable 16-hex-character, non-secret key fingerprint in `X-Link-Pc`.

For a deliberate computer change, or to correct the computer name shown on the phone, first use **Forget** in the phone's GPU Link Info (for example **Forget this MacBook**). Then stop the old companion. On that computer, run `python3 -B opos_gpu_link.py --reset-pairing --serial SERIAL` from this directory (add its original `--key-dir DIRECTORY` if customized). This command requires the exact USB serial, does not call adb, and removes only that serial's saved key while its companion lock is free. It refuses to run while the companion holds the lock. Then start the companion and compare the new code on the phone. Resetting only the computer's key does not forget phone trust.

The phone service includes the saved computer's ID in `/api/ai`. Before Forget, the app checks that the name and ID still match; the service checks the ID sent with the request. The automated tests do not cover this check on a live phone.

## Tests

From the checkout root:

```sh
python3 -B -m unittest discover -s companion -p 'test_*.py' -v
```

The tests use fake adb and do not access the phone. The wire code in `src/opos/gpu_link_proto.py` is shared with the phone-side link service. The tests do not cover native adb, Windows DPAPI, phone-side pause and resume, or model continuation.

## Streamed answer checks

The companion checks streamed raw text before removing controls. The default-on
guard detects long repeated characters, repeated fragments or word sequences,
wordless symbol/control noise, common encoding junk and answers over 12,288
UTF-8 bytes. 8,192 bytes is the cap on one text message body, not this length
check. These heuristics reduce
garbage; they cannot establish whether an answer is factually correct.

The stream holds back up to 512 characters while checking new text in slices of
at most 32 characters. This adds display latency, especially for short replies;
a clean completion flushes the held text. A detected suffix is discarded without
retracting any acknowledged prefix. Only that lane's HTTP request closes. The
companion makes one continuation request from its safe prefix with a different
random seed, temperature at most 0.4, top_p 0.9, and repeat_penalty at least 1.1.
An already lower temperature or higher repeat penalty is retained.

A second garble drains the remaining safe prefix as non-final text and sends
the signed status `state="error", error="garbled"`. The app must map that status
to its failed lane and the **Could not read answer · Retry** label. Each lane
retains its one-retry budget across reconnects for the same question lease;
a manual retry with a new lease resets it. The automated tests do not cover
phone-side error display or the new lease on a live phone. Set
`OPOS_GPU_LINK_GUARD=0` to disable the guard.

The pure detector is `gpu_link_guard.py`. Its reason codes are `repeat_char`,
`ngram_loop`, `non_text`, `encoding_junk`, and `runaway_length`; thresholds are
named constants there. It deliberately favors conservative, bounded checks:
unrecognized garbage can pass, and legitimate repetitive or encoding-example
text can be flagged. The test fixtures include normal code, mathematics,
markdown, multilingual prose, and saved RX 580 outputs.

Fluent-looking nonsense (real words, no meaning) passes those checks, so
`gpu_link_salad.py` adds a word-salad judge with reason `word_salad`. It scores
the answer's last 300 characters against its own first 600 with a tiny local
model, and only answers of 1,000 characters or more are judged. It turns on by
itself when it finds the model at `salad/SmolLM2-135M-Instruct-Q8_0.gguf` in
the selected runtime and can use llama.cpp's `llama-perplexity` executable
(`llama-perplexity.exe` on Windows). The judge checks the model's size and
SHA-256 (`5a1395716f7913741cc51d98581b9b1228d80987a9f7d3664106742eb06bba83`)
once per runtime. The model comes from
[bartowski/SmolLM2-135M-Instruct-GGUF](https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF)
at revision `09816acd` under Apache-2.0.

With a launcher-managed server, automatic discovery checks only beside the
selected `llama-server`. If the judge executable is elsewhere in the runtime,
the launcher reports that checks are off and points to
`OPOS_GPU_LINK_SALAD_BIN`. With an existing server or the standalone companion,
the judge searches the runtime folder.
The default runtime is `runtime/` under the GPU Link data folder. On a bundled
Mac install, that is `~/Library/Application Support/OPOS GPU Link/runtime/`.
When starting the link through `gpu_link_autosetup.py`, `--data-dir` changes
the data folder, and `--runtime-dir` selects the runtime directly. The judge
runs on the CPU (`OPOS_GPU_LINK_SALAD_NGL=0`), so the answer model keeps the GPU.
`OPOS_GPU_LINK_SALAD=0` turns it off; `OPOS_GPU_LINK_SALAD_BIN` and
`OPOS_GPU_LINK_SALAD_MODEL` override the files, and setting them to an empty
value keeps it off.

## Model recovery and validation

- `OPOS_GPU_LINK_WATCHDOG=0` disables recovery of servers launched by autosetup.
- `OPOS_GPU_LINK_SYSTEM_PROMPT=0` disables the [default system prompt](demo_system_prompt.txt).

Recovery applies to companion-owned servers and allows one smaller-model swap per lane per run.

Run these from `companion/` with your local paths. PORT is the configured companion port. Review answers and check recovery on the phone separately.

```sh
python3 -B gpu_link_health.py preflight --offline --backend metal --binary /path/to/llama-server --model-path /path/to/model.gguf --port PORT --receipt /tmp/gpu-link-preflight.json
python3 -B gpu_link_validate.py --own-server --strict-ports --llama-server /path/to/llama-server --model-file /path/to/model.gguf --model MODEL_ID --backend metal --report /tmp/gpu-link-validator.json
```
