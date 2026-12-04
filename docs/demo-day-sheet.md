# Demo-day sheet (10 December 2026)

Lines marked **Confirm:** have yet to be rehearsed or checked on the final build. Settle each one before the day.

<!-- DEMO-BUILD-SLOT -->
**Confirm:** Demo build: _not designated yet_. APK SHA-256: _not designated yet_.

## Before leaving

- Charge and pack the M5 Pro MacBook and Galaxy Z Flip6. Pack the power adapter and a USB-C data cable. For two phones, add the charged Z Fold 8 and a second data cable.
- **Confirm:** Designate a recording and verify offline playback. Without one, show the working Flip6 rows only if the installed APK matches the trusted receipt. If the receipt is missing or the digest differs, describe the recorded results.
- **Confirm:** Stage a scratch note on the Flip6 if you will show Notes. Skip the Notes step if the note is missing.

## Setup at the venue

1. Plug the Mac into power. Keep its lid open if closed-lid operation is uncertain. Connect the Flip6 by USB-C and open **Front Page** on the main screen.
2. **Confirm:** Use the Fold only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone.
3. Check Do Not Disturb, its exceptions and Mac Focus. **Confirm:** Check that the screens stay awake. Use the Flip6 main screen if only it passes.
4. Have the operator verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise describe the recorded results. Then do the readiness check below.

## Readiness check

For two phones, run preflight with both phones idle. For the Flip6 alone, **Confirm:** use a Flip-only check from the venue setup if the operator has a verified procedure. Verify the signed APK of the demo build and require fresh text and **Done** on all four Flip6 rows before presenting.

When preflight is run, look for **READY**. Review each **WARN**. If it says **NOT READY**, follow the fallback ladder. Send a short question on the Flip6 main screen across Nemotron Nano 4B, Bolt, AceInstruct and Nemotron Mini. Wait for fresh text and **Done** on every row before clearing the question. A phone row can take more than a minute. Open **Ask** to clear the question field.

## Live flow

Present on the Flip6 main screen. Add the Fold only if the two-phone setup passed rehearsal on the demo build. Show cable recovery, folding or Notes on the Fold only if that specific step passed rehearsal on the demo build. Otherwise keep USB-C connected, stay on the Flip6 main screen and skip those steps.

**Confirm:** Use the vetted prompts listed under Prompts to ask. If the list is empty, skip the scripted comparison.

1. Send the first vetted prompt on the Flip6 main screen. Follow the phone and Mac answers on the scoreboard.
2. Send the vetted comparison prompt on the Flip6 main screen. Tap the page-level **Stop** while Bolt is active. Stop applies to all active rows. If the app asks you to try Stop again, do so. When the Bolt row shows **Stopped** and **↻ Retry** is available, tap it.
3. **Confirm:** Skip this step and leave the cable connected if cable recovery has not been rehearsed on the demo build. Start a fresh comparison if Nemotron Nano 4B has stopped or finished. While words are still appearing on that row, unplug the phone's USB-C cable. Count to five. Check for **Paused** and point out any text still shown. Plug the cable back in and allow up to 30 seconds for new text on that row. If it does not continue, use **Retry** when available or move on.
4. **Confirm:** Only if the two-phone setup passed rehearsal on the demo build: send a short question on the Fold, then fold and unfold it and check that **Front Page** keeps the same headline. Otherwise stay on the Flip6 main screen.
5. **Confirm:** Rehearse **Notes** on the Flip6. Open the scratch note. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or **Accept** and **Save**. Reopen the saved note. If unrehearsed, skip Notes. Notes on the Fold is unverified.

## Three recovery moves

- **Question stays by Send.** If the answers stay unchanged and you see “Send wasn’t confirmed. Your question is kept.”, tap **Send** again with the retained question. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a computer row was answering, check for retained text and allow up to 30 seconds for new words. Use **Retry** if available. If recovery was unrehearsed or the row still does not answer, follow the fallback ladder.
- **Model row gets stuck.** Tap **Stop**, then **↻ Retry** on that row. If it stays unavailable, continue with the available rows.

## What to avoid live

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. Keep the Flip6 on its main screen and connected by USB-C. Leave installs, model changes and restores to the deployment owner after the session.

Do not close the Flip6 during the presentation.

Do not tap the OPOS GPU Link title during the presentation. **Confirm:** If the menu opens, tap the title again or press Back.

## Fallback ladder

If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live. Otherwise, if the installed APK matches the trusted receipt, show the working Flip6 rows and skip that comparison. If the receipt is missing or the digest differs, skip the live app flow and describe the recorded results. If the signed build needs to be rolled back after the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Of those two builds, the Compatibility page lists results for 1596fbf.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, `nvonly-rollback.sh` and `nvlanes-rollback.sh` passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. The legacy MLX script `rollback-primary.sh` has an unverified backup target. Leave it unused during the presentation. All three scripts are kept outside this repository.

## Prompts to ask

<!-- DEMO-PROMPTS-SLOT -->
_The vetted prompt list is added here before the demo._
