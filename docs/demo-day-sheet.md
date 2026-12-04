# Demo-day sheet (10 December 2026)

Lines marked **Confirm:** have yet to be rehearsed or checked on the final build. Settle each one before the day.

## Before leaving

- Charge and pack the M5 Pro MacBook and Galaxy Z Flip6. Pack the power adapter and a USB-C data cable. For two phones, add the charged Z Fold 8 and a second data cable.
- **Confirm:** Designate a recording and verify offline playback. Without one, show the working Flip6 rows and skip comparisons you cannot show live.
- **Confirm:** Stage a scratch note if showing Notes on the Fold. Use the Flip6 main-screen flow if the note is missing.

## Setup at the venue

1. Plug the Mac into power. Keep its lid open if closed-lid operation is uncertain. Connect the Flip6 by USB-C and open **Front Page** on the main screen.
2. **Confirm:** Use the Fold only if the two-phone setup was rehearsed and passed before the day. Otherwise use the Flip6 main screen alone.
3. Check Do Not Disturb, its exceptions and Mac Focus. **Confirm:** Check that the screens stay awake. Use the Flip6 main screen if only it passes.
4. Have the operator verify the signed build. Run preflight with both phones idle when using two phones. If a designated recording has passed offline playback, cue it at the opening frame. Otherwise use the working Flip6 rows and skip unavailable comparisons.

## Readiness check

**Confirm:** The documented preflight reads both phones. If you present with the Flip6 alone, ask the operator for the Flip-only preflight result. Without one, rely on the signed-build check and four fresh **Done** rows.

When preflight is run, look for **READY**. Review each **WARN**. If it says **NOT READY**, follow the fallback ladder. Send a short question on the Flip6 main screen across Nemotron Nano 4B, Bolt, AceInstruct and Nemotron Mini. Wait for fresh text and **Done** on every row before clearing the question. A phone row can take more than a minute. Open **Ask** to clear the question field.

**Confirm:** Use the Fold only if the two-phone setup was rehearsed and passed before the day. Otherwise use the Flip6 main screen alone.

## Live flow

1. Send the opening question on the primary phone. Follow the phone and Mac answers on the scoreboard.
2. Send the longer comparison question. Tap the page-level **Stop** while Bolt is active. Stop applies to all active rows. If the app asks you to try Stop again, do so. When the Bolt row shows **Stopped** and **↻ Retry** is available, tap it.
3. **Confirm:** Rehearse cable recovery. Unplug after a few words appear. Point out the retained text at **Paused**. Reconnect and watch for new text. If unchecked, keep the cable connected.
4. **Confirm:** Send a short question on the Fold. Rehearse folding and unfolding with the same **Front Page** headline. If unchecked, stay on the Flip6 main screen.
5. **Confirm:** Rehearse **Notes** on the Fold. Open the scratch note. Tap **⋯**, then **Rewrite** and **Tidy prose**. Tap **Discard** to keep the original, or **Accept** and **Save**. Reopen the saved note. If unchecked, skip Notes.

## Three recovery moves

- **Question stays by Send.** If the answers stay unchanged and you see “Send wasn’t confirmed. Your question is kept.”, tap **Send** again with the retained question. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** Check whether the **Paused** row resumes from the retained text. If unchecked or unsuccessful, follow the fallback ladder.
- **Model row gets stuck.** Tap **Stop**, then **↻ Retry** on that row. If it stays unavailable, continue with the available rows.

## What to avoid live

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. Keep the Flip6 on its main screen and connected by USB-C. Leave installs, model changes and restores to the deployment owner after the session.

## Fallback ladder

If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live. Otherwise show the working Flip6 rows and skip that comparison. If the signed build needs to be rolled back after the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Only 1596fbf has results on the Compatibility page.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, `nvonly-rollback.sh` and `nvlanes-rollback.sh` passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. Skip the legacy MLX script `rollback-primary.sh` on demo day because its backup target is unverified. All three scripts are kept outside this repository.

## Prompts to ask

<!-- DEMO-PROMPTS-SLOT -->
_The vetted prompt list is added here before the demo._
