# Demo-day sheet (10 December 2026)

Lines marked **Confirm:** have yet to be rehearsed or checked on the demo build. Resolve each applicable check before presenting or follow its fallback.

<!-- DEMO-BUILD-SLOT -->
**Confirm:** Demo build: _not designated yet_. APK SHA-256: _not designated yet_.

## Before leaving

- Charge and pack the M5 Pro MacBook and Galaxy Z Flip6. Pack the power adapter and a USB-C data cable. For two phones, add the charged Z Fold 8 and a second data cable.
- **Confirm:** Designate a recording and verify offline playback. Without one, show the working Flip6 rows only if the installed APK matches the trusted receipt. If the receipt is missing or the digest differs, describe the recorded results.
- **Confirm:** Stage a scratch note on the Flip6 if you will show Notes. Skip the Notes step if the note is missing.
- The demo needs no external drive. On 4 December 2026 the model files and the deployment receipt were on the Mac's internal disk.

## Setup at the venue

1. Plug the Mac into power and keep its lid open. Connect the Flip6 by USB-C and open **Front Page** on the main screen. Do not join the room's Wi-Fi.
2. **Confirm:** Use the Fold only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone.
3. Turn on Do Not Disturb on each presentation phone, check its exceptions, and check Mac Focus. **Confirm:** Verify that the presentation screens stay awake. If only the Flip6 passes, use it alone. If the Flip6 check fails or is unfinished, verify Stay awake and the display timeout. If the check still fails or remains unfinished, follow the fallback ladder. The room sees every notification on a mirrored phone.
4. If a phone shows “Allow USB debugging?”, tap **Allow**. If it shows a USB-use sheet, dismiss it and return to **Front Page**.
5. Have the operator verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. Continue to the readiness check only if the installed APK matches the trusted receipt.
6. **Confirm:** Stage prompt 2 only if pasting it passed rehearsal on the demo build. Just before presenting, copy the full prompt on the Flip6 from the Prompts to ask section of this sheet open in the Flip6 browser, and copy nothing else afterwards. If pasting was not rehearsed or did not pass, skip prompt 2.
<!-- MIRROR-SLOT -->
7. **Confirm:** Start the read-only mirror of each presentation phone on the Mac: _steps not designated yet_. The room sees everything on a mirrored screen. Keep tapping on the phones themselves. If the mirror did not pass rehearsal on the demo build or does not start: _fallback not designated yet_.

## Readiness check

**Confirm:** Run preflight with both phones idle only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 alone. Verify its installed APK against the trusted receipt and require fresh text and **Done** on all four Flip6 rows before presenting.

When preflight is run, look for **READY**. Review each **WARN**. Review any Mac clock warning. The clock check runs on the presentation Mac and can warn when network time is unavailable. The computer running preflight checks GitHub. If the installed APK matches the trusted digest, an unavailable or different GitHub revision produces a warning. If preflight says **NOT READY**, review the failed checks and repeat any affected checks after an adjustment. If two-phone preflight still fails, switch to the verified Flip6-only flow. If that flow is unavailable, follow the fallback ladder. Once the applicable checks pass, send prompt 1 on each phone you plan to present. Require fresh text and **Done** on all four rows. Return to **Ask** and clear any text still in the question field.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. The mirror uses the same cable: if the cable comes out, the mirror window closes too. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Show folding on the Fold, or Notes on the Flip6, only if that specific step passed rehearsal on the demo build. Skip each step that was not rehearsed or did not pass.

**Confirm:** Steps 1 to 5 were rehearsed on build 67d8855, step 5 on the Flip6 only. Rehearse them once on the demo build and skip any step that does not pass there.

1. Send prompt 1. Wait for **Done** on all four rows.
2. Paste prompt 2 (see Prompts to ask) and check that the full text is in the question box. If it is not, clear the box and go to step 3. Tap **Send** and wait for **Done** on all four rows.
3. Send prompt 3. Wait for **Done** on all four rows.
4. Send `What does a GPU do?`. Count to five, then tap the page-level **Stop**, which attempts to cancel every answer still in progress. The two computer rows have usually finished by then. Point at the two phone rows: AceInstruct stops mid-answer and keeps the words already written, and Nemotron Mini stops before its first word. If the app asks you to try Stop again, tap **Stop** again.
5. On the Flip6, tap **↻ Retry** on the stopped Nemotron Mini row. Only that row restarts. The other three rows do not change. It shows **Done** in about 30 seconds: describe the restart while it writes.
6. **Confirm:** Skip this step and stay on the Flip6 main screen unless both the two-phone setup and folding and unfolding the Fold passed rehearsal on the demo build. Send prompt 1 on the Fold, then fold and unfold it. Check whether **Front Page** returns with the same headline. If it changes or Front Page is unavailable, continue on the Flip6.
7. **Confirm:** Skip this step unless Notes on the Flip6 passed rehearsal on the demo build. Tap **Notes**, then open the scratch note. If the note is missing, skip this step. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or tap **Accept**, tap **Save**, and reopen the saved note.

If a phone row is still **Working** after one minute, narrate the speed gap or tap **Stop** if available. The page-level **Stop** attempts to cancel every answer still in progress. Move on after that.

## Recovery moves

- **Question stays in the box.** When “Send wasn’t confirmed. Your question is kept.” appears and the question is still in the box, tap **Send** once more. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a computer row was answering and recovery passed rehearsal on the demo build, allow up to 30 seconds for new text and use the row’s retry control if enabled. If recovery was unchecked, failed rehearsal, or the row still does not answer, follow the fallback ladder. If the mirror window closed, start the mirror again as in setup step 7.
- **Model row gets stuck.** Tap **Stop** if available. If the app asks you to try Stop again, tap it again when available. If the affected row shows **Stopped** and **↻ Retry** is enabled, tap it. Otherwise continue with the available rows.
- **A call arrives on the Fold.** **Confirm:** If volume-down followed by Back passed rehearsal on the demo build, use that sequence. If it was unchecked, failed rehearsal, or leaves the call screen up, set the Fold aside. Continue on the Flip6.

## What to avoid live

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. Keep the Flip6 on its main screen and connected by USB-C. Leave installs, model changes and restores to the deployment owner after the session.

Do not close the Flip6 during the presentation. If it closes, reopen it flat. Continue only if **Front Page** and the expected rows are visible on the main screen. Otherwise follow the fallback ladder.

Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Fallback ladder

If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live. Otherwise, show working Flip6 rows only if the installed APK matches the trusted receipt and those rows passed readiness. Skip the unavailable comparison. If no rows qualify, describe the recorded results. If the signed build needs to be rolled back after the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Of those two builds, the Compatibility page lists results for 1596fbf.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, both saved NVIDIA rollback scripts passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. The legacy MLX script `rollback-primary.sh` has an unverified backup target. Leave it unused until the deployment owner verifies the target. All three scripts are kept outside this repository.

## Prompts to ask

<!-- DEMO-PROMPTS-SLOT -->
Measured on 4 December 2026 on both phones with build 67d8855: the time until all four rows show **Done**. **Confirm:** Check the times again on the demo build.

1. `What is 48 divided by 6? Reply with just the number.` Flip6: about 20 seconds. Fold: about 10 seconds.
2. `A GPU is designed to do many similar calculations in parallel. A CPU is designed for a wide range of general-purpose tasks. Using those facts, how does a GPU differ from a CPU? Answer in one sentence.` Flip6: about 35 seconds. Fold: about 20 seconds. Do not type this one on stage. **Confirm:** Tap **Ask the models…**, touch and hold the empty question box, and tap **Paste** to insert the staged text.
3. `In one sentence, name the planet closest to the Sun.` Flip6: about 20 seconds. Fold: about 10 seconds.

On all three, the two computer rows (Nemotron Nano 4B and Bolt, answered by the Mac) show **Done** first, in under 2 seconds. The slowest row is Nemotron Mini 4B on the phone. That gap is the point of the demo: say so while the phone rows are still writing.

For the Stop step only: `What does a GPU do?` Never let all four rows run to the end on this one: the phone rows need 70 to 125 seconds.
