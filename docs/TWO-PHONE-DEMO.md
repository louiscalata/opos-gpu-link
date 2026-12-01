# Two-phone OPOS GPU Link runbook

## Hardware and setup

- One M5 MacBook, one Galaxy Z Flip6, one Galaxy Z Fold 8, and two USB-C data cables.
- Use a 480 Mb/s USB port for the Fold 8. adb failed on the dock's 5 Gb/s port. Use a known-good port for the Flip6.
- Turn off Samsung Auto Blocker on both phones. Keep both phones unlocked.
- On each phone, approve USB debugging for the MacBook and select **Always allow from this computer**.

## M5 power

- For lid-closed operation, connect the M5 to AC and install the `os.agiw.ac-nosleep` LaunchDaemon using the install script in `~/agiw-power`. Run `sudo launchctl print system/os.agiw.ac-nosleep` to check that it is loaded.
- Keep AC connected while the lid is closed. The daemon keeps the M5 awake with the lid closed only on AC. Without the daemon, closing the lid puts the M5 into clamshell sleep.
- To remove the daemon, open the lid and run the uninstall script in `~/agiw-power`.

## Install the companion

One companion manages both phones. From the checkout root on the Mac, set `MLX_PYTHON` to the absolute path of the Python executable with MLX installed and `MLX_MODEL` to the Nemotron 3.5 Bolt E4B MLX 4-bit model directory under `~/agiw-models`.

Before switching from llama.cpp, save a copy of `~/Library/LaunchAgents/os.opos.gpulink.companion.plist` outside `~/Library/LaunchAgents`. Check that the saved plist points to the working llama.cpp setup and contains both phone serials.

```sh
python3 -B companion/gpu_link_login_agent.py install \
  --backend mlx --mlx-python "$MLX_PYTHON" --mlx-model "$MLX_MODEL" \
  --serial R5CX63CRXEY --phone-name 'R5CX63CRXEY=Galaxy Z Flip6' \
  --serial RFGL823008F --phone-name 'RFGL823008F=Galaxy Z Fold 8'
```

Open **Info** on each phone. Pair each phone separately. Compare the six-digit code for that phone with its code on the Mac and tap **Allow** only when they match. Confirm **Info** shows the Mac connected on both phones.

## Check the MLX model

1. Run `launchctl print "gui/$(id -u)/os.opos.gpulink.companion"`. Check that the agent is running with `--backend mlx`, the model path under `~/agiw-models`, and both serials.
2. Set `MODEL_PORT` to the port the MLX server is listening on. Use the server's listening port if it differs from the companion's starting `--port`. Run `curl -fsS --max-time 3 "http://127.0.0.1:${MODEL_PORT}/v1/models"` and check that the response lists the configured model.
3. Check `~/Library/Logs/OPOS GPU Link/companion.out.log` for **`GPU Link: Nemotron 3.5 Bolt is ready on the GPU.`** and both phones ready.

| M5 measurement | MLX 4-bit | llama.cpp |
| --- | ---: | ---: |
| Generation speed | 73 tok/s | 60 tok/s |
| Time to first token | 48 ms | 75 ms |

## Switch back to llama.cpp

Use the saved llama.cpp plist with the `switch-back.sh` pattern. Run the script from the Mac login session that owns the companion. It should perform these steps in order.

1. Run `launchctl bootout "gui/$(id -u)/os.opos.gpulink.companion"` if the agent is loaded. Wait for the old job and its model server to stop.
2. Copy the saved llama.cpp plist back to `~/Library/LaunchAgents/os.opos.gpulink.companion.plist`.
3. Run `launchctl bootstrap "gui/$(id -u)" "$HOME/Library/LaunchAgents/os.opos.gpulink.companion.plist"`.
4. Check the agent, the model endpoint on the active port, and GPU readiness. Send a short prompt from each phone.

## 60-second preflight

Run the [60-second checklist](LIVE-LINK-CHECKLIST.md#60-second-preflight) after setup and pairing.

## Run the sequence

1. Keep the Flip6 folded with its cover display facing the audience. Ask a short question on the Flip cover.
2. Show the Flip answer streaming on its card.
3. Unfold the Fold 8. Show its GPU Link screen and ready status.
4. Ask a short question on the Fold 8 and show its answer.
5. While an answer is streaming from the MacBook, pull that phone's USB cable. Show its answer in the **Paused** frame with the text retained.
6. Replug the same cable into its known-good port. Wait for the phone to return to ready and the answer to continue.
7. Open Notes on a phone, enter a short note, save it, and show that it remains saved after leaving and reopening the note.

## Recovery

- **adb lists no device:** Confirm Auto Blocker is off and the phone is unlocked. Reseat its data cable and use a known-good 480 Mb/s port. Repeat `adb devices`.
- **adb says `unauthorized`:** Unlock that phone, accept its USB debugging prompt, and enable **Always allow from this computer**. Run `adb devices` again.
- **USB forward is lost:** Reseat the affected phone's cable in its known-good port. Leave the companion running and wait for that phone's ready status. If it does not recover, verify `adb devices` shows both phones as `device`, then restart the companion.
- **Model server is down:** Check the [agent and model endpoint](#check-the-mlx-model). Restart it if needed, then restart the companion. Wait for a fresh **`GPU Link: Nemotron 3.5 Bolt is ready on the GPU.`** before asking again. A CPU fallback is not GPU readiness.

## Reset to clean

- Stop any active answers and wait for both cards to settle.
- Close Notes and leave each phone at its home screen.
- Unplug both USB cables.
- Stop the companion with Ctrl-C if it is running in a terminal. If started by the login agent, use its `status` command to confirm the intended state; do not uninstall it as routine cleanup.
- Stop the model server only if it was started specifically for this run.
- Keep USB debugging authorizations and Auto Blocker in the agreed operator state.
