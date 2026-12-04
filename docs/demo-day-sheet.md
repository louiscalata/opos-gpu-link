# Demo-day sheet (10 December 2026)

Lines marked **Confirm:** have yet to be rehearsed or checked on the final build. Settle each one before the day.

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
3. Before you start, put both phones on Do Not Disturb and check Mac Focus. **Confirm:** Check that the screens stay awake. Use the Flip6 main screen if only it passes.
4. If a phone shows “Allow USB debugging?”, tap **Allow**. If it shows a USB-use sheet, dismiss it and return to **Front Page**.
5. Have the operator verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. Then do the readiness check below.
6. **Confirm:** On the Flip6, copy prompt 2 from this sheet to the clipboard just before presenting. Rehearse pasting it into the question box after prompt 1 and check that the full text matches. Clear the question box after rehearsal.

## Readiness check

For two phones, run preflight with both phones idle. For the Flip6 alone, verify the signed APK of the demo build and require fresh text and **Done** on all four Flip6 rows before presenting.

When preflight is run, look for **READY**. Review each **WARN**. A clock or GitHub warning is expected when the Mac is offline. If it says **NOT READY**, follow the fallback ladder. Send a short question on the Flip6 main screen across Nemotron Nano 4B, Bolt, AceInstruct and Nemotron Mini. Wait for fresh text and **Done** on every row before clearing the question. A phone row can take more than a minute. Open **Ask** to clear the question field.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Show folding or Notes on the Fold only if that specific step passed rehearsal on the demo build. Otherwise stay on the Flip6 main screen and skip those steps.

1. Send prompt 1. Wait for **Done** on all four rows.
2. Send prompt 2 without typing it (see Prompts to ask). Wait for **Done** on all four rows.
3. Send prompt 3. Wait for **Done** on all four rows.
4. Send `What does a GPU do?`. Count to five, then tap the page-level **Stop**. **Confirm:** Rehearse the five-second cue and check that Bolt is already **Done**. Rows still working show **Stopped** and keep any text already written. Do not tap **↻ Retry** on this question. If the app asks you to try Stop again, do so. Once the rows have stopped, you can send a new question.
5. **Confirm:** Only if the two-phone setup passed rehearsal on the demo build: send a short question on the Fold, then fold and unfold it and check that **Front Page** keeps the same headline. Otherwise stay on the Flip6 main screen.
6. **Confirm:** Rehearse **Notes** on the Flip6. Open the scratch note. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or **Accept** and **Save**. Reopen the saved note. If unrehearsed, skip Notes. Notes on the Fold is unverified.

If a phone row is still **Working** at 40 seconds, narrate the speed gap or tap **Stop**. Do not wait for it.

## Five recovery moves

- **Question still in the box.** If the question is still in the box after Send, tap Send again.
- **Question stays by Send.** If the answers stay unchanged and you see “Send wasn’t confirmed. Your question is kept.”, tap **Send** again with the retained question. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a computer row was answering, check for retained text and allow up to 30 seconds for new words. Use **Retry** if available. If recovery was unrehearsed or the row still does not answer, follow the fallback ladder.
- **Model row gets stuck.** Tap **Stop**, then **↻ Retry** on that row. If it stays unavailable, continue with the available rows.
- **A call arrives on the Fold.** **Confirm:** Press volume-down, then Back, and continue on the Flip6.

## What to avoid live

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. Keep the Flip6 on its main screen and connected by USB-C. Leave installs, model changes and restores to the deployment owner after the session.

Do not close the Flip6 during the presentation. If it closes, open it flat and continue.

Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Fallback ladder

If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live. Otherwise, if the installed APK matches the trusted receipt, show the working Flip6 rows and skip that comparison. If the receipt is missing or the digest differs, skip the live app flow and describe the recorded results. If the signed build needs to be rolled back after the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Of those two builds, the Compatibility page lists results for 1596fbf.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, `nvonly-rollback.sh` and `nvlanes-rollback.sh` passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. The legacy MLX script `rollback-primary.sh` has an unverified backup target. Leave it unused during the presentation. All three scripts are kept outside this repository.

## Prompts to ask

<!-- DEMO-PROMPTS-SLOT -->
Measured on 4 December 2026 on both phones with build 67d8855: the time until all four rows show **Done**. **Confirm:** Check the times again on the demo build.

1. `What is 48 divided by 6? Reply with just the number.` Flip6: about 20 seconds. Fold: about 10 seconds.
2. `A GPU is designed to do many similar calculations in parallel. A CPU is designed for a wide range of general-purpose tasks. Using those facts, how does a GPU differ from a CPU? Answer in one sentence.` Flip6: about 35 seconds. Fold: about 20 seconds. Do not type this one on stage. **Confirm:** Tap **Ask the models…**, touch and hold the empty question box, and tap **Paste** to insert the staged text.
3. `In one sentence, name the planet closest to the Sun.` Flip6: about 20 seconds. Fold: about 10 seconds.

On all three, the two Mac rows show **Done** first, in under 2 seconds. The slowest row is Nemotron Mini 4B on the phone. That gap is the point of the demo: say so while the phone rows are still writing.

For the Stop step only: `What does a GPU do?` Never let this one run to the end: the phone rows need 70 to 125 seconds.
