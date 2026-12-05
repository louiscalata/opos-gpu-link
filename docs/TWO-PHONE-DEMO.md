# Two-phone OPOS GPU Link setup and checks

This procedure uses MLX. For the protected llama.cpp presentation setup, see the [operator runbook](demo-runbook.md). To follow this procedure, use an Apple silicon Mac and two phones with the GPU Link phone service running. Connect each phone with its own USB-C data cable. For the model server, follow [MLX setup](../companion/SETUP.md#mlx-on-apple-silicon). Keep the computer awake during the run.

Installing this MLX login agent replaces the existing GPU Link LaunchAgent. Preserve the running agent on a computer configured for the protected two-model llama.cpp setup.

## Connect and pair

1. On each phone, enable Developer options and USB debugging. Unlock each phone, connect its USB-C data cable and approve Android’s debugging prompt only for a computer you control.
2. On the computer, run `adb devices` to confirm that both phones are connected and authorized. In the command below, `PHONE_A_SERIAL` and `PHONE_B_SERIAL` are shell variables. Set each locally to the corresponding identifier from the device list.
3. From the checkout root on the computer, set `MLX_PYTHON` to the Python executable in your MLX environment and `MLX_MODEL` to the local MLX model directory. Install one login companion for both phones:

   ```sh
   python3 -B companion/gpu_link_login_agent.py install \
     --backend mlx --mlx-python "$MLX_PYTHON" --mlx-model "$MLX_MODEL" \
     --serial "$PHONE_A_SERIAL" --phone-name "${PHONE_A_SERIAL}=Flip6" \
     --serial "$PHONE_B_SERIAL" --phone-name "${PHONE_B_SERIAL}=Fold 8"
   ```

4. Compare the six-digit code in each phone’s pairing prompt with the code on the Mac. Tap **Allow** when they match, then open **Info** to confirm the connection.

## Run the sequence

1. Send a short question from each phone. Check that each receives its own computer answer.
2. While words are appearing on a computer row, unplug that phone’s USB-C cable. Check whether the row shows **Paused** and keeps the text already shown.
3. Plug the cable back in and check whether that computer row continues from the saved text. The companion must reconnect and the paused turn must still be available. The new text can differ from an uninterrupted answer. Check the other phone’s connection.
4. In the app’s Notes, save a short note. Reopen it and check that the text is still there.

If a phone is missing from the device list or the computer row stays **Paused**, see [connection troubleshooting](../companion/SETUP.md#unplugging-and-troubleshooting). Keep device identifiers out of shared reports.

To remove the login companion, run `python3 -B companion/gpu_link_login_agent.py uninstall` on the computer.
