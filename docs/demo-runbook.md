# OPOS GPU Link runbook

Galaxy Z Flip6 and Z Fold 8 on USB-C data cables to the M5 Pro MacBook. Run as the Mac user who owns the companion GUI LaunchAgent.

The presenter’s short version is the [Demo-day sheet](demo-day-sheet.md).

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

Set `PREFLIGHT_SSH_HOST` to the SSH host or alias of the presentation Mac. Set `DEMO_BUILD_COMMIT` to the full source commit and `DEMO_APK_SHA256` to the SHA-256 of the Mac-signed APK from the trusted deployment receipt or build output. Each presentation phone must use that signed artifact. The Android package reports a fixed version, so its installed APK hash is the verification. The checker compares the installed APK with the trusted receipt digest and reports live upstream drift or unavailability as a warning. Set `BOLT_GGUF` to the absolute Bolt GGUF path on the Mac and verify that the running LaunchAgent names the NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0 GGUF in `--model-path`. Preserve the verified LaunchAgent. For a new llama.cpp agent, pass both pinned GGUFs with `--model-path` and `--extra-model-path`, and repeat `--serial` for both phones. The stock deploy script refuses an agent with multiple phone targets or explicit extra model mappings. Keep the signed artifact and its source commit together at build time. Use `--adb /path/to/adb` if the existing companion’s adb is missing from its LaunchAgent arguments.

<!-- DEMO-BUILD-SLOT -->
- Demo build: _not designated yet_
- APK SHA-256: _not designated yet_

## Readiness check

**Confirm:** Run preflight with both phones idle only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 alone: verify its installed APK against the trusted receipt and go on to prompt 1 below.

The checker reads the live setup. The single-server check can send one short loopback completion outside Android app history. It reads both USB serials from the companion LaunchAgent and uses the existing adb server and forwards. A successful run exits 0 with **READY**. Any FAIL exits 1 with **NOT READY**. An absent phone blocks its dependent checks. OPOS GPU Link traffic uses USB-C. The GitHub and network time checks use the available network connections.

With `--second-model`, preflight checks that the companion owns one healthy listener for each configured GGUF and each phone reports the extra computer pane ready. Look for **READY** and review each **WARN**. The presentation Mac checks its clock and may warn if network time is unavailable. The preflight computer checks GitHub and warns of revision drift or unavailability if the installed APK matches the trusted digest. For **NOT READY**, review failures, adjust and recheck. If two-phone preflight still fails, use only the Flip6.

Then send prompt 1 on each phone you plan to present and require fresh text and **Done** on all four rows. Drop a phone that fails. If the Flip6 fails, follow the Rehearsal recording guidance. On **Front Page**, tap **Ask the models…** and clear the question box.

For a phone-local service check, run `python3 tools/demo_smoke.py --adb "$ADB" --serial "$PHONE_SERIAL" --panes phone gpu "$SECOND_PHONE_PANE" g1` for each phone. For a completion check, set `SMOKE_QUESTION` to prompt 1 from the presenter sheet and pass `--question "$SMOKE_QUESTION"`. Require fresh text and **Done** on all four rows for that request. Use the configured second phone pane ID. The **Front Page** rehearsal also checks row layout and app controls.

## Rehearsal recording

1. If a designated recording has passed offline playback, cue it for any essential comparison you cannot show live.
2. Otherwise show working Flip6 rows only if the installed APK matches the trusted receipt and those rows passed readiness. Skip the unavailable comparison.
3. If no rows qualify, say the fallback line: “In rehearsal on 4 December, all four rows on the Flip6 answered the first question within about 20 seconds. The two computer rows finished first, in under 2 seconds.”

Use the recording lines in **If a check flags a problem** only after the recording has been cued.

<!-- REHEARSAL-RECORDING-SLOT -->
- File name: _not designated yet_
- SHA-256: _not designated yet_
- Build: _not designated yet_ (the recording must be made on the demo build)
- Location on the presentation Mac: _not designated yet_

The demo needs no external drive. On 4 December 2026 the model files and the deployment receipt were on the Mac’s internal disk.

## Mirror for the room

<!-- MIRROR-SLOT -->
- **Confirm:** Read-only Mac mirror for each presentation phone: _steps not designated yet_. The room sees the whole screen. Tap on the phones. If startup fails or demo-build rehearsal did not pass: _fallback not designated yet_.

## Ten minutes before going live

| Time | Action |
| --- | --- |
| T−10 | Plug in the Mac, lid open. Connect the Flip6 by USB-C and open **Front Page** on its main screen. Avoid the room’s Wi-Fi. **Confirm:** Connect the Fold with the second USB-C data cable and open **Front Page** on it only if the two-phone setup passed rehearsal on the demo build. Otherwise use the Flip6 main screen alone. Turn on Do Not Disturb on each presentation phone and check its exceptions: the room sees every notification on a mirrored phone. Check Mac Focus. **Confirm:** Verify that each presentation screen stays awake. If a screen fails or was not checked, verify Stay awake and a display timeout of at least 10 minutes, then check again. If the Fold still fails, use the Flip6 alone. If the Flip6 still fails, follow the Rehearsal recording guidance. If asked “Allow USB debugging?”, tap **Allow**. Dismiss any USB-use sheet and return to **Front Page**. |
| T−8 | Have the operator verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise say the fallback line (Rehearsal recording, step 3). Continue to the readiness check only if the installed APK matches the trusted receipt. Save the table if preflight runs. |
| T−6 | Triage each FAIL and WARN using the table below. Check notification exceptions on the actual presentation screens. |
| T−4 | Repeat applicable readiness checks after an operator adjustment. Then send prompt 1 on each phone you plan to present and require fresh text and **Done** on all four rows. Drop a phone that fails. If the Flip6 fails, follow the Rehearsal recording guidance. On **Front Page**, tap **Ask the models…** and clear the question box. Use only the steps that passed rehearsal on the demo build. |
| T−2 | Use only the phones that passed readiness. Let inference finish. On **Front Page**, tap **Ask the models…** and clear the question box. The last practice answer can remain on the scoreboard. **Confirm:** Designate a recording and verify that it plays offline. If there is none, the Rehearsal recording guidance starts at its second step. Cue the opening frame if a designated recording has passed offline playback. **Confirm:** Read-only Mac mirror for each presentation phone: _steps not designated yet_. The room sees the whole screen. Tap on the phones. If startup fails or demo-build rehearsal did not pass: _fallback not designated yet_. Follow the prompt 2 staging instruction below last. |

<!-- PROMPT2-SLOT -->
**Confirm:** Last, stage prompt 2 only if pasting it passed rehearsal on the demo build: on the Flip6, copy the full prompt from _source not designated yet_ and copy nothing else afterwards. If pasting was not rehearsed or did not pass, skip live step 2.

## If a check flags a problem

| Check | Operator action | What to say if live |
| --- | --- | --- |
| ADB server, USB | Check the companion’s adb, the data cable and USB debugging authorization. If only the Flip6 passes readiness, use it alone. If the Flip6 fails, cue the verified offline recording or say the fallback line. | “I’ll use the connected phone for this part.” |
| Build | Verify the installed APK against the trusted receipt for the demo build. If the receipt is missing or the digest differs, skip the live app flow: cue the designated recording if it has passed offline playback, otherwise say the fallback line. | If cued: “I’ll show the verified build from rehearsal.” |
| Crash buffer | Inspect the retained entry and compare it with the install and rehearsal times. If the Fold is unstable, use the Flip6 main screen if its APK matches the trusted receipt and its readiness checks pass. If the Flip6 is unstable or fails those checks, cue the designated recording if it passed offline playback. Otherwise say the fallback line. | When skipping the live comparison, say “I’ll skip this live comparison.” |
| Battery, screen | Connect power if low. Verify ten-minute timeout, Stay awake and unlocked presentation panels. | “I’m keeping the screen awake for the comparison.” |
| Phone DND, Mac Focus | Confirm Do Not Disturb and its exceptions on each visible display. The Mac assertion file is advisory. | “I’ll clear that notification.” |
| Clock | Confirm date, time and local zone against an independent clock. The phones are compared to the Mac. | |
| Phone app API, Link listener, llama-server | Check Termux and the app API, Link listener and model process. Use only rows confirmed healthy. Follow the Rehearsal recording guidance for unavailable comparisons. | If cued: “I’ll show the available row and use the rehearsal recording for the comparison.” |
| Termux:Boot | Confirm the add-on and executable `50-opos-gpu-link` hook in Termux if the checker cannot read it. | “I’ll leave the phone service running.” |
| USB forward | Check forward ownership for each phone and verify the corresponding row. If the Fold forward still fails, drop the Fold and use the Flip6 only if it passes readiness. If the Flip6 forward still fails, follow the Rehearsal recording guidance. | |
| Launchd, health | Check the GUI login and companion log for the running job and its model endpoint. Follow the Rehearsal recording guidance if the computer row is unavailable. | If cued: “I’ll demonstrate the phone row and show the computer row from rehearsal.” |
| Mac gpu, Mac g1 | Check each configured GGUF path and its companion-owned listener. Retry preflight when both listeners are healthy. Follow the Rehearsal recording guidance if the comparison is unavailable. | If cued: “I’ll show the completed comparison from rehearsal.” |
| Model, completion | With two models, verify fresh text and **Done** on all four rows on each presentation phone. If a key-protected single server produces a completion warning, send prompt 1 in **Front Page** and verify fresh text and **Done** on its computer row. If the single-server completion probe fails, let the model load and rerun preflight with both phones idle. If verification still fails, follow the Rehearsal recording guidance. | If cued: “Here’s the completed comparison from rehearsal.” |
| AC, sleep, lid | Confirm AC and the approved `disablesleep` setting. Keep the lid open. | “I’ll keep the Mac open for this run.” |
| Disk, memory, temp servers | Check free space, available memory and owners of flagged server ports. The scan covers recognizable listeners visible to the login user. Mark a verified unrelated listener with `--allow-port`. If resources stay constrained, follow the Rehearsal recording guidance. | If cued: “I’ll show the rehearsal recording so you can see the full run.” |
| Wi-Fi / Bluetooth | No radio setup is needed for the USB link. Diagnose GitHub or time reachability separately if flagged. | “The phone-to-Mac link runs over USB.” |

## Recorded Flip6 main verification

Galaxy Z Flip6 main passed 10/10 in each of two rehearsals on 67d8855. For a one-phone presentation, verify the Flip6 APK against the trusted receipt and require fresh text and **Done** on all four rows.

On 4 December 2026, the 30-minute Flip6 main soak on build 67d8855 passed 15/15 raw asks with zero lost acknowledgements. Both computer rows reached Done in 4.39–13.40 s on raw passes (median 7.78 s). The run recorded zero new crash or app not responding (ANR) lines and 0.00 MiB swap growth. The build remained installed after the run.

The unsent-Send notice was visible with the composer closed in **Dark (default)** and Light at 1.0× and 1.5×. It cleared on edit or a new Send. In a recorded Flip6 main trial before 4 December 2026, TalkBack spoke the unsent-Send notice once while the composer was closed.

On candidate 7ada976, one soak ask timed out. The draft stayed in place. The cause is unknown.

On 4 December 2026, the Galaxy Z Flip6 main screen was tested on build 67d8855. The phone rows used NVIDIA AceInstruct 1.5B and Nemotron Mini 4B. The computer rows used NVIDIA Nemotron 3.5 Bolt and NVIDIA Llama 3.1 Nemotron Nano 4B. With airplane mode on, 3/3 asks reached Done on all four rows over USB-C. At each recorded check, Wi-Fi was off, the mobile network was disconnected, and Bluetooth was on. After airplane mode was turned off, the test reconnected to the companion and confirmed that Wi-Fi had returned. One more ask then reached Done on all four rows. On the third attempt, with TalkBack on, all nine checked labels were present and all four Done states were exposed to the screen reader. The run did not verify automatic spoken Done announcements or the unsent-Send notice under TalkBack. On the second attempt, on USB power, 10/10 asks reached Done on all four rows. The battery read 100% in every sample and its highest sampled temperature was 34.4 °C. No sample showed thermal throttling. Power draw was not measured.

On 67d8855, Fold qualification, Notes on the Fold, cable unplug/replug, the Flip6 cover handshake, two physical phones at once, and wireless operation remain unverified.

## If a question stays in the box after Send

On build 67d8855, one of 15 Sends was unconfirmed in the 3 December 2026 soak, and tapping **Send** again recovered it. The 4 December 2026 soak had none in 15. In the 4 December 2026 prompt rehearsals on the same build, 2 of 55 first Sends on the Flip6 showed the notice, and one more tap on **Send** worked each time.

Follow **Question stays in the box** under Recovery and live cautions.

## Live flow

Present on the Flip6 main screen and keep USB-C connected. The mirror uses the same cable: if the cable comes out, the mirror window closes too. Use the Fold only in step 6. Tap **Ask the models…**, type the prompt and tap **Send**. Skip any step that did not pass rehearsal on the demo build.

Use [Prompts to ask](demo-day-sheet.md#prompts-to-ask) in the presenter sheet. On 4 December 2026, on build 67d8855, every model on both phones answered all three prompts correctly (prompts 1 and 2 in two rounds, prompt 3 in three). On the same day and build, the Stop step was rehearsed six times with **Stop** five seconds after **Send**: Bolt had finished every time, AceInstruct stopped mid-answer with 22 to 53 words kept, Nemotron Mini stopped before its first word, and Nemotron Nano 4B ended as **Done** in three of the six runs. Retry after **Stop** was rehearsed on the Flip6: the stopped Nemotron Mini row reached **Done** in about 30 seconds (55 words), and the stopped AceInstruct row restarted at once and reached **Done** in about 60 seconds (243 and 266 words). The other three rows did not change and the question box stayed empty. On the Fold, Retry after **Stop** is not verified. In those rehearsals the two computer rows (Nemotron Nano 4B and Bolt, answered by the Mac) showed **Done** first, in under 2 seconds, and the slowest row was Nemotron Mini 4B on the phone. Point out the gap while the phone rows are still writing. **Confirm:** Check the times again on the demo build. Until then, treat them as estimates.

**Confirm:** Steps 1 to 5 were rehearsed on build 67d8855, step 5 on the Flip6 only. Rehearse them once on the demo build.

**One-minute rule:** in steps 1 to 3, if a row is still **Working** one minute after **Send**, say that the phone is the slower side, tap **Stop** if it is enabled, and go to the next step.

1. Send prompt 1. Wait for **Done** on all four rows (Flip6: about 20 seconds. Fold: about 10 seconds).
2. If prompt 2 was not staged, go to step 3. Tap **Ask the models…**, touch and hold the empty question box and tap **Paste**. If **Paste** does not appear or the box does not hold all of prompt 2 ([Prompts to ask](demo-day-sheet.md#prompts-to-ask)), clear the box and go to step 3. Otherwise tap **Send** and wait for **Done** on all four rows (Flip6: about 35 seconds. Fold: about 20 seconds).
3. Send prompt 3. Wait for **Done** on all four rows (Flip6: about 20 seconds. Fold: about 10 seconds).
4. Send the Stop question from the presenter sheet. Count to five, then tap the page-level **Stop** to try to cancel running answers. In all six rehearsals Bolt had finished. Nemotron Nano 4B had finished in three. Point at both phone rows and describe what you see. In rehearsal AceInstruct kept its partial answer and Nemotron Mini stopped before its first word. If the app says “Could not stop every answer. Try Stop again.”, tap **Stop** once more when it is enabled. If answers keep running after that, let them finish and skip step 5. The phone rows need 70 to 125 seconds to finish this question, so use it only for **Stop**.
5. On the Flip6, tap **↻ Retry** on the stopped Nemotron Mini row. If **↻ Retry** is not enabled there, skip this step. Only that row restarts. The other three rows do not change. It shows **Done** in about 30 seconds: describe the restart while it writes.
6. **Confirm:** Skip unless the Fold passed readiness and both two-phone setup and folding passed rehearsal on the demo build. Send prompt 1 on the Fold, then fold and unfold at the rehearsed moment. Say if **Front Page** returns with the same headline. Otherwise set the Fold aside and continue on the Flip6.
7. **Confirm:** Skip this step unless Notes on the Flip6 passed rehearsal on the demo build. Open the scratch note in **Notes**, or skip if it’s missing. Tap **Rewrite** at the bottom of the note. In **Rewrite note**, choose **Tidy prose**. Tap **Discard** to keep the original, or tap **Accept**, tap **Save**, and reopen the saved note. If a control or preview is missing, press Back and end the live flow.

## Recovery and live cautions

- **Question stays in the box.** When “Send wasn’t confirmed. Your question is kept.” appears and the question is still in the box, tap **Send** once more. Say “I’ll send that question again.” Keep the question as written. If the notice appears again, follow the Rehearsal recording guidance. Leave **Stop** alone.
- **Cable gets bumped.** Reseat the USB-C cable. **Confirm:** If a computer row was answering and recovery passed rehearsal on the demo build, allow up to 30 seconds for new text, then use the row’s retry control once if it is enabled. If nothing was answering, send the next prompt. If recovery was unchecked, failed rehearsal, or a computer row still does not answer, follow the Rehearsal recording guidance.
- **A phone’s mirror window closes.** **Confirm:** Plug that phone’s cable back in and start its mirror again as in the T−2 action. The window does not come back by itself.
- **Model row gets stuck.** Follow the one-minute rule. If the app says “Could not stop every answer. Try Stop again.”, tap **Stop** once more when it is enabled. If the stuck row is a phone row on the Flip6 and shows **Stopped** with **↻ Retry** enabled, you can tap it: that was rehearsed on build 67d8855 on the Flip6 only. Otherwise continue with the rows that answered.
- **A call arrives on the Fold.** **Confirm:** If volume-down followed by Back passed rehearsal on the demo build, use that sequence once. Set the Fold aside if unchecked, failed in rehearsal, or the call stays visible. Continue on the Flip6 with the next step.
- Do not close the Flip6 during the presentation. If it closes, reopen it flat. Continue only if **Front Page** and the expected rows are visible on the main screen. Otherwise follow the Rehearsal recording guidance.
- Do not tap the OPOS GPU Link title during the presentation: the title is a menu. If the list (Model Selection, History, Settings, Quit) appears, press Back. Never tap Quit.

## Restore the saved model configuration

Have the deployment owner restore the saved LaunchAgent and any separately supervised model it uses. Confirm the loaded model files and check the health of each listener. Use `--second-model` when the restored companion owns both model listeners. Verify fresh answer text and **Done** in each restored row.

Only the deployment owner restores the saved model configuration, after the session. On 4 December 2026, `nvonly-rollback.sh` and `nvlanes-rollback.sh` passed syntax checks. Their saved configurations were valid and their model files were present. Neither ran. The legacy MLX script `rollback-primary.sh` has an unverified backup target. Leave it unused until the deployment owner verifies the target. All three scripts are kept outside this repository.

## Rollback

- If an answer is still in progress and **Stop** is available, tap it. Tap **Discard** if the Rewrite preview is still open. Return from **Notes** to **Front Page**, tap **Ask the models…** and clear the question box. Restore the original USB cable routing and fold posture.
- Restore any operator-adjusted display, Focus, or power settings after the session.
- Follow the Rehearsal recording guidance for any comparison you cannot show. Keep the preflight table for follow-up.
- If a deployment rollback is needed, hand off the signed APKs and companion LaunchAgent backup to the deployment owner. After the session, the deployment owner tries **e3c160e** first, then **1596fbf**. Of those two builds, the [Compatibility page](../site/compatibility.html#results) lists results for 1596fbf. Schedule the restore separately from preflight and retain app data and logs.
