# Surface Duo manual test matrix

Manual checks for the Surface Duo span layout in OPOS GPU Link. Each row describes what the span code does (`SpanPolicy`, `HingeProbe`, `SpanLayoutController`, `SpanStatsView`), so a tester can mark it pass or fail by looking at the device and the `OposSpan` log.

This file is the template. Its Result column stays `not run`. For each run, copy the run record and the table into a new issue or run file and fill in the copy.

The Galaxy Z Flip 6 inner and cover screens are not covered here. After any change to the span code, run [HANDS-ON-RUNSHEET.md section 1](../HANDS-ON-RUNSHEET.md#1-flip-screens-and-new-computer-prompt) on a Flip as the reference for the phone layouts.

## Prerequisites

- A Surface Duo or Surface Duo 2 on Android 11 (API 30) or later. `HingeProbe` returns no hinge below API 30, so a Duo on Android 10 never spans and every spanned row fails for that reason alone. Check with `adb shell getprop ro.build.version.sdk`.
- A USB-C data cable from the Duo to the computer, with the phone service and companion running as in the [quick start](../README.md#quick-start).
- In a second terminal, `adb logcat -s OposSpan`. `HingeProbe` logs one line each time its result changes:
  - `none`: no usable vertical hinge. The page fills the window and there is no right pane.
  - `primary window WxH hinge L,T,R,B`: the hinge came from the Microsoft display mask.
  - `table window WxH hinge L,T,R,B`: the hinge came from the built-in fallback table (`DuoHingeTable`).

The fallback table only knows these spanned sizes:

| Model (`ro.product.model`) | Window | Hinge (left, top, right, bottom) |
|---|---|---|
| Surface Duo | 2784×1800 | 1350, 0, 1434, 1800 |
| Surface Duo 2 | 2754×1892 | 1344, 0, 1410, 1892 |

## What spanned looks like

When the window spans both screens with a vertical hinge, and both sides are at least 320 dp wide (`SpanPolicy.MIN_PANE_DP`):

- The page is limited to the left screen. Its right edge is the left edge of the hinge.
- Nothing is drawn in the hinge.
- The right screen shows the **Live stats** pane, a scrolling column that contains, from top to bottom:
  - the kicker `Live stats`;
  - the heat line, which matches the heat meter on the page and is hidden when heat is unknown;
  - the link line, which shows the page's main status text with line breaks turned into spaces and is hidden when that text is empty;
  - one block per lane, in page order: the lane name, the lane state, and a working line.
- The working line shows only while the lane state is exactly `Streaming…` or `Thinking…`. It looks like `● ▃ Working… · 312 words`, with a pulsing green dot and a moving bar. With reduced motion it looks like `● Working… · 312 words`, with a steady dot and no bar.

The page keeps the layout family it has on one screen, because `SpanPolicy.contentWidthDp` reports the left screen's width. Spanning and unspanning only change the page's right margin and add or remove the pane, so the activity is not recreated.

## Run record

Fill in one record per device and build:

| Field | Value |
|---|---|
| Tester | |
| Device model (Surface Duo or Surface Duo 2) | |
| OS build (`adb shell getprop ro.build.display.id`) | |
| Android API (`adb shell getprop ro.build.version.sdk`) | |
| App commit (`git rev-parse --short HEAD`) | |
| Display size and font size settings | |

For every row marked spanned, paste the `OposSpan` line into the row's note.

## Test matrix

| id | posture or action | what to do | expected result | Result |
|---|---|---|---|---|
| DUO-001 | Single left screen, portrait | Open the app on the left screen only. | `OposSpan` logs `none`. The page fills the screen. There is no Live stats pane. | not run |
| DUO-002 | Single right screen, portrait | Move the app to the right screen only. | `OposSpan` logs `none`. The page fills the screen. There is no Live stats pane. | not run |
| DUO-003 | Single screen, landscape | On one screen, rotate the device to landscape. | `OposSpan` logs `none`. The page fills the screen. There is no Live stats pane. The composer text is kept. | not run |
| DUO-004 | Span in book posture (vertical hinge) | From one screen, span the app across both screens. | `OposSpan` logs `primary` or `table` with a hinge that runs the full window height. The page ends at the left edge of the hinge. Nothing is drawn in the hinge. The right screen shows the Live stats pane. | not run |
| DUO-005 | Probe path and geometry | After DUO-004, read the `OposSpan` line. | It is `primary` or `table`. If it is `table`, the window and hinge numbers match this model's row in the fallback table. Note which path was used. | not run |
| DUO-006 | Span keeps the left page | On one screen, type text in the composer and scroll partway down the page. Span the app. | The left screen shows the same layout family as on one screen, with the same masthead and card arrangement. The composer text and scroll position are unchanged. Fail if the page reloads or jumps to the top. | not run |
| DUO-007 | Unspan restores the full page | While spanned, move the app back to one screen. | `OposSpan` logs `none`. The Live stats pane is gone. The page fills the full screen width, with no empty strip on the right. | not run |
| DUO-008 | Span and unspan while an answer streams | Start an answer. While text is still arriving, span the app, then unspan it. | The answer keeps streaming. No text already shown is lost. The scroll position is kept. The page does not reload. | not run |
| DUO-009 | Launch while already spanned | Close the app. Launch it from the spanned launcher so it opens across both screens. | It opens with the page on the left screen and the Live stats pane on the right. No manual resize is needed. | not run |
| DUO-010 | Tabletop posture (horizontal hinge) | While spanned, rotate the device so that the hinge is horizontal. | `OposSpan` logs `none`. Horizontal hinges resolve to no span. There is one page across both screens, and it crosses the hinge. There is no Live stats pane. The composer text is kept. Scroll position may reset, because rotation restarts the activity. Fail on a crash, on a Live stats pane, or on a page limited to one screen. | not run |
| DUO-011 | Rotate back to book posture | From DUO-010, rotate back to the book posture. | `OposSpan` logs `primary` or `table`. The page is on the left screen and the Live stats pane is on the right. The composer text is kept. Note any other state that was lost. | not run |
| DUO-012 | Right pane: heat line | While spanned and connected, compare the heat line in the pane with the heat meter on the page. Then check the pane before the computer has reported heat, for example straight after launch. | Once heat is known, the pane's heat line matches the page's heat label and colour. While heat is unknown, the heat line is absent rather than blank or a placeholder. | not run |
| DUO-013 | Right pane: link line | While spanned, compare the pane's link line with the page's main status text. | The link line has the same words as the status text, on one line. When the status text is empty, the link line is absent. | not run |
| DUO-014 | Right pane: lane blocks and working lines | While spanned, ask a question that starts more than one lane. Watch the pane until every lane finishes. | There is one block per lane, in page order, with the lane name and state. A working line shows under a lane only while its state is `Streaming…` or `Thinking…`. Its dot pulses, its bar moves, and its word count rises. The working line disappears as soon as that lane is done, stopped, paused or failed. | not run |
| DUO-015 | Right pane scrolls | While spanned, show enough lanes, or set a large enough font size, that the pane is taller than the screen. Scroll the pane. | The pane scrolls. The last lane block can be scrolled clear of the navigation bar. | not run |
| DUO-016 | Reduced motion | Turn on Settings > Accessibility > Remove animations. Return to the app, span it and start an answer. | The working line reads `● Working… · N words`, with no moving bar and a steady bright dot. | not run |
| DUO-017 | Light and dark theme while spanned | While spanned, open Settings and switch the theme to Light, then to Dark. | Each time, the Live stats pane's background and text colours change along with the page. | not run |
| DUO-018 | Follow-system theme while spanned | While spanned, set the theme to Follow system. Toggle the system dark mode. | The page and the Live stats pane both follow the system setting each time. | not run |
| DUO-019 | TalkBack while spanned | Turn on TalkBack while spanned. Swipe through the Live stats pane. | The pane is announced as `Live stats`. Each lane's name and state are read. The working line is skipped, because the state already says `Streaming…` or `Thinking…`. Every block in the pane can be reached. | not run |
| DUO-020 | Large font and display size while spanned | Set the largest font size, then a larger display size, and return to the spanned app. | Text in the page and in the pane is larger and still readable, and the pane scrolls if needed. The span stays: on both models each side is 1344 px or wider, which is at least 320 dp up to 672 dpi. Paste the `OposSpan` line. | not run |
| DUO-021 | Keyboard while spanned | While spanned, tap the composer to open the on-screen keyboard. Type a few words. | The typed text appears in the composer. The Live stats pane stays on the right screen. Note which screen the keyboard opened on. | not run |
| DUO-022 | Menu while spanned | While spanned, open the page menu. | The menu drops down from the page header on the left screen. It is anchored to the header and not placed for the hinge, so note whether any part crosses the hinge. All entries can be tapped. | not run |
| DUO-023 | Dialogs while spanned | While spanned, open Info, Settings and a confirmation dialog (for example, Clear). | Unknown. They are expected to straddle the hinge: Info and Settings use full-window dialogs, and alerts use default placement. Note where each one lands. Fail if any control is hidden under the hinge or cannot be tapped. | not run |
| DUO-024 | Unplug and replug the cable while spanned | While spanned, unplug the USB-C data cable to the computer. Wait for the status to change, then plug it back in. | No crash. Through the disconnect and the reconnect, the pane's link line shows the same words as the page's main status text. | not run |

## How to record a result

Use one of these values in the Result column of the copy:

- `pass`
- `fail`
- `blocked`
- `not run`

After the value, note what you saw that differed from the expected result, plus the `OposSpan` line for spanned rows. Use the same test id in any issue or bug report.

## Known gaps

- Dialogs are not placed for the hinge. Info, Settings and the full-page views use full-window dialogs. Alerts use default placement. The menu is anchored to the page header.
- Stacked layout for a horizontal hinge (tabletop): not built. It resolves to no span.
- Rotation restarts the activity, because the manifest's `configChanges` does not include `orientation`. Only the composer text is saved.
- Android 10 on a Duo: no span, because the probe needs API 30.
- Device results: none.
- Screenshots: none.
