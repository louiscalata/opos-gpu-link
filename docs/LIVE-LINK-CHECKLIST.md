# Live link checklist

## Setup

- Connect the M5 to AC for lid-closed operation and verify `os.agiw.ac-nosleep` is loaded. Without the daemon, closing the lid puts the M5 into clamshell sleep. Use the install and uninstall scripts in `~/agiw-power`. [M5 power](TWO-PHONE-DEMO.md#m5-power)
- Use two USB-C data cables. The Fold 8 needs a 480 Mb/s port for adb. Turn Samsung Auto Blocker off on both phones and approve USB debugging on each.
- Start one companion with both `--serial` values and pair each phone separately. [Companion setup](TWO-PHONE-DEMO.md#install-the-companion)
- Use Nemotron 3.5 Bolt E4B, MLX 4-bit, under `~/agiw-models` on the M5. MLX measured 73 tok/s and 48 ms to first token, compared with 60 tok/s and 75 ms for llama.cpp. [Saved-plist rollback with `switch-back.sh`](TWO-PHONE-DEMO.md#switch-back-to-llamacpp)

## 60-second preflight

Run these checks with the companion running and both phones paired.

1. Check AC power if the lid will be closed. Run `adb devices` and confirm the Flip6 (`R5CX63CRXEY`) and Fold 8 (`RFGL823008F`) both show `device`.
2. From the checkout root, run the USB, battery, thermal, display, and lock checks for both phones.

   ```sh
   python3 tools/show_preflight.py --serial R5CX63CRXEY
   python3 tools/show_preflight.py --serial RFGL823008F
   ```

3. Run `launchctl print "gui/$(id -u)/os.opos.gpulink.companion"` and confirm the agent is running with `--backend mlx` and both serials. Set `MODEL_PORT` to the active model server port and run `curl -fsS --max-time 3 "http://127.0.0.1:${MODEL_PORT}/v1/models"`. Check that the configured model is listed and the companion log shows GPU readiness and both phones ready. [Model check](TWO-PHONE-DEMO.md#check-the-mlx-model)
4. Open **Info** on each phone and confirm the MacBook is connected. Ask a short question from each phone and check that both answers stream.

Resolve any failed checks before starting.

## If something goes wrong

- **adb does not list a phone:** Check Auto Blocker is off, reconnect the data cable, and move to a 480 Mb/s port. The Fold 8 failed on the dock's 5 Gb/s port. Run `adb devices` again.
- **Phone is `unauthorized`:** Unlock it, accept the USB debugging prompt, and select **Always allow from this computer**. Recheck `adb devices`.
- **Forward is lost:** Keep the companion running. Reseat that phone's cable and wait for its status to return to ready. If it stays paused, restart the companion after both phones show as authorized.
- **Model server is down:** Check the [agent and model endpoint](TWO-PHONE-DEMO.md#check-the-mlx-model). Restart the server, then restart the companion and wait for a fresh GPU-ready line. Do not continue on a CPU fallback.

## Reset to clean

- Stop active answers and wait until both cards settle.
- Leave both phones unlocked; disconnect their USB cables.
- Stop the companion with Ctrl-C if it was started in a terminal.
- Close the model server if the operator started it just for the run.
- Return both phones to their home screens. Leave USB debugging and the Auto Blocker setting as agreed with the phone owner.
