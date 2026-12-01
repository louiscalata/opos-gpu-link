# Live link checklist

## Phones and cables

- Use one Galaxy Z Flip6 and one Galaxy Z Fold 8 with the M5 MacBook.
- Use two USB-C data cables. Prefer USB 2-speed (480 Mb/s) ports, or ports already proven to work with these phones. The Fold 8 failed adb on the dock's 5 Gb/s port and worked on its 480 Mb/s port.
- Turn Samsung Auto Blocker off on both phones; adb requires it off.
- Keep both phones charged, cool, unlocked, and the Fold 8 unfolded for setup.

## Preflight

1. Connect both phones. On each phone, accept the USB debugging prompt and select **Always allow from this computer**.
2. Check the two serials with `adb devices`. The Flip6 is `R5CX63CRXEY`; the Fold 8 is `RFGL823008F`.
3. Run `python3 tools/show_preflight.py --serial R5CX63CRXEY` and `python3 tools/show_preflight.py --serial RFGL823008F`. Resolve any failed USB, battery, thermal, display, or lock checks before continuing.
4. Install and start the companion for both serials using the [two-phone command](TWO-PHONE-DEMO.md#install-the-companion).
5. Wait for the companion's GPU-ready line, then for both phones to be listed as ready. Confirm the MacBook GPU line says **`GPU Link: Nemotron 3.5 Bolt is ready on the GPU.`**
6. Open **Info** on each phone and confirm the MacBook is connected. Ask a short question and check that each phone can receive its answer.

## If something goes wrong

- **adb does not list a phone:** Check Auto Blocker is off, reconnect the data cable, and move to a 480 Mb/s port. The Fold 8 failed on the dock's 5 Gb/s port. Run `adb devices` again.
- **Phone is `unauthorized`:** Unlock it, accept the USB debugging prompt, and select **Always allow from this computer**. Recheck `adb devices`.
- **Forward is lost:** Keep the companion running. Reseat that phone's cable and wait for its status to return to ready. If it stays paused, restart the companion after both phones show as authorized.
- **Model server is down:** Check that the local Bolt model server is running and that the companion reports Nemotron 3.5 Bolt ready on the GPU. Restart the server, then restart the companion and wait for a fresh GPU-ready line. Do not continue on a CPU fallback.

## Reset to clean

- Stop active answers and wait until both cards settle.
- Leave both phones unlocked; disconnect their USB cables.
- Stop the companion with Ctrl-C if it was started in a terminal.
- Close the model server if the operator started it just for the run.
- Return both phones to their home screens. Leave USB debugging and the Auto Blocker setting as agreed with the phone owner.
