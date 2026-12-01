# Two-phone OPOS GPU Link runbook

## Hardware and setup

- One M5 MacBook, one Galaxy Z Flip6, one Galaxy Z Fold 8, and two USB-C data cables.
- Use USB 2-speed ports (480 Mb/s), or ports proven to work. The Fold 8 failed adb on the dock's 5 Gb/s port and worked on the 480 Mb/s port.
- Samsung Auto Blocker must be off on each phone for adb. Keep phones unlocked during setup and the run.
- Connect each phone directly to its selected port. Do not use a hub or dock port that has not been proven with that phone.

## Preflight

1. On each phone, approve USB debugging for this MacBook and select **Always allow from this computer**.
2. Check `adb devices`. Confirm `R5CX63CRXEY` is the Flip6 and `RFGL823008F` is the Fold 8, and both show `device`.
3. From the checkout root, run:

   ```sh
   python3 tools/show_preflight.py --serial R5CX63CRXEY
   python3 tools/show_preflight.py --serial RFGL823008F
   ```

   Resolve failed checks before starting. The preflight reads device, thermal, battery, display, and lock state.

## Install the companion

Use the multi-serial login-agent installer so the companion owns an independent link for each phone. This replaces and starts the existing GPU Link login agent:

```sh
/Users/louiscalata/.local/bin/python3.12 -B /Users/louiscalata/agiw-drafts/codex-par-20261130/multi-wt/companion/gpu_link_login_agent.py install \
  --serial R5CX63CRXEY --phone-name 'R5CX63CRXEY=Galaxy Z Flip6' \
  --serial RFGL823008F --phone-name 'RFGL823008F=Galaxy Z Fold 8'
```

Wait for the companion to report **`GPU Link: Nemotron 3.5 Bolt is ready on the GPU.`** and both phones ready. Open **Info** on each phone and confirm the MacBook is connected. If a phone shows a new pairing code, compare both six-digit codes and tap **Allow** only when they match.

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
- **Model server is down:** Check that the local model server is running and reachable. Restart it if needed, then restart the companion. Wait for a fresh **`GPU Link: Nemotron 3.5 Bolt is ready on the GPU.`** before asking again. A CPU fallback is not GPU readiness.

## Reset to clean

- Stop any active answers and wait for both cards to settle.
- Close Notes and leave each phone at its home screen.
- Unplug both USB cables.
- Stop the companion with Ctrl-C if it is running in a terminal. If started by the login agent, use its `status` command to confirm the intended state; do not uninstall it as routine cleanup.
- Stop the model server only if it was started specifically for this run.
- Keep USB debugging authorizations and Auto Blocker in the agreed operator state.
