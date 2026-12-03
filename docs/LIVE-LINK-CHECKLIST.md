# Live link checklist

Follow the [two-phone runbook](TWO-PHONE-DEMO.md#connect-and-pair) for setup. Keep the computer awake.

1. Run `adb devices` and confirm both phones show `device`. Set `PHONE_A_SERIAL` and `PHONE_B_SERIAL` locally from that list.
2. From the checkout root, check USB, battery, thermal, display and lock status.

   ```sh
   python3 tools/show_preflight.py --serial "$PHONE_A_SERIAL"
   python3 tools/show_preflight.py --serial "$PHONE_B_SERIAL"
   ```

3. Confirm the configured local model is ready and **Info** on each phone shows the computer connected.
4. Ask a short question from each phone and confirm both computer answers stream. Follow the [run sequence](TWO-PHONE-DEMO.md#run-the-sequence) to check disconnect and recovery.

Resolve failed checks with [connection troubleshooting](../companion/SETUP.md#unplugging-and-troubleshooting). Keep device identifiers out of shared reports.
