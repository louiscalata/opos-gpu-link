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

4. Compare the six-digit code on each phone’s pairing sheet with the code on the Mac. Tap **Allow** on the phone when the codes match, then open **Info** to verify the connection.

## Run the sequence

1. Send a short question from each phone. Check that each receives its own computer answer.
2. During a computer answer, unplug that phone’s USB-C cable. After the link times out, check for **Paused** and verify that any answer text already received is still visible.
3. Reconnect while the companion is running and the turn is still available. Check that new text follows the retained answer on the computer row. Check the other phone’s connection.
4. In the app’s Notes, save a short note. Reopen it and check that the text is still there.

If a phone is missing from the device list or the computer row stays **Paused**, see [connection troubleshooting](../companion/SETUP.md#unplugging-and-troubleshooting). Keep device identifiers out of shared reports.

To remove the login companion, run `python3 -B companion/gpu_link_login_agent.py uninstall` on the computer.
