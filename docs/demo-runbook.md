# OPOS GPU Link runbook

Galaxy Z Flip6 and Z Fold 8 on USB-C data cables to the M5 Pro MacBook. Run as the Mac user who owns the companion GUI LaunchAgent.

The presenter's short version is the [Demo-day sheet](demo-day-sheet.md).

For the separate MLX setup, see [Two-phone setup and checks](TWO-PHONE-DEMO.md).

```sh
# From the preflight computer, in the preflight checkout
tools/demo_preflight.sh --ssh "$PREFLIGHT_SSH_HOST" --ssh-config /path/to/fleet-config \
  --build-commit "$DEMO_BUILD_COMMIT" --apk-sha256 "$DEMO_APK_SHA256" \
  --second-model "$BOLT_GGUF"

# On the Mac, in the preflight checkout
tools/demo_preflight.sh --build-commit "$DEMO_BUILD_COMMIT" --apk-sha256 "$DEMO_APK_SHA256" \
  --second-model "$BOLT_GGUF"
```

Set `PREFLIGHT_SSH_HOST` to the SSH host or alias of the presentation Mac. Set `DEMO_BUILD_COMMIT` to the full source commit and `DEMO_APK_SHA256` to the SHA-256 of the Mac-signed APK from the trusted deployment receipt or build output. Each presentation phone must use that signed artifact. The Android package reports a fixed version, so its installed APK hash is the verification. The checker compares the installed APK with the trusted receipt digest and reports live upstream drift or unavailability as a warning. Set `BOLT_GGUF` to the absolute Bolt GGUF path on the Mac and verify that the running LaunchAgent names the NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0 GGUF in `--model-path`. Preserve the verified LaunchAgent. For a new llama.cpp agent, pass both pinned GGUFs with `--model-path` and `--extra-model-path`, and repeat `--serial` for both phones. The stock deploy script refuses an agent with multiple phone targets or explicit extra model mappings. Keep the signed artifact and its source commit together at build time. Use `--adb /path/to/adb` if the existing companion's adb is missing from its LaunchAgent arguments.

<!-- DEMO-BUILD-SLOT -->
- Demo build: _not designated yet_
- APK SHA-256: _not designated yet_

## Readiness check

For two phones, run preflight with both phones idle. For the Flip6 alone, verify the signed APK of the demo build and require fresh text and **Done** on all four Flip6 rows before presenting.

The checker reads the live setup. The single-server check can send one short loopback completion outside Android app history. It reads both USB serials from the companion LaunchAgent and uses the existing adb server and forwards. Run it while both phones are idle. A successful run exits 0 with **READY**. Any FAIL exits 1 with **NOT READY**. Review each **WARN**. A clock or GitHub warning is expected when the Mac is offline. An absent phone blocks its dependent checks. OPOS GPU Link traffic uses USB-C. GitHub and the optional Mac clock comparison can use the host's existing network connection.

With `--second-model`, preflight checks that the companion owns one healthy listener for each configured GGUF and each phone reports the extra computer pane ready. On the presentation phone, send one short question in Front Page and verify answer text and Done for Nemotron Nano 4B, Bolt, AceInstruct and Nemotron Mini. Check the four rows on the second phone before switching devices, and use it only if the two-phone setup passed rehearsal on the demo build.

For a phone-local service check, run `python3 tools/demo_smoke.py --adb "$ADB" --serial "$PHONE_SERIAL" --panes phone gpu "$SECOND_PHONE_PANE" g1` for each phone. Pass `--question "$SMOKE_QUESTION"` to submit one Ask and require text in all four Done rows for that request. Use the configured second phone pane ID. The Front Page rehearsal also checks row layout and app controls.

## Rehearsal recording

If a designated recording has passed offline playback, cue it when a live comparison is unavailable. Otherwise, if the installed APK matches the trusted receipt, show the working Flip6 rows and skip any comparison you cannot show live. If the receipt is missing or the digest differs, skip the live app flow and describe the recorded results. The table’s recording lines apply only when that recording has been cued.

<!-- REHEARSAL-RECORDING-SLOT -->
- File name: _not designated yet_
- SHA-256: _not designated yet_
- Build: _not designated yet_ (the recording must be made on the demo build)
- Location on the presentation Mac: _not designated yet_

The demo needs no external drive. On 4 December 2026 the model files and the deployment receipt were on the Mac's internal disk.

## Ten minutes before going live

| Time | Action |
| --- | --- |
| T−10 | Plug the Mac into power and keep its lid open. Connect the Flip6 by USB-C and open **Front Page** on the main screen. Do not join the room's Wi-Fi. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Before you start, put both phones on Do Not Disturb and check Mac Focus. **Confirm:** Check that the screens stay awake. Use the Flip6 main screen if only it passes. If a phone shows “Allow USB debugging?”, tap **Allow**. If it shows a USB-use sheet, dismiss it and return to **Front Page**. |
| T−8 | Verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. Follow the Readiness check above. Save the table when preflight is run. |
| T−6 | Triage each FAIL and WARN using the table below. Check notification exceptions on the actual presentation screens. |
| T−4 | Repeat the applicable readiness checks after any operator adjustment. On each presentation phone, send a short question in **Front Page** and require fresh text and **Done** on all four lanes. Use only the steps that passed rehearsal on the demo build. |
| T−2 | Let inference finish. Open Ask and clear the question field. The last practice answer can remain on the scoreboard. **Confirm:** Copy prompt 2 from the presenter sheet to the Flip6 clipboard before presenting. Rehearse pasting after prompt 1, verify the full text, and clear the question field. Cue the opening frame if a designated recording has passed offline playback. Otherwise, use the working Flip6 lanes only if the APK passed the receipt check. If it did not, skip the live app flow and describe the recorded results. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Show folding or Notes on the Fold only if that step passed rehearsal on the demo build. |

## If a check flags a problem

| Check | Operator action | What to say if live |
| --- | --- | --- |
| ADB server, USB | Check the exact companion adb, data cable and USB debugging authorization. If only one phone is verified, switch to the one-phone flow. | “I’ll use the connected phone for this part.” |
| Build | Verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. | If cued: “I’ll show the verified build from rehearsal.” |
| Crash buffer | Inspect the retained entry and compare it with the install and rehearsal times. If the rehearsed second phone is unstable, use the verified Flip6 main screen. If the Flip6 is unstable, use the designated recording if it passed offline playback. Otherwise skip the live comparison. | “I’ll skip this live comparison” when no live comparison is available. |
| Battery, screen | Connect power if low. Verify ten-minute timeout, Stay awake and unlocked presentation panels. | “I’m keeping the screen awake for the comparison.” |
| Phone DND, Mac Focus | Confirm Do Not Disturb and its exceptions on each visible display. The Mac assertion file is advisory. | “I’ll clear that notification.” |
| Clock | Confirm date, time and local zone against an independent clock. The phones are compared to the Mac. | |
| 8765, 8767, llama-server | Check Termux and the app API, Link listener and model process. Use only lanes confirmed healthy. Follow the recording condition above for unavailable comparisons. | If cued: “I’ll show the available lane and use the rehearsal recording for the comparison.” |
| Termux:Boot | Confirm the add-on and executable `50-opos-gpu-link` hook in Termux if the checker cannot read it. | “I’ll leave the phone service running.” |
| USB forward | Check phone-specific forward ownership and the corresponding lane in the UI. | |
| Launchd, health | Check the GUI login and companion log for the running job and its model endpoint. Follow the recording condition above if the Mac lane is unavailable. | If cued: “I’ll demonstrate the phone lane and show the Mac lane from rehearsal.” |
| Mac gpu, Mac g1 | Check each configured GGUF path and its companion-owned listener. Retry preflight when both listeners are healthy. Follow the recording condition above if the comparison is unavailable. | If cued: “I’ll show the completed comparison from rehearsal.” |
| Model, completion | With two models, the completion warning calls for a four-row Ask on each phone. With one model, wait for it to load and rerun preflight while idle. If completion fails, follow the recording condition above. | If cued: “Here’s the completed comparison from rehearsal.” |
| AC, sleep, lid | Confirm AC and the approved `disablesleep` setting. Keep the lid open. | “I’ll keep the Mac open for this run.” |
| Disk, memory, temp servers | Check free space, available memory and owners of flagged server ports. The scan covers recognizable listeners visible to the login user. Mark a verified unrelated listener with `--allow-port`. If resources stay constrained, follow the recording condition above. | If cued: “I’ll show the rehearsal recording so you can see the full run.” |
| Wi-Fi / Bluetooth | No radio setup is needed for the USB link. Diagnose GitHub or time reachability separately if flagged. | “The phone-to-Mac link runs over USB.” |

## Recorded Flip6 main verification

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or app not responding (ANR) lines and 0.00 MiB swap growth. The build remained installed after the run.

The unsent-Send notice was visible with the composer closed in **Dark (default)** and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed.

On candidate 7ada976, one soak ask timed out. The draft stayed in place. The cause is unknown.

On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. The phone rows used NVIDIA AceInstruct 1.5B and Nemotron Mini 4B. The computer rows used NVIDIA Nemotron 3.5 Bolt and NVIDIA Llama 3.1 Nemotron Nano 4B. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On the third attempt, with TalkBack on, all nine checked labels were present and all four Done states were exposed to the screen reader. The run did not verify automatic spoken Done announcements or the unsent-Send notice under TalkBack. On the second attempt, on USB power, 10/10 asks reached Done on all four rows. The battery read 100% in every sample and its highest sampled temperature was 34.4 °C. No sample showed thermal throttling. Power draw was not measured.

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified.

## If a question stays next to Send

A Send can be lost. Earlier rehearsal soaks lost about one Send in twelve. On build 67d8855, the 3 December 2026 soak lost one of 15 Sends, and tapping Send again recovered it. The 4 December 2026 soak lost none of 15. When a Send is lost, the question stays next to Send.

If the question is still in the box after Send, tap Send again.

When the notice “Send wasn’t confirmed. Your question is kept.” appears and the previous answers are unchanged, tap **Send** again. Say: “I'll send that question again.” Do not tap Stop first, and do not rewrite the question.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Show folding or Notes on the Fold only if that specific step passed rehearsal on the demo build. Otherwise stay on the Flip6 main screen and skip those steps.

Use [Prompts to ask](demo-day-sheet.md#prompts-to-ask) in the presenter sheet. On 4 December 2026, on build 67d8855, every model on both phones answered all three prompts correctly (prompts 1 and 2 in two rounds, prompt 3 in one). The two Mac lanes showed **Done** first on all three, in under 2 seconds. Nemotron Mini 4B was the slowest lane. Point out the gap while the phone lanes are still writing. **Confirm:** Check the times on the demo build.

1. Send prompt 1. Wait for **Done** on all four lanes (Flip6: about 20 seconds. Fold: about 10 seconds).
2. Send prompt 2 without typing it on stage. **Confirm:** Tap **Ask the models…**, touch and hold the empty question box, and tap **Paste** to insert the staged text. Tap **Send** and wait for **Done** on all four lanes (Flip6: about 35 seconds. Fold: about 20 seconds).
3. Send prompt 3. Wait for **Done** on all four lanes (Flip6: about 20 seconds. Fold: about 10 seconds).
4. Send the Stop question from the presenter sheet. Count to five, then tap the page-level **Stop**. **Confirm:** Rehearse the five-second cue and check that Bolt is already **Done**. Lanes still working show **Stopped** and keep any text already written. Do not tap **↻ Retry** on this question. If the app asks you to try Stop again, do so. Once the lanes have stopped, you can send a new question. The phone lanes need 70 to 125 seconds to finish this question, so use it only for Stop.
5. **Confirm:** Only if the two-phone setup passed rehearsal on the demo build: send a short question on the Fold, then fold and unfold it and check that **Front Page** keeps the same headline. Otherwise stay on the Flip6 main screen.
6. **Confirm:** Rehearse Notes on the Flip6. Open the **NOTES** tab, then the scratch note. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or **Accept** and **Save**. Reopen the saved note. If unrehearsed, skip Notes. Notes on the Fold is unverified.

If a phone row is still **Working** at 40 seconds, narrate the speed gap or tap **Stop**. Do not wait for it.

## Recovery and live cautions

- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a Mac lane was answering, check for retained text and allow up to 30 seconds for new words. Use **Retry** if available. If recovery was unrehearsed or the lane still does not answer, follow the recording and receipt conditions above.
- **A call arrives on the Fold.** **Confirm:** Press volume-down, then Back, and continue on the Flip6.
- Do not close the Flip6 during the presentation. If it closes, open it flat and continue.
- Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Restore the saved model configuration

Have the deployment owner restore the saved LaunchAgent and any separately supervised model it uses. Confirm the loaded model files and check the health of each listener. Use `--second-model` when the restored companion owns both model listeners. Verify fresh answer text and Done in each restored row.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, `nvonly-rollback.sh` and `nvlanes-rollback.sh` passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. The legacy MLX script `rollback-primary.sh` has an unverified backup target. Leave it unused during the presentation. All three scripts are kept outside this repository.

## Rollback

- Stop the request in the UI, return to Ask and clear the question field, then restore the original USB cable routing and fold posture.
- Delete the scratch copy if you saved it, or tap Discard if the preview is still open. Restore any operator-adjusted display, Focus, or power settings after the session.
- If an essential lane is unavailable and a designated recording has passed offline playback, cue it. Otherwise show the working Flip6 lanes only if the installed APK matches the trusted receipt. If the receipt is missing or the digest differs, skip the live app flow and describe the recorded results. Keep the preflight table for follow-up.
- If a deployment rollback is needed, hand off the signed APKs and companion LaunchAgent backup to the deployment owner. The deployment owner tries e3c160e first, then 1596fbf after the session. Of those two builds, the [Compatibility page](../site/compatibility.html#results) lists results for 1596fbf. Schedule the restore separately from preflight and retain app data and logs.
