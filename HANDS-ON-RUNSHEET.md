# Hands-on runsheet

Galaxy Z Flip6 or Galaxy Z Fold 8, USB-C data cable, Apple-silicon MacBook, desktop companion. Complete these checks in one sitting. Start the phone service and companion using the [quick start](README.md#quick-start). Keep the companion running through cable pulls.

Use the [live link checklist](docs/LIVE-LINK-CHECKLIST.md) to check model and connection status.

In a second Mac terminal, set `ADB` to the exact adb executable the companion uses, for example `ADB=/absolute/path/to/adb`. Use `ADB=$(command -v adb)` only if it finds that same executable. Check with `"$ADB" version`. Run `"$ADB" devices -l` and confirm one authorized phone. A mismatched adb can restart the server. Repeat this setup on a second computer. Leave the ADB server and app data alone.

Write local clock times. Mark each row **PASS**, **FAIL**, or **NOT_RUN** only after observing it. Add a short reason for a failure or an unavailable lane. The stand-alone phone service does not provide the `m1`–`m4` pool. Those checks need the full OPOS phone app with ready local models.

## Two phones and two computer models

Use the [two-phone setup](docs/TWO-PHONE-DEMO.md) and confirm both authorized USB serials with the companion's adb. Keep the companion and both model listeners running between phones.

1. On each phone, turn on both computer models and both phone models in **Models**. Ask one question and record the result for each model after it shows Done with answer text.
2. Ask a second question on the phone you use for the Stop check. Tap **Stop** while the second computer model is active. Retry that row and verify that the other completed computer answer keeps its text.
3. With both phones answering, disconnect one phone mid-answer. Confirm the other phone continues and the disconnected phone keeps its visible prefix. Replug and verify the paused answer continues from that prefix.

| Phone | First phone model | Second phone model | Lead computer model | Extra computer model |
| --- | --- | --- | --- | --- |
| First USB serial | ____ | ____ | ____ | ____ |
| Second USB serial | ____ | ____ | ____ | ____ |

## 1. Flip screens and new-computer prompt

**Goal:** Check the inner Front Page, Info, and Settings; the closed cover Front Page; and a new-computer pairing prompt on the cover.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; app and companion running. A new-computer prompt needs a computer this phone has not paired with. If none is available, mark that row NOT_RUN. Do not remove a saved pairing to create a prompt.

**Steps:**

1. On the inner screen, inspect the Front Page and scroll through the cards. At 1.5× font size, open **Info** and check that About fits. With TalkBack, check that the USB-C requirement is read once and focus moves to Phone model. Save an Info screenshot. Close Info, then open **Settings** and inspect its rows.
2. Fold closed and wake the cover. Inspect the Front Page, its cards, and controls. Repeat the Info fit, TalkBack, and screenshot checks on the cover. Unfold.
3. If available, connect a genuinely unpaired computer with authorized ADB while the phone is unfolded. Start its companion from the quick start. USB debugging approval is separate from GPU Link pairing. Trigger the GPU Link pairing request while unfolded. Take the section 8 inner shot from this computer. Fold closed while the prompt is live. Check that the title, computer name, code, **Allow**, and **Not now** fit. Take the section 8 cover shot. Compare codes before any **Allow** tap. If this was a second computer, tap **Not now** and return to the test MacBook. If this was the first pairing for the test MacBook, tap **Allow** only after the codes match.

**PASS:** Text and controls are readable, reachable, and not clipped. About fits on both displays at 1.5× font size. TalkBack reads the USB-C requirement once, then moves to Phone model. Info and Settings open and close. The new-computer prompt fits on the cover and matches the companion's code.

| Check | Time | Result | Note |
| --- | --- | --- | --- |
| Inner Front Page | ____ | ____ | ____ |
| Inner Info | ____ | ____ | screenshot: ____ |
| Cover Info | ____ | ____ | screenshot: ____ |
| Settings | ____ | ____ | ____ |
| Closed cover Front Page | ____ | ____ | ____ |
| New-computer cover prompt | ____ | ____ | ____ |

## 2. Live Stop re-check

**Goal:** Confirm Stop ends a streaming MacBook answer and a waiting phone pool answer.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; MacBook lane ready. For the pool trial, a phone pool card must visibly enter a waiting state. Use separate asks because Stop acts on all open lanes.

**Steps:**

1. Ask a prompt long enough to show live MacBook text. While text arrives, tap **Stop**. Watch the card until it settles.
2. Start a new ask with the phone pool ready. While a pool card is still waiting, tap **Stop**. Watch for any late start.

**PASS:** The MacBook stream stops without more text arriving. The waiting pool card never starts after Stop. Neither card stays stuck running.

| Check | Time of Stop | Result | Last observed state |
| --- | --- | --- | --- |
| MacBook mid-stream | ____ | ____ | ____ |
| Phone pool waiting | ____ | ____ | ____ |

## 3. Ask during pause; pull and replug mid-answer

**Goal:** Check an ask while the cable is out, then recovery of a partly shown MacBook answer.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; companion running. Keep its MacBook terminal open during both pulls.

**Steps:**

1. With no answer running, pull the cable. Wait for the computer lane to show paused or unavailable. Ask on the phone. Note whether the ask is accepted and any ready phone lane continues. Replug and wait for the computer lane to recover.
2. With the cable connected, start a new ask. Once MacBook text appears, write down its last visible complete word. Pull the cable physically. Wait for the pause state and confirm the shown prefix stays on screen.
3. Replug without restarting the companion. Compare the resumed answer with that saved prefix.

**PASS:** The phone accepts the ask during the pause. The computer lane recovers after replug. The phone keeps the saved prefix. New text continues after the saved prefix if the companion and paused turn are still available. Record any duplicate or gap.

| Check | Pull / replug / resume times | Result | Last word / note |
| --- | --- | --- | --- |
| Ask while cable out | ____ / ____ / ____ | ____ | ____ |
| Pull mid-answer | ____ / ____ / ____ | ____ | ____ |

## 4. Forget tap-through without forgetting

**Goal:** Check both Info confirmation dialogs while keeping the saved computer.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; saved MacBook pairing visible in Info; no answer running.

**Steps:**

1. Open **Info** and note the displayed computer name and connection state.
2. Tap **Forget this MacBook** (or the matching Forget button). On the first dialog, tap **Continue**.
3. Inspect the second dialog. Tap **Not now**. Do not tap **Forget MacBook**. Recheck the name and connection state in Info.

**PASS:** The second confirmation appears, **Not now** exits it, and the same saved MacBook remains connected.

| Check | Time | Result | Computer state after exit |
| --- | --- | --- | --- |
| Two-dialog tap-through | ____ | ____ | ____ |

## 5. Timed 1 GB idle cable copy

**Goal:** Time a standard ADB push and pull of one generated 1,000,000,000-byte file.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; no answer running; one authorized phone in `"$ADB" devices -l`. Have room for the file on the phone and two copies on the MacBook. Use a second terminal.

**Steps:** Run each command in the same terminal. Check each result before the next. The `real` values are elapsed transfer times. If a transfer fails, record FAIL and still clean up the named test files.

```sh
COPY_DIR=$(mktemp -d)
dd if=/dev/urandom of="$COPY_DIR/opos-copy-1gb.bin" bs=1000000 count=1000
wc -c < "$COPY_DIR/opos-copy-1gb.bin"
/usr/bin/time -p "$ADB" push "$COPY_DIR/opos-copy-1gb.bin" /sdcard/Download/opos-copy-1gb.bin
/usr/bin/time -p "$ADB" pull /sdcard/Download/opos-copy-1gb.bin "$COPY_DIR/opos-copy-returned.bin"
cmp "$COPY_DIR/opos-copy-1gb.bin" "$COPY_DIR/opos-copy-returned.bin" && echo MATCH
"$ADB" shell rm -f /sdcard/Download/opos-copy-1gb.bin
rm -f "$COPY_DIR/opos-copy-1gb.bin" "$COPY_DIR/opos-copy-returned.bin"
rmdir "$COPY_DIR"
```

**PASS:** `wc -c` prints 1000000000, both transfers complete, the comparison prints MATCH, and the test files are removed. Record measured times; there is no preset speed target.

| Check | Clock time | Result | `real` seconds / note |
| --- | --- | --- | --- |
| Push | ____ | ____ | ____ |
| Pull | ____ | ____ | ____ |
| Compare and cleanup | ____ | ____ | ____ |

## 6. Thirty-minute live soak

**Goal:** Run repeated live asks for 30 minutes while watching phone thermal status.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; companion and intended phone lanes ready. Start idle. The [pacing note](tools/README.md) describes a simulator, not a completed live soak.

**Steps:**

1. Run `"$ADB" shell dumpsys thermalservice` and read **Thermal Status**. Android's scale is 0 none, 1 light, 2 moderate, 3 severe, 4 critical, 5 emergency, and 6 shutdown. Start a 30-minute timer.
2. Ask a short question and wait for all selected cards to finish. This runsheet's chosen profile uses a 30-second gap before the next ask. After every second completed ask, use a 120-second cool-down instead. Check thermal status before each ask and during gaps with the same read-only command. Note any status of 3.
3. If Thermal Status reaches **4 or higher**, tap **Stop**, end the soak, and record the time and status. Otherwise continue until 30 minutes. Note completed asks, card failures, and any restart.

**PASS:** The full 30 minutes finish with the intended lanes responding, no stuck cards or forced restarts, and every observed Thermal Status below 4. An early thermal stop is recorded, not a pass.

| Check | Time | Result | Thermal Status / asks / note |
| --- | --- | --- | --- |
| Start | ____ | ____ | ____ |
| Ask #____ (copy row as needed) | ____ | ____ | ____ |
| End or thermal stop | ____ | ____ | ____ |

## 7. Inner and cover screen checks and recordings

**Goal:** Check answer streaming, Stop, Info, Settings, and the cover screen on two runs, then record the inner and cover screens.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected; companion and intended lanes ready. Keep a separate ADB terminal open. Let the phone cool before each run.

**Steps:**

1. On the Front Page, ask a question and check that the selected cards stream text. Tap **Stop**, open Info and Settings, then fold the phone and check the cover screen. Record any stall.
2. Return to idle and repeat the sequence once.
3. Repeat the inner screen checks while recording. `screenrecord` records one display. Each file is limited to three minutes. Start the second clip as soon as the first command ends. Pull both files to the MacBook and play them. Finish the inner recording before folding. Record a separate cover clip with `--display-id <cover_id>`, or film the fold externally.

```sh
"$ADB" shell screenrecord --time-limit 180 /sdcard/Download/opos-screen-1.mp4
"$ADB" shell screenrecord --time-limit 180 /sdcard/Download/opos-screen-2.mp4
"$ADB" pull /sdcard/Download/opos-screen-1.mp4 .
"$ADB" pull /sdcard/Download/opos-screen-2.mp4 .
```

For a cover clip, fold closed and use the cover ID from section 8. If `screenrecord` refuses `--display-id` or the clip shows the inner screen, film the fold externally instead. Replace `<cover_id>` before running these commands. List display IDs as in section 8 if needed.

```sh
"$ADB" shell screenrecord --display-id <cover_id> --time-limit 180 /sdcard/Download/opos-screen-cover.mp4
"$ADB" pull /sdcard/Download/opos-screen-cover.mp4 .
```

After playback, delete only the named phone files you made. If you made a cover clip, delete that phone file too.

```sh
"$ADB" shell rm -f /sdcard/Download/opos-screen-1.mp4 /sdcard/Download/opos-screen-2.mp4
"$ADB" shell rm -f /sdcard/Download/opos-screen-cover.mp4
```

**PASS:** Both runs complete, with no stall, dropped lane, or crash. Both inner clips play, and the separate cover clip or external film shows the fold. Note any gap between clips.

| Check | Start / end times | Result | File / note |
| --- | --- | --- | --- |
| Run 1 | ____ / ____ | ____ | ____ |
| Run 2 | ____ / ____ | ____ | ____ |
| Screen recordings | ____ / ____ | ____ | ____ |

## 8. Pairing-dialog screenshots

**Goal:** Keep legible inner and cover screenshots of a real new-computer pairing dialog.

**Preconditions:** Phone unfolded, unlocked, cool; cable connected to a genuinely unpaired computer with authorized ADB; its companion running. Set `ADB` to the executable used by this companion. If the prompt appeared in section 1, take these shots then, before it expires, and inspect them here. Otherwise use a new prompt only if one is available.

**Steps:**

1. Run `"$ADB" shell dumpsys SurfaceFlinger --display-id` to list display IDs without changing the phone. Identify the inner and cover IDs. The Galaxy Z Flip 6 cover is a separate display. Replace `<inner_id>` and `<cover_id>` below with those IDs. If the cover ID is absent while unfolded, list IDs again after folding. `screencap -d` takes these SurfaceFlinger IDs, not the small logical IDs from `dumpsys display`. If the command lists nothing, mark the cover shot NOT_RUN rather than guessing an ID.
2. With the pairing dialog open on the inner screen, run `"$ADB" exec-out screencap -d <inner_id> -p > pairing-inner.png` in this computer's ADB terminal.
3. Fold closed while the prompt is live. Check the cover fit. Run `"$ADB" exec-out screencap -d <cover_id> -p > pairing-cover.png`.
4. Open both PNGs. Check that each shows the intended display, computer name, code, **Allow**, and **Not now** without clipping. Record filenames and times. If a prompt is unavailable, mark the missing shot NOT_RUN.

**PASS:** Both saved PNGs open and clearly show the real pairing dialog on the intended display.

| Check | Time | Result | Filename / note |
| --- | --- | --- | --- |
| Inner prompt | ____ | ____ | ____ |
| Cover prompt | ____ | ____ | ____ |

## 9. Notes and Notes Rewrite

**Goal:** Check legacy Notes migration, notebook editing and ordering, Rewrite preview actions, both Notes layouts, and Ask/Stop behavior with Notes closed.

**Preconditions:** Phone unlocked with a version that contains earlier single-text Notes available for the migration check; app installed with its phone-local model server ready for Rewrite; no answer running. Use a uniquely worded note so its content and order are easy to identify.

**Steps:**

1. Before first launch of the updated app, record the earlier Notes text. Launch the app and open Notes. Confirm the text appears as a note in the default notebook, exactly as saved. If the legacy value exceeds the notebook limit, confirm it remains available in the legacy editor and is not truncated.
2. Create two notes with distinct text, one after the other. Confirm the newest appears first in the list. Open the older note, edit it, close and reopen it, then restart the app and confirm the edited text persists.
3. Open a note with enough text for a visible change. Run Notes Rewrite with either mode and shape. In the preview, tap **Discard** and confirm the editor and saved note retain the original. Run Rewrite again, review the preview, tap **Accept**, then **Save**. Reopen the note and confirm that the note and its list row show the accepted text.
4. Check the Notes cover layout at font scales 0.8 and 1.5, then the inner layout at 0.8 and 1.5. At each setting, open Notes and inspect the cover controls or inner vertical controls, notebook list, timeline and editor. Confirm controls and text fit, remain usable, and can be reached with TalkBack. Close Notes after each pass.
5. With Notes closed, send an Ask and confirm it streams normally. Start another Ask and tap **Stop** during its active response; confirm streaming ends and no late answer appears.

**PASS:** Migration preserves the earlier text; new notes list newest first; edits persist across reopening and restart; Discard leaves the original intact; Save persists the accepted rewrite; all four layout and font combinations remain readable and operable; Ask and Stop behave normally with Notes closed.

| Check | Time | Result | Note |
| --- | --- | --- | --- |
| Legacy text migration to default notebook | ____ | ____ | ____ |
| New note and newest-first list | ____ | ____ | ____ |
| Open, edit, reopen and restart persistence | ____ | ____ | ____ |
| Rewrite Discard preserves original | ____ | ____ | ____ |
| Accepted rewrite persists after Save | ____ | ____ | ____ |
| Cover Notes at 0.8 font scale | ____ | ____ | ____ |
| Cover Notes at 1.5 font scale | ____ | ____ | ____ |
| Inner Notes at 0.8 font scale | ____ | ____ | ____ |
| Inner Notes at 1.5 font scale | ____ | ____ | ____ |
| Ask and Stop with Notes closed | ____ | ____ | ____ |
