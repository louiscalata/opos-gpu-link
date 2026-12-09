# OPOS GPU Link phone service

The phone side of OPOS GPU Link. The computer companion reaches it through the USB forward; the Android app reads its state on the phone.

## Start the phone service

Needs Python 3.11+ and nothing else (standard library only). Copy this `phone-service/` directory to the phone, then run from that directory in a terminal app:

```sh
python3 -B run_link.py --label "My phone"
```

It starts two loopback servers and stops both on Ctrl-C:

- `localhost:8767`, which the computer companion reaches through the USB forward.
- `localhost:8765`, the app API the Android app reads (`GET /ai` for the page token, `GET` and `POST /api/ai`).

Pairing and answers are stored in `$HOME/.local/state/opos`, or `$XDG_STATE_HOME/opos` when set. `--state-dir DIR` uses `DIR/opos`. Options: `--port`, `--app-port`, `--no-app-api`, `--label`, `--model FILE.gguf` (a model file the computer may copy) and `--state-dir`.

The app API advertises Ask request-ID version 2 and a per-service epoch. The Android app uses these fields to match a saved answer to its Send after a disconnect. The service refuses duplicate request IDs that it has tracked in this service run or that still appear in retained answer history. An Ask carrying an epoch from an earlier service run is refused even if its answer has left retained history. It returns HTTP 409 without a not-started proof. Refresh the snapshot and reconcile the pending request before sending a new one. A definitive refusal can confirm that a request with the current epoch never started. Older clients can continue to send questions without an epoch or request ID.

The phone lane is optional. To answer on the phone too, run an OpenAI-compatible server on the phone's loopback, such as llama.cpp's `llama-server`, and point the runner at it:

```sh
python3 -B run_link.py --phone-url http://localhost:8080/v1 --phone-model my-model
```

Port 8080 here is the phone's own model server, not a port on the computer.

Without it, the phone lane shows as not ready and questions go to the computer.

In the full OPOS setup, the phone's lead card is AceInstruct 1.5B by NVIDIA. Its pool has `m1` Nemotron Mini 4B by NVIDIA, `m2` Qwen3.5-2B by Qwen (Alibaba), `m3` LFM2 1.2B by Liquid AI (the baseline comparison), and `m4` Granite 4.1 3B by IBM. This stand-alone service does not load the pool. Those cards need the full OPOS phone app and its local model files; those files are not included here.

### Start the existing OPOS stack from the Android app

When OPOS GPU Link opens or you tap Reconnect, it checks the phone's loopback ports 8765 and 8767. If both are listening, it uses the running service. If either port refuses the connection, the app uses Termux to run the existing GPU Link start command in the background.

The phone can still answer through its API on port 8765 while the computer link on port 8767 is down.

Use Termux from F-Droid or GitHub. The app runs an executable `$HOME/bin/opos-start-gpulink` first and uses an executable `$HOME/bin/gpulink-up.sh` if the first command is unavailable. Termux 0.109 or later can report a missing start command to the app. The separate Google Play build does not expose the command service. [Termux RUN_COMMAND documentation](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent)

On each phone, open Termux and check that one of the GPU Link start commands is executable.

```sh
if { [ -f "$HOME/bin/opos-start-gpulink" ] && [ -x "$HOME/bin/opos-start-gpulink" ]; } ||
   { [ -f "$HOME/bin/gpulink-up.sh" ] && [ -x "$HOME/bin/gpulink-up.sh" ]; }; then
    printf '%s\n' 'The GPU Link start command is ready.'
fi
```

Run these commands in Termux to allow requests from apps with the Android permission.

```sh
mkdir -p "$HOME/.termux"
touch "$HOME/.termux/termux.properties"
sed -i '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' "$HOME/.termux/termux.properties"
printf '\nallow-external-apps = true\n' >> "$HOME/.termux/termux.properties"
termux-reload-settings
```

Open OPOS GPU Link and allow the Termux command permission when prompted. If the prompt does not appear, open Android Settings, then **Apps → OPOS GPU Link → Permissions → Additional permissions**. Allow **Run commands in Termux environment**, then return to the app and tap **Reconnect**. The app only asks for permission when it needs to start the GPU Link service.

### Optional startup after reboot with Termux:Boot

Install [Termux:Boot](https://github.com/termux/termux-boot) from the same source as Termux and open it once. In Termux, create `$HOME/.termux/boot/` and add a shell script that starts your local model server, waits until the configured model is ready, then runs `run_link.py` from the copied service directory with the same arguments you tested manually. Use absolute paths or paths based on `$HOME` inside the script, and make it executable. Reboot and unlock the phone, then open Ask and check that the phone model answers.

For a phone with the full OPOS stack, use `exec "$HOME/bin/opos-start-gpulink"` as the boot script's command. If your installation provides `gpulink-up.sh` instead, use `exec "$HOME/bin/gpulink-up.sh"`. If you enable boot startup, wait for it to finish before opening OPOS GPU Link after a reboot.


## Pairing controls

Once a computer is paired, Allow, Not now (deny), Reopen and Forget need a valid proof made with the control key. On first start the service creates the key in `app-control.json` (mode 0600, next to the pairing file). It is separate from the computer's key and bound to the current pairing: Forget, or Allow saving a different computer, replaces it with a new key (written atomically, mode 0600) that has not been handed out yet. A forgotten computer's copy is then useless. The paired computer fetches it over the signed `GET /v1/app-control` route (at most 6 a minute) and installs it in the app. The app then signs each pairing action with it over the challenge in the snapshot (`gpu.link.control`); the challenge changes after every accepted proof. When proofs are required, `forget` must name the computer with `expect`. With `OPOS_GPU_LINK_APP_CONTROL=off`, `expect` is optional. The `control_check` action tests a proof and changes nothing else.

Reopen succeeds only when there are refusals to clear; otherwise it answers "There are no pairing refusals to clear."

A pairing saved before the control key existed keeps working, with no re-pairing. The service creates the control key next to the saved pairing, and the companion delivers it on every connect, so after a new pairing the app gets the new key on that computer's first connect. Until the app has the key, Allow, Not now, Reopen and Forget on the phone are refused while a computer is paired; the app says "Plug the phone into the paired computer with the companion running, then try again." The same applies when the app still holds a stale key from an earlier pairing. Questions and answers keep working. The app's Info page shows "Pairing controls": "Not set up" while the key is missing or the service refuses it as stale, and "Ready" once a `control_check` succeeds. The row is hidden when the phone service is not reachable, or when the service does not require a proof (an older service or the kill switch).

The in-phone web page (`src/opos/ai_page.py`) directs you to the OPOS app for pairing controls.

First pairing: while no computer is paired, Allow, Not now and Reopen are accepted without a proof. Reopen is included because the app has no key to sign with yet, so otherwise three Not nows would close pairing until a restart. A valid proof is also fine, and a wrong one is ignored in this state rather than refused. "No computer is paired" comes from the saved pairing file, so it survives restarts and only returns when the pairing is actually cleared (Forget, or the recovery below). Forget and `control_check` still need a proof in this state. Strict mode (below) requires a proof for Allow, Not now and Reopen too.

Order of writes: Forget clears the pairing file first and makes the new control key only after that succeeds. If clearing fails, the computer stays paired with its current key and Forget can be tried again. If only the new key cannot be written, the phone is already unpaired (so the first-pairing rules apply), one line is logged without the key, and the next Allow makes the new key. Allow for a different computer does the same: it clears the old pairing, then makes the new key, then saves the new computer. A failure at any step leaves either the old computer with its old key, or no computer paired; never a computer paired under a key it was not given.

Without a valid proof the other cases are refused with "Allow or forget a computer in the OPOS app." and nothing changes. A proof made for the previous challenge gets "Try again.". If `app-control.json` is unreadable it is left as is, one line is logged, and these actions are refused, first pairing included; questions and answers keep working.

Two operator switches, read when the service starts:

- `OPOS_GPU_LINK_APP_CONTROL=off` (any case): emergency switch that turns off the proof check. The snapshot then says `"required": false`. It logs a warning at start.
- `OPOS_GPU_LINK_FIRST_PAIR=0`: strict mode. Even the first pairing (Allow, Not now and Reopen) needs a proof, so a fresh phone cannot pair until the app has a key (use the kill switch for that one pairing, or keep the default). Any other value, or no value, keeps the default.

Recovery when the app never got the paired computer's key, because the computer is gone or another app paired it (Forget on the phone is then refused):

If another app paired it, remove that app before recovery.

1. Stop the phone service.
2. Delete `gpu-link-pc.json` and `app-control.json` from its state directory (`$HOME/.local/state/opos`, `$XDG_STATE_HOME/opos`, or `DIR/opos` with `--state-dir DIR`).
3. Start the service again. It creates a new control key. In strict mode, start it with `OPOS_GPU_LINK_APP_CONTROL=off` for this pairing.
4. Pair your computer immediately. In default mode, Allow works without a key; your computer's companion then gives the app the new key. If you used the override, restart without it after pairing.

Or start the service once with `OPOS_GPU_LINK_APP_CONTROL=off`, Forget on the phone, pair your computer, then restart without it. While `OPOS_GPU_LINK_APP_CONTROL=off` is set, the page token alone can control pairing.

What this protects with the proof check on: once a computer is paired, another app on the phone can no longer allow its own computer, deny or reopen pairing, or forget the paired computer. It can read the pairing code, but that is not enough.

Known limits, by design:

- First pairing needs no proof. The app gets its key only from a paired computer, so while no computer is paired (a fresh phone, or after Forget) it has nothing to sign with, and any app on the phone can enrol and approve its own computer. That computer is then protected like any other and the OPOS app never gets its key, so Forget is refused and your own computer cannot pair until the recovery above. Until then that computer receives the questions sent to it and their answers. `OPOS_GPU_LINK_FIRST_PAIR=0` requires a proof for the first pairing too, at the cost of easy setup.
- `GET /ai` shows the page token, which is how the OPOS app gets it. Any app on the phone can fetch it the same way and then read questions and answers, ask, stop and retry. Once a computer is paired, the token alone cannot allow, deny, reopen or forget, unless `OPOS_GPU_LINK_APP_CONTROL=off`.

## What's inside

- `run_link.py`: the stand-alone runner.
- `src/opos/gpu_link_proto.py`: the signed wire format shared with the computer.
- `src/opos/gpu_link.py`: pairing, per-lane leases, pause on cable loss and resume on replug.
- `src/opos/gpu_link_server.py`: the bounded loopback listener.
- `src/opos/link_api.py`: the app API the runner serves: the token page, the lane snapshot, ask, cancel, retry and the pairing actions, plus the optional phone lane.
- `src/opos/app_control.py`: the control key and the proof check for the pairing actions.
- `src/opos/ai_answers.py`, `store.py`, `secure.py`: durable answers, private state files and loopback checks.
- `src/opos/ai_page.py`: the same endpoint as it runs inside the larger OPOS host app, with that app's phone models. Kept for reference; the runner doesn't use it.

## Tests

```sh
PYTHONPATH=src python3 -B -m unittest tests.test_ai_answers_ended tests.test_ai_answers_sentences tests.test_ai_page_web_status tests.test_ai_stream_budget tests.test_app_control tests.test_computer_words tests.test_decode_gate_stop tests.test_gpu_link_display_label tests.test_gpu_link_fallback_name tests.test_gpu_link_label_reconfirm tests.test_gpu_link_label_rename tests.test_gpu_link_proto tests.test_gpu_link_server tests.test_link_api tests.test_run_link tests.test_sec01_e2e -v
```

The phone host test modules need the full OPOS phone host and are skipped in this public tree.
