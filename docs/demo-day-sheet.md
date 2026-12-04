# Demo-day sheet (10 December 2026)

**Confirm:** Check on the demo build before presenting or follow the stated fallback.

<!-- DEMO-BUILD-SLOT -->
**Confirm:** Demo build: _not designated yet_. APK SHA-256: _not designated yet_.

## Before leaving

- Pack the charged M5 Pro MacBook and Flip6, power adapter and USB-C data cable. For two phones, add the charged Fold and second data cable.
- **Confirm:** Designate a recording and verify that it plays offline. If there is none, the fallback ladder starts at its second step.
- **Confirm:** Stage a Flip6 scratch note for Notes. Skip step 7 if it’s missing.
- No external drive needed. The 4 December 2026 rehearsal models and receipt were on the Mac’s internal disk.

## Setup at the venue

1. Plug in the Mac, lid open. Connect the Flip6 by USB-C and open **Front Page** on its main screen. Avoid the room’s Wi-Fi.
2. **Confirm:** Connect the Fold with the second USB-C data cable and open **Front Page** on it only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone.
3. Turn on Do Not Disturb on each presentation phone and check its exceptions: the room sees every notification on a mirrored phone. Check Mac Focus. **Confirm:** Verify that each presentation screen stays awake. If a screen fails or was not checked, verify Stay awake and a display timeout of at least 10 minutes, then check again. If the Fold still fails, use the Flip6 alone. If the Flip6 still fails, follow the fallback ladder.
4. If asked “Allow USB debugging?”, tap **Allow**. Dismiss any USB-use sheet and return to **Front Page**.
5. Have the operator verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise say the fallback line (fallback ladder, step 3). Continue to the readiness check only if the installed APK matches the trusted receipt.
<!-- MIRROR-SLOT -->
6. **Confirm:** Read-only Mac mirror for each presentation phone: _steps not designated yet_. The room sees the whole screen. Tap on the phones. If startup fails or demo-build rehearsal did not pass: _fallback not designated yet_.

## Readiness check

**Confirm:** Run preflight with both phones idle only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 alone: verify its installed APK against the trusted receipt and go on to prompt 1 below.

Look for **READY** and review each **WARN**. The presentation Mac checks its clock and may warn if network time is unavailable. The preflight computer checks GitHub and warns of revision drift or unavailability if the installed APK matches the trusted digest. For **NOT READY**, review failures, adjust and recheck. If two-phone preflight still fails, use only the Flip6.

Then send prompt 1 on each phone you plan to present and require fresh text and **Done** on all four rows. Drop a phone that fails. If the Flip6 fails, follow the fallback ladder. On **Front Page**, tap **Ask the models…** and clear the question box.

<!-- PROMPT2-SLOT -->
**Confirm:** Last, stage prompt 2 only if pasting it passed rehearsal on the demo build: on the Flip6, copy the full prompt from _source not designated yet_ and copy nothing else afterwards. If pasting was not rehearsed or did not pass, skip live step 2.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. The mirror uses the same cable: if the cable comes out, the mirror window closes too. Use the Fold only in step 6. Tap **Ask the models…**, type the prompt and tap **Send**. Skip any step that did not pass rehearsal on the demo build.

**Confirm:** Steps 1 to 5 were rehearsed on build 67d8855, step 5 on the Flip6 only. Rehearse them once on the demo build.

**One-minute rule:** in steps 1 to 3, if a row is still **Working** one minute after **Send**, say that the phone is the slower side, tap **Stop** if it is enabled, and go to the next step.

1. Send prompt 1. Wait for **Done** on all four rows.
2. If prompt 2 was not staged, go to step 3. Tap **Ask the models…**, touch and hold the empty question box and tap **Paste**. If **Paste** does not appear or the box does not hold all of prompt 2 ([Prompts to ask](#prompts-to-ask)), clear the box and go to step 3. Otherwise tap **Send** and wait for **Done** on all four rows.
3. Send prompt 3. Wait for **Done** on all four rows.
4. Send the Stop question, `What does a GPU do?`. Count to five, then tap the page-level **Stop** to try to cancel running answers. In all six rehearsals Bolt had finished. Nemotron Nano 4B had finished in three. Point at both phone rows and describe what you see. In rehearsal AceInstruct kept its partial answer and Nemotron Mini stopped before its first word. If the app says “Could not stop every answer. Try Stop again.”, tap **Stop** once more when it is enabled. If answers keep running after that, let them finish and skip step 5.
5. On the Flip6, tap **↻ Retry** on the stopped Nemotron Mini row. If **↻ Retry** is not enabled there, skip this step. Only that row restarts. The other three rows do not change. It shows **Done** in about 30 seconds: describe the restart while it writes.
6. **Confirm:** Skip unless the Fold passed readiness and both two-phone setup and folding passed rehearsal on the demo build. Send prompt 1 on the Fold, then fold and unfold at the rehearsed moment. Say if **Front Page** returns with the same headline. Otherwise set the Fold aside and continue on the Flip6.
7. **Confirm:** Skip this step unless Notes on the Flip6 passed rehearsal on the demo build. Open the scratch note in **Notes**, or skip if it’s missing. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or tap **Accept**, tap **Save**, and reopen the saved note. If a control or preview is missing, press Back and end the live flow.

## Recovery moves

- **Question stays in the box.** When “Send wasn’t confirmed. Your question is kept.” appears and the question is still in the box, tap **Send** once more. If the notice appears again, follow the fallback ladder. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a computer row was answering and recovery passed rehearsal on the demo build, allow up to 30 seconds for new text, then use the row’s retry control once if it is enabled. If nothing was answering, send the next prompt. If recovery was unchecked, failed rehearsal, or a computer row still does not answer, follow the fallback ladder.
- **A phone’s mirror window closes.** **Confirm:** Plug that phone’s cable back in and start its mirror again as in setup step 6. The window does not come back by itself.
- **Model row gets stuck.** Follow the one-minute rule. If the app says “Could not stop every answer. Try Stop again.”, tap **Stop** once more when it is enabled. If the stuck row is a phone row on the Flip6 and shows **Stopped** with **↻ Retry** enabled, you can tap it: that was rehearsed on build 67d8855 on the Flip6 only. Otherwise continue with the rows that answered.
- **A call arrives on the Fold.** **Confirm:** If volume-down followed by Back passed rehearsal on the demo build, use that sequence once. Set the Fold aside if unchecked, failed in rehearsal, or the call stays visible. Continue on the Flip6 with the next step.

## What to avoid live

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. Keep the Flip6 on its main screen and connected by USB-C. Leave installs, model changes and restores to the deployment owner after the session.

Do not close the Flip6 during the presentation. If it closes, reopen it flat. Continue only if **Front Page** and the expected rows are visible on the main screen. Otherwise follow the fallback ladder.

Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Fallback ladder

1. If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live.
2. Otherwise show working Flip6 rows only if the installed APK matches the trusted receipt and those rows passed readiness. Skip the unavailable comparison.
3. If no rows qualify, say the fallback line: “In rehearsal on 4 December, all four rows on the Flip6 answered the first question within about 20 seconds. The two computer rows finished first, in under 2 seconds.”

If the signed build needs to be rolled back after the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Of those two builds, the [Compatibility page](../site/compatibility.html#results) lists results for 1596fbf.

After the session, only the deployment owner restores models. Leave the legacy MLX script unused until its backup target is verified. See the [runbook](demo-runbook.md#restore-the-saved-model-configuration) for the script checks.

## Prompts to ask

<!-- DEMO-PROMPTS-SLOT -->
Measured on 4 December 2026 on both phones with build 67d8855: the time until all four rows show **Done**. **Confirm:** Check the times again on the demo build. Until then, treat them as estimates.

1. `What is 48 divided by 6? Reply with just the number.` Flip6: about 20 seconds. Fold: about 10 seconds.
2. `A GPU is designed to do many similar calculations in parallel. A CPU is designed for a wide range of general-purpose tasks. Using those facts, how does a GPU differ from a CPU? Answer in one sentence.` Flip6: about 35 seconds. Fold: about 20 seconds. Do not type this one on stage: paste it in live step 2.
3. `In one sentence, name the planet closest to the Sun.` Flip6: about 20 seconds. Fold: about 10 seconds.

In those measurements the two computer rows (Nemotron Nano 4B and Bolt, answered by the Mac) showed **Done** first, in under 2 seconds, and the slowest row was Nemotron Mini 4B on the phone. That gap is the point of the demo: say so while the phone rows are still writing.

For the Stop step only: `What does a GPU do?` Phone rows take 70 to 125 seconds.
