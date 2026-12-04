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

**Confirm:** Run preflight with both phones idle only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 alone. Verify its installed APK against the trusted receipt and require fresh text and **Done** on all four Flip6 rows before presenting.

The checker reads the live setup. The single-server check can send one short loopback completion outside Android app history. It reads both USB serials from the companion LaunchAgent and uses the existing adb server and forwards. Run it while both phones are idle. A successful run exits 0 with **READY**. Any FAIL exits 1 with **NOT READY**. Review each **WARN**. Review any Mac clock warning. The clock check runs on the presentation Mac and can warn when network time is unavailable. The computer running preflight checks GitHub. If the installed APK matches the trusted digest, an unavailable or different GitHub revision produces a warning. An absent phone blocks its dependent checks. OPOS GPU Link traffic uses USB-C. The GitHub and network time checks use the available network connections.

With `--second-model`, preflight checks that the companion owns one healthy listener for each configured GGUF and each phone reports the extra computer pane ready. If preflight says **NOT READY**, review the failed checks and repeat any affected checks after an adjustment. If two-phone preflight still fails, switch to the verified Flip6-only flow. If that flow is unavailable, follow the Rehearsal recording guidance. Once the applicable checks pass, send prompt 1 on the Flip6 in **Front Page**. Require fresh text and **Done** on all four rows. Return to **Ask** and clear any text still in the question field. Check the four rows on the Fold with prompt 1 only if the two-phone setup passed rehearsal on the demo build and preflight returned **READY**. Otherwise use the verified Flip6-only flow or follow the Rehearsal recording guidance.

For a phone-local service check, run `python3 tools/demo_smoke.py --adb "$ADB" --serial "$PHONE_SERIAL" --panes phone gpu "$SECOND_PHONE_PANE" g1` for each phone. Pass `--question "$SMOKE_QUESTION"` to submit one Ask and require text in all four Done rows for that request. Use the configured second phone pane ID. The Front Page rehearsal also checks row layout and app controls.

## Rehearsal recording

If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live. Otherwise, show working Flip6 rows only if the installed APK matches the trusted receipt and those rows passed readiness. Skip the unavailable comparison. If no rows qualify, describe the recorded results. The table’s recording lines apply only when that recording has been cued.

<!-- REHEARSAL-RECORDING-SLOT -->
- File name: _not designated yet_
- SHA-256: _not designated yet_
- Build: _not designated yet_ (the recording must be made on the demo build)
- Location on the presentation Mac: _not designated yet_

The demo needs no external drive. On 4 December 2026 the model files and the deployment receipt were on the Mac's internal disk.

## Mirror for the room

<!-- MIRROR-SLOT -->
- Mirror setup: _not designated yet_ (to be rehearsed on the demo build)
- If the mirror does not start: _not designated yet_

## Ten minutes before going live

| Time | Action |
| --- | --- |
| T−10 | Plug the Mac into power and keep its lid open. Connect the Flip6 by USB-C and open **Front Page** on the main screen. Do not join the room's Wi-Fi. **Confirm:** Add the Fold only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone. Turn on Do Not Disturb on each presentation phone, check its exceptions, and check Mac Focus. The room sees every notification on a mirrored phone. **Confirm:** Verify that the presentation screens stay awake. If only the Flip6 passes, use it alone. If the Flip6 check fails or is unfinished, verify Stay awake and the display timeout. If the check still fails or remains unfinished, follow the Rehearsal recording guidance. If a phone shows “Allow USB debugging?”, tap **Allow**. If it shows a USB-use sheet, dismiss it and return to **Front Page**. |
| T−8 | Verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. If the installed APK matches the trusted receipt, follow the Readiness check above. Save the table if preflight runs. |
| T−6 | Triage each FAIL and WARN using the table below. Check notification exceptions on the actual presentation screens. |
| T−4 | Repeat the applicable readiness checks after any operator adjustment. Proceed with app actions only on phones whose APK matches the trusted receipt and whose applicable checks have passed. Send prompt 1 on each phone you plan to present. Require fresh text and **Done** on all four rows. Return to **Ask** and clear any text still in the question field. Use only the steps that passed rehearsal on the demo build. |
| T−2 | Proceed with app actions only on phones whose APK matches the trusted receipt and whose applicable checks have passed. Let inference finish. Return to **Ask** and clear any text still in the question field. The last practice answer can remain on the scoreboard. **Confirm:** Stage prompt 2 only if pasting it passed rehearsal on the demo build. Just before presenting, copy the full prompt on the Flip6 from the Prompts to ask section of the presenter sheet open in the Flip6 browser, and copy nothing else afterwards. If pasting was not rehearsed or did not pass, skip prompt 2. Cue the opening frame if a designated recording has passed offline playback. If a comparison is unavailable, follow the Rehearsal recording guidance. **Confirm:** Add the Fold only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone. Show folding on the Fold, or Notes on the Flip6, only if that specific step passed rehearsal on the demo build. Skip each step that was not rehearsed or did not pass. **Confirm:** Start the read-only mirror of each presentation phone on the Mac: _steps not designated yet_. The room sees everything on a mirrored screen. Keep tapping on the phones themselves. If the mirror did not pass rehearsal on the demo build or does not start: _fallback not designated yet_. |

## If a check flags a problem

| Check | Operator action | What to say if live |
| --- | --- | --- |
| ADB server, USB | Check the exact companion adb, data cable and USB debugging authorization. If only one phone is verified, switch to the one-phone flow. | “I’ll use the connected phone for this part.” |
| Build | Verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. | If cued: “I’ll show the verified build from rehearsal.” |
| Crash buffer | Inspect the retained entry and compare it with the install and rehearsal times. If the Fold is unstable, use the Flip6 main screen if its APK matches the trusted receipt and its readiness checks pass. If the Flip6 is unstable or fails those checks, cue the designated recording if it passed offline playback. Otherwise describe the recorded results. | When skipping the live comparison, say “I’ll skip this live comparison.” |
| Battery, screen | Connect power if low. Verify ten-minute timeout, Stay awake and unlocked presentation panels. | “I’m keeping the screen awake for the comparison.” |
| Phone DND, Mac Focus | Confirm Do Not Disturb and its exceptions on each visible display. The Mac assertion file is advisory. | “I’ll clear that notification.” |
| Clock | Confirm date, time and local zone against an independent clock. The phones are compared to the Mac. | |
| Phone app API, Link listener, llama-server | Check Termux and the app API, Link listener and model process. Use only rows confirmed healthy. Follow the Rehearsal recording guidance for unavailable comparisons. | If cued: “I’ll show the available row and use the rehearsal recording for the comparison.” |
| Termux:Boot | Confirm the add-on and executable `50-opos-gpu-link` hook in Termux if the checker cannot read it. | “I’ll leave the phone service running.” |
| USB forward | Check phone-specific forward ownership and the corresponding row in the UI. | |
| Launchd, health | Check the GUI login and companion log for the running job and its model endpoint. Follow the Rehearsal recording guidance if the computer row is unavailable. | If cued: “I’ll demonstrate the phone row and show the computer row from rehearsal.” |
| Mac gpu, Mac g1 | Check each configured GGUF path and its companion-owned listener. Retry preflight when both listeners are healthy. Follow the Rehearsal recording guidance if the comparison is unavailable. | If cued: “I’ll show the completed comparison from rehearsal.” |
| Model, completion | With two models, verify fresh text and **Done** on all four rows on each presentation phone. If a key-protected single server produces a completion warning, verify fresh text and **Done** on its computer row in Front Page. If the single-server completion probe fails, let the model load and rerun preflight with both phones idle. If verification still fails, follow the Rehearsal recording guidance. | If cued: “Here’s the completed comparison from rehearsal.” |
| AC, sleep, lid | Confirm AC and the approved `disablesleep` setting. Keep the lid open. | “I’ll keep the Mac open for this run.” |
| Disk, memory, temp servers | Check free space, available memory and owners of flagged server ports. The scan covers recognizable listeners visible to the login user. Mark a verified unrelated listener with `--allow-port`. If resources stay constrained, follow the Rehearsal recording guidance. | If cued: “I’ll show the rehearsal recording so you can see the full run.” |
| Wi-Fi / Bluetooth | No radio setup is needed for the USB link. Diagnose GitHub or time reachability separately if flagged. | “The phone-to-Mac link runs over USB.” |

## Recorded Flip6 main verification

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. Flip-only preflight returned READY. For current one-phone readiness, follow the Flip6-only checks above.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or app not responding (ANR) lines and 0.00 MiB swap growth. The build remained installed after the run.

The unsent-Send notice was visible with the composer closed in **Dark (default)** and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed.

On candidate 7ada976, one soak ask timed out. The draft stayed in place. The cause is unknown.

On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. The phone rows used NVIDIA AceInstruct 1.5B and Nemotron Mini 4B. The computer rows used NVIDIA Nemotron 3.5 Bolt and NVIDIA Llama 3.1 Nemotron Nano 4B. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On the third attempt, with TalkBack on, all nine checked labels were present and all four Done states were exposed to the screen reader. The run did not verify automatic spoken Done announcements or the unsent-Send notice under TalkBack. On the second attempt, on USB power, 10/10 asks reached Done on all four rows. The battery read 100% in every sample and its highest sampled temperature was 34.4 °C. No sample showed thermal throttling. Power draw was not measured.

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified.

## If a question stays in the box after Send

A Send can be lost. Earlier rehearsal soaks lost about one Send in twelve. On build 67d8855, the 3 December 2026 soak lost one of 15 Sends, and tapping Send again recovered it. The 4 December 2026 soak lost none of 15. When a Send is lost, the question stays next to Send. In the 4 December 2026 prompt rehearsals on the same build, 2 of 55 first Sends on the Flip6 showed the notice, and one more tap on Send worked each time.

When the notice “Send wasn’t confirmed. Your question is kept.” appears and the question is still in the box, tap **Send** once more. Say: “I'll send that question again.” Do not tap Stop first, and do not rewrite the question.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. The mirror uses the same cable: if the cable comes out, the mirror window closes too. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Show folding on the Fold, or Notes on the Flip6, only if that specific step passed rehearsal on the demo build. Skip each step that was not rehearsed or did not pass.

Use [Prompts to ask](demo-day-sheet.md#prompts-to-ask) in the presenter sheet. On 4 December 2026, on build 67d8855, every model on both phones answered all three prompts correctly (prompts 1 and 2 in two rounds, prompt 3 in three). On the same day and build, the Stop step was rehearsed six times with Stop five seconds after Send: Bolt had finished every time, AceInstruct stopped mid-answer with 22 to 53 words kept, Nemotron Mini stopped before its first word, and Nemotron Nano 4B ended as **Done** in three of the six runs. Retry after Stop was rehearsed on the Flip6: the stopped Nemotron Mini row reached **Done** in about 30 seconds (55 words), and the stopped AceInstruct row restarted at once and reached **Done** in about 60 seconds (243 and 266 words). The other three rows did not change and the question box stayed empty. On the Fold, Retry after Stop is not verified. The two computer rows (Nemotron Nano 4B and Bolt, answered by the Mac) show **Done** first, in under 2 seconds. The slowest row is Nemotron Mini 4B on the phone. Point out the gap while the phone rows are still writing. **Confirm:** Check the times on the demo build.

**Confirm:** Steps 1 to 5 were rehearsed on build 67d8855, step 5 on the Flip6 only. Rehearse them once on the demo build and skip any step that does not pass there.

1. Send prompt 1. Wait for **Done** on all four rows (Flip6: about 20 seconds. Fold: about 10 seconds).
2. Paste prompt 2 (see [Prompts to ask](demo-day-sheet.md#prompts-to-ask)) and check that the full text is in the question box. If it is not, clear the box and go to step 3. Tap **Send** and wait for **Done** on all four rows (Flip6: about 35 seconds. Fold: about 20 seconds).
3. Send prompt 3. Wait for **Done** on all four rows (Flip6: about 20 seconds. Fold: about 10 seconds).
4. Send the Stop question from the presenter sheet. Count to five, then tap the page-level **Stop**, which attempts to cancel every answer still in progress. The two computer rows have usually finished by then. Point at the two phone rows: AceInstruct stops mid-answer and keeps the words already written, and Nemotron Mini stops before its first word. If the app asks you to try Stop again, tap **Stop** again. The phone rows need 70 to 125 seconds to finish this question, so use it only for Stop.
5. On the Flip6, tap **↻ Retry** on the stopped Nemotron Mini row. Only that row restarts. The other three rows do not change. It shows **Done** in about 30 seconds: describe the restart while it writes.
6. **Confirm:** Skip this step and stay on the Flip6 main screen unless both the two-phone setup and folding and unfolding the Fold passed rehearsal on the demo build. Send prompt 1 on the Fold, then fold and unfold it. Check whether **Front Page** returns with the same headline. If it changes or Front Page is unavailable, continue on the Flip6.
7. **Confirm:** Skip this step unless Notes on the Flip6 passed rehearsal on the demo build. Tap **Notes**, then open the scratch note. If the note is missing, skip this step. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or tap **Accept**, tap **Save**, and reopen the saved note.

If a phone row is still **Working** after one minute, narrate the speed gap or tap **Stop** if available. The page-level **Stop** attempts to cancel every answer still in progress. Move on after that.

## Recovery and live cautions

- **Question stays in the box.** When “Send wasn’t confirmed. Your question is kept.” appears and the question is still in the box, tap **Send** once more. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a computer row was answering and recovery passed rehearsal on the demo build, allow up to 30 seconds for new text and use the row’s retry control if enabled. If recovery was unchecked, failed rehearsal, or the row still does not answer, follow the Rehearsal recording guidance. If the mirror window closed, start the mirror again as in the T−2 action.
- **Model row gets stuck.** Tap **Stop** if available. If the app asks you to try Stop again, tap it again when available. If the affected row shows **Stopped** and **↻ Retry** is enabled, tap it. Otherwise continue with the available rows.
- **A call arrives on the Fold.** **Confirm:** If volume-down followed by Back passed rehearsal on the demo build, use that sequence. If it was unchecked, failed rehearsal, or leaves the call screen up, set the Fold aside. Continue on the Flip6.
- Do not close the Flip6 during the presentation. If it closes, reopen it flat. Continue only if **Front Page** and the expected rows are visible on the main screen. Otherwise follow the Rehearsal recording guidance.
- Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Restore the saved model configuration

Have the deployment owner restore the saved LaunchAgent and any separately supervised model it uses. Confirm the loaded model files and check the health of each listener. Use `--second-model` when the restored companion owns both model listeners. Verify fresh answer text and Done in each restored row.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, `nvonly-rollback.sh` and `nvlanes-rollback.sh` passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. The legacy MLX script `rollback-primary.sh` has an unverified backup target. Leave it unused until the deployment owner verifies the target. All three scripts are kept outside this repository.

## Rollback

- If an answer is still in progress and **Stop** is available, tap it. Return to **Ask** and clear any text still in the question field. Restore the original USB cable routing and fold posture.
- Tap **Discard** if the Rewrite preview is still open. Restore any operator-adjusted display, Focus, or power settings after the session.
- If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live. Otherwise, show working Flip6 rows only if the installed APK matches the trusted receipt and those rows passed readiness. Skip the unavailable comparison. If no rows qualify, describe the recorded results. Keep the preflight table for follow-up.
- If a deployment rollback is needed, hand off the signed APKs and companion LaunchAgent backup to the deployment owner. After the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Of those two builds, the [Compatibility page](../site/compatibility.html#results) lists results for 1596fbf. Schedule the restore separately from preflight and retain app data and logs.
