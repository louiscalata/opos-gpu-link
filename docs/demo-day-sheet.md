# Demo-day sheet (10 December 2026)

**Confirm:** Check on the demo build before presenting or follow the stated fallback.

<!-- DEMO-BUILD-SLOT -->
**Confirm:** Demo build: `608f8e2` with auto-start integration at `e7b1fdb`. APK SHA-256: `cb27d288031229c9ff0738dd0279118cd6c5c67d611e3886e888d55f8d24305a`. Installed on the Flip6 and Fold 8 since 7:42 AM PST on 8 December 2026.

## Before leaving

- Pack the charged M5 Pro MacBook and Flip6, power adapter and USB-C data cable. For two phones, add the charged Fold and second data cable.
- **Confirm:** Designate a recording and verify that it plays offline. If there is none, or playback was not checked or failed, the fallback ladder starts at its second step.
- **Confirm:** Stage a Flip6 scratch note for Notes. Skip live step 7 if it’s missing.
- No external drive needed. The 4 December 2026 rehearsal models and receipt were on the Mac’s internal disk.

## Setup at the venue

1. Plug in the Mac, lid open. Connect the Flip6 by USB-C and open **Front Page** on its main screen. Avoid the room’s Wi-Fi.
2. **Confirm:** Connect the Fold with the second USB-C data cable and open **Front Page** on it only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone.
3. Turn on Do Not Disturb on each presentation phone and check its exceptions: the room sees every notification on a mirrored phone. Check Mac Focus. **Confirm:** Verify that each presentation screen stays unlocked and awake. If a screen fails or was not checked, verify Stay awake and a display timeout of at least 10 minutes, then check again. If the Fold still fails, use the Flip6 alone. If the Flip6 still fails, follow the fallback ladder.
4. If asked “Allow USB debugging?”, tap **Allow**. Dismiss any USB-use sheet and return to **Front Page**.
5. Have the operator verify each presentation phone’s installed APK against the trusted receipt for the demo build. Set aside a Fold whose digest differs. If the receipt is missing or the Flip6’s digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise say the fallback line (fallback ladder, step 3). Continue to the readiness check only with phones whose installed APK matches the trusted receipt.
6. <!-- MIRROR-SLOT --> **Confirm:** Read-only Mac mirror for each presentation phone: _steps not designated yet_. The room sees the whole screen. Tap on the phones. If startup fails or demo-build rehearsal did not pass: _fallback not designated yet_.

## Readiness check

**Confirm:** Run preflight with both phones idle only if the two-phone setup passed rehearsal on the demo build and neither phone was set aside. Otherwise use the Flip6 alone: verify its installed APK against the trusted receipt and go on to prompt 1 below.

Look for **READY** and review each **WARN**. The presentation Mac checks its clock and may warn if network time is unavailable. The preflight computer checks GitHub and warns of revision drift or unavailability if the installed APK matches the trusted digest. For **NOT READY**, review failures, adjust and recheck. If preflight does not end with **READY**, use only the Flip6.

Then send prompt 1 on each phone you plan to present and require fresh text and **Done** on all four rows within one minute. Drop a phone that fails. If the Flip6 fails, follow the fallback ladder. On **Front Page**, tap **Ask the models…**, clear the question box and return to **Front Page**.

<!-- PROMPT2-SLOT -->
**Confirm:** Stage prompt 2 last. If pasting it passed rehearsal on the demo build and _source not designated yet_ is available on the Flip6, copy the full prompt there, return to **Front Page** and copy nothing else afterwards. Otherwise skip live step 2.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. The mirror uses the same cable: if the cable comes out, the mirror window closes too. Use the Fold only in step 6. To send a prompt, tap **Ask the models…**, type it and tap **Send**. Prompt 2 is pasted instead (step 2).

**One-minute rule:** in steps 1 to 3 and step 5, if a row is still **Working...** after one minute, say whether the phone or the computer is still writing and tap **Stop** if it is enabled. Go on when no row shows **Working...**. If one keeps working, follow the fallback ladder.

**If in doubt:** when the screen shows something this sheet does not cover, or you cannot tell what to do next, stop and follow the [fallback ladder](#fallback-ladder).

**Confirm:** Steps 1 to 5 were rehearsed on build 67d8855, step 5 on the Flip6 only. Skip any of them that was not rehearsed on the demo build or did not pass.

1. Send prompt 1. Wait for **Done** on all four rows.
2. If prompt 2 was not staged, go to step 3. Tap **Ask the models…**, touch and hold the empty question box and tap **Paste**. If **Paste** does not appear or the box does not hold all of prompt 2 ([Prompts to ask](#prompts-to-ask)), clear the box and go to step 3. Otherwise tap **Send** and wait for **Done** on all four rows.
3. Send prompt 3. Wait for **Done** on all four rows.
4. Send the Stop question exactly as written: `What does a GPU do?` Count to five, then tap the page-level **Stop** to try to cancel running answers. In all six rehearsals Bolt had finished. Nemotron Nano 4B had finished in three of those six. Point at both phone rows and describe what you see. In rehearsal AceInstruct kept its partial answer and Nemotron Mini stopped before its first word. If the app says “Could not stop every answer. Try Stop again.” or “Still starting. Try Stop again.”, tap **Stop** once more when it is enabled. If **Stop** is not enabled, or answers keep running after that, let them finish and skip step 5.
5. On the Flip6, tap **↻ Retry** on the stopped Nemotron Mini row. If **↻ Retry** is not enabled there, skip this step. In rehearsal only that row restarted, the other three rows did not change, and it showed **Done** in about 30 seconds. Describe the restart while it writes.
6. **Confirm:** Skip unless the Fold passed readiness and both two-phone setup and folding passed rehearsal on the demo build. Send prompt 1 on the Fold and note the **Front Page** headline, then fold and unfold at the rehearsed moment. Say so if the same headline is back. Then set the Fold aside and go on to step 7 on the Flip6.
7. **Confirm:** Skip this step unless Notes on the Flip6 passed rehearsal on the demo build. Open the scratch note in **NOTES**, or skip if it’s missing. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or tap **Accept**, tap **Save**, reopen the note and check that the rewrite is there. If a control, the preview or the rewrite is missing, press Back and end the live flow.

## Recovery moves

- **Question stays in the box.** When “Send wasn’t confirmed. Your question is kept.” appears and the question is still in the box, tap **Send** once more. If the notice appears again, follow the fallback ladder. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable and carry on with the step you were in. **Confirm:** If a computer row was answering when the cable moved and recovery passed rehearsal on the demo build, allow up to 30 seconds for new text. If none comes, use the row’s retry control once if it is enabled. If recovery was unchecked or failed rehearsal, or the row still does not answer, follow the fallback ladder.
- **A phone’s mirror window closes.** **Confirm:** Plug that phone’s cable back in and start its mirror again as in setup step 6. The window does not come back by itself.
- **Model row gets stuck.** In steps 1 to 3 and step 5, follow the one-minute rule. In step 4, follow that step’s own exits.
- **A call arrives on the Fold.** **Confirm:** If volume-down followed by Back passed rehearsal on the demo build, use that sequence once. Set the Fold aside if unchecked, failed in rehearsal, or the call stays visible. Then carry on with the Flip6 step you were in, or with step 7 if the call came during step 6.

## What to avoid live

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified. Keep the Flip6 on its main screen and connected by USB-C. Leave installs, model changes and restores to the deployment owner after the session.

Do not close the Flip6 during the presentation. **Confirm:** If it closes, reopen it flat. Continue only if **Front Page** and the expected rows are visible on the main screen. Otherwise follow the fallback ladder.

Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Fallback ladder

1. If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live.
2. Otherwise show working Flip6 rows only if the installed APK matches the trusted receipt, those rows passed readiness and the room can see them. Skip the unavailable comparison.
3. If no rows qualify, say the fallback line: “In rehearsal on 4 December, all four rows on the Flip6 answered the first question within about 20 seconds. The two computer rows finished first, in under 2 seconds.”

If the signed build needs to be rolled back after the session, the deployment owner tries these builds in this order: **5b35d5c** (the previous final demo build), **3778057a**, **96144bd5** (a build with the wireless client), **68f94e5** and **ef2c9328**. The [Compatibility page](../site/compatibility.html#results) gives results for 68352ae and for older builds, but for none of these five.

After the session, only the deployment owner restores models. Leave the legacy MLX script unused until its backup target is verified. See the [runbook](demo-runbook.md#restore-the-saved-model-configuration) for the script checks.

## Prompts to ask

<!-- DEMO-PROMPTS-SLOT -->
Measured on 4 December 2026 on both phones with build 67d8855: the time until all four rows show **Done**. **Confirm:** Check the times again on the demo build. If they were not rechecked or they differ, give these figures as rehearsal results only.

1. `What is 48 divided by 6? Reply with just the number.` Flip6: about 20 seconds. Fold: about 10 seconds.
2. `A GPU is designed to do many similar calculations in parallel. A CPU is designed for a wide range of general-purpose tasks. Using those facts, how does a GPU differ from a CPU? Answer in one sentence.` Flip6: about 35 seconds. Fold: about 20 seconds. Do not type this one on stage: paste it in live step 2.
3. `In one sentence, name the planet closest to the Sun.` Flip6: about 20 seconds. Fold: about 10 seconds.

In those measurements the two computer rows (Nemotron Nano 4B and Bolt, answered by the Mac) showed **Done** first, in under 2 seconds, and the slowest row was Nemotron Mini 4B on the phone. That gap is the point of the demo: if the computer rows finish first live, say so while the phone rows are still writing.

For the Stop step only: `What does a GPU do?` Left running in rehearsal, the phone rows took 70 to 125 seconds.
