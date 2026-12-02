# Two-phone OPOS GPU Link runbook

Use one Apple silicon MacBook, two phones with the GPU Link phone service running, and one USB-C data cable per phone. For the model server, follow [MLX setup](../companion/SETUP.md#mlx-on-apple-silicon). Keep the MacBook awake during the run.

## Connect and pair

1. On each phone, enable Developer options and USB debugging. Unlock each phone, connect its data cable and approve Android’s debugging prompt only for a computer you control.
2. On the MacBook, run `adb devices` to confirm that both phones are connected and authorized. In the command below, `PHONE_A_SERIAL` and `PHONE_B_SERIAL` are shell variables. Set each locally to the corresponding identifier from the device list.
3. From the checkout root on the MacBook, set `MLX_PYTHON` to the Python executable in your MLX environment and `MLX_MODEL` to the local MLX model directory. Install one login companion for both phones:

   ```sh
   python3 -B companion/gpu_link_login_agent.py install \
     --backend mlx --mlx-python "$MLX_PYTHON" --mlx-model "$MLX_MODEL" \
     --serial "$PHONE_A_SERIAL" --phone-name "${PHONE_A_SERIAL}=Phone A" \
     --serial "$PHONE_B_SERIAL" --phone-name "${PHONE_B_SERIAL}=Phone B"
   ```

4. Open **Info** on each phone. Compare that phone’s six-digit code with its code on the MacBook and tap **Allow** only when they match. Confirm **Info** shows the MacBook connected on each phone.

## Run the sequence

1. Send a short question from each phone. Check that each receives its own MacBook answer.
2. During a MacBook answer, unplug that phone’s USB-C cable. After the link times out, check for **Paused** and verify that any answer text already received is still visible.
3. Reconnect while the companion is running and the turn is still available. Check that the affected phone returns to ready and that the MacBook can generate a continuation. Check the other phone’s connection.
4. In the app’s Notes, save a short note. Reopen it and check that the text is still there.

If a phone is missing from the device list or the GPU lane stays paused, see [connection troubleshooting](../companion/SETUP.md#unplugging-and-troubleshooting). Keep device identifiers out of shared reports.

To remove the login companion, run `python3 -B companion/gpu_link_login_agent.py uninstall` on the MacBook.
