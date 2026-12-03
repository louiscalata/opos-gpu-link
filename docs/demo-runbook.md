# OPOS GPU Link demo runbook

Dec 10 setup · Galaxy Z Flip6 and Z Fold 8 on USB-C data cables to the M5 Pro MacBook. Run as the Mac user who owns the companion GUI LaunchAgent.

```sh
# From the mini, in the preflight checkout
tools/demo_preflight.sh --ssh m5-tb --ssh-config /path/to/fleet-config \
  --build-commit "$DEMO_BUILD_COMMIT" --apk-sha256 "$DEMO_APK_SHA256"

# On the Mac, in the preflight checkout
tools/demo_preflight.sh --build-commit "$DEMO_BUILD_COMMIT" --apk-sha256 "$DEMO_APK_SHA256"
```

Set `DEMO_BUILD_COMMIT` to the full source commit and `DEMO_APK_SHA256` to the SHA-256 of the Mac-signed APK from the trusted deployment receipt or build output. Both phones must use that signed artifact. The Android package reports a fixed version, so its installed APK hash is the verification. The checker compares the receipt's commit with live `github/main` via the initiating checkout's `github` remote. Keep the signed artifact and its source commit together at build time. Use `--adb /path/to/adb` if the existing companion's adb is missing from its LaunchAgent arguments.

The checker reads the live setup and sends one short loopback completion outside Android app history when the Mac server lists its models. It uses the existing adb server and forwards. Run it while both phones are idle. A successful run exits 0 with **READY**. Any FAIL exits 1 with **NOT READY**. Review each WARN before going live. An absent phone blocks its dependent checks. Phone Link traffic uses USB. GitHub and the optional Mac clock comparison can use the host's existing network connection.

For a key-protected llama.cpp server, the model check passes when the healthy listener belongs to the companion and uses the existing model file configured in its LaunchAgent. The completion check reports WARN and skips the loopback request. Run `rehearse-device.sh` and verify MacBook lane step 04.

## Ten minutes before going live

| Time | Action |
| --- | --- |
| T−10 | Connect Mac AC and both USB-C data cables. Confirm the correct display is visible on each phone and the Mac lid is in its planned position. |
| T−8 | Verify the signed build receipt and run preflight. Save the table. |
| T−6 | Triage each FAIL and WARN using the table below. Check notification exceptions on the actual presentation screens. |
| T−4 | Rerun after any operator adjustment. Confirm both lanes are visible from the intended demo phone. Practice a short question offstage if time allows. |
| T−2 | Let inference finish, return to the starting screen, and stage a local recording or screenshots. Use the full live flow only when both phones and the Mac are ready. |

## If a check flags a problem

| Check | Operator action | What to say if live |
| --- | --- | --- |
| ADB server, USB | Check the exact companion adb, data cable and USB debugging authorization. If only one phone is verified, switch to the one-phone flow. | “I’ll use the connected phone for this part.” |
| Build | Check current main and the trusted artifact receipt. If the APK differs or evidence is missing, use the recording of the verified build. | “I’ll show the verified build from rehearsal.” |
| Crash buffer | Inspect the retained entry and compare it with the install and rehearsal times. Use the other phone or recording if the app is unstable. | “I’ll continue on the other device.” |
| Battery, screen | Connect power if low. Verify ten-minute timeout, Stay awake and unlocked presentation panels. | “I’m keeping the screen awake for the comparison.” |
| Phone DND, Mac Focus | Confirm Do Not Disturb and its exceptions on each visible display. The Mac assertion file is advisory. | “I’ll switch to the capture if a notification interrupts the view.” |
| Clock | Confirm date, time and local zone against an independent clock. The phones are compared to the Mac. | “The recorded comparison has synchronized timestamps.” |
| 8765, 8767, llama-server | Check Termux and the app API, Link listener and model process. Use only lanes confirmed healthy. | “I’ll show the available lane and use the rehearsal for the comparison.” |
| Termux:Boot | Confirm the add-on and executable `50-opos-gpu-link` hook in Termux if the checker cannot read it. | “I’ll keep this session running through the demo.” |
| USB forward | Check phone-specific forward ownership and the corresponding lane in the UI. Skip the USB recovery step if the route remains unverified. | “Here’s the recorded cable recovery.” |
| Launchd, health | Check the GUI login and companion log for the running job and its model endpoint. | “I’ll demonstrate the phone lane and show the Mac lane from rehearsal.” |
| Model, completion | Wait for the model to load, then retry preflight while idle. Use the rehearsal if the completion misses its budget. | “Here’s the completed comparison from rehearsal.” |
| AC, sleep, lid | Confirm AC and the approved `disablesleep` setting. Keep the lid open if closed-lid operation is uncertain. | “I’ll keep the Mac open for this run.” |
| Disk, memory, temp servers | Check free space, available memory and owners of flagged server ports. The scan covers recognizable listeners visible to the login user. Mark a verified unrelated listener with `--allow-port`. If resources stay constrained, use the recording. | “I’ll show the rehearsal so you can see the full run.” |
| Wi-Fi / Bluetooth | No radio setup is needed for the USB link. Diagnose GitHub or time reachability separately if flagged. | “The phone-to-Mac link runs over USB.” |

## Demo flow

1. Ask “How does a GPU differ from a CPU?” on the primary phone. Follow the phone and Mac lanes through the answer.
2. Show the scoreboard and explain which lane each result belongs to. Use Retry on one lane. Use Stop while it streams, then show the resulting state and available Retry.
3. Unplug and replug one phone's USB-C cable. Show the Mac lane's connection state and wait for the reconnect before continuing.
4. Fold and unfold the Fold 8. Show the active panel and verify the same question is still visible before using another control.
5. Open a staged scratch note in Notebook, choose Rewrite, and review the preview. Discard the preview or accept it in the scratch note.

## Rollback

- Stop the demo request in the UI, return to the starting screen and restore the original USB cable routing and fold posture.
- Discard the scratch rewrite and restore any operator-adjusted display, Focus, or power settings after the session.
- Switch to the known-good local recording if any essential lane is unavailable. Keep the preflight table for follow-up.
- If a deployment rollback is needed, hand off the previous signed APK and companion LaunchAgent backup to the deployment owner. Schedule the restore separately from preflight and retain app data and logs.
