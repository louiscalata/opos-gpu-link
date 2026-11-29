# Surface Duo manual test matrix

This matrix is for the Surface Duo build of OPOS GPU Link.

Status in the Result column is "not run" for every row.

## Test matrix

| id | posture or action | what to do | expected result | Result |
|---|---|---|---|---|
| DUO-001 | Single left screen | Open the app on the left screen only. | The app renders on the left screen. No content is cut off by the hinge area. | not run |
| DUO-002 | Single right screen | Open the app on the right screen only. | The app renders on the right screen. No content is cut off by the hinge area. | not run |
| DUO-003 | Spanned with vertical hinge, book posture | Span the app across both screens in book posture. | The app uses both screens. The hinge area stays clear of content that should not cross it. | not run |
| DUO-004 | Stacked with horizontal hinge, tabletop posture | Try to use the app in tabletop posture. | The app does not show a broken layout. If this posture is not supported yet, it should fail in a clear way. | not run |
| DUO-005 | Rotate while spanned | Span the app, then rotate the device between book and tabletop orientations. | The app stays usable during rotation. The current state is kept. | not run |
| DUO-006 | Span and unspan while an answer is streaming | Start an answer that streams text. Span the app, then unspan it while text is still arriving. | No restart happens. No text is lost. The scroll position is kept. | not run |
| DUO-007 | Right pane shows heat | Open the main screen that shows heat data. Put the content that belongs on the right pane on the right screen while spanned. | The right pane shows heat as expected. The content is placed on the right screen. | not run |
| DUO-008 | Status line and each lane with its working line | Show the screen that lists lanes and working lines. | The status line is visible. Each lane shows its working line. | not run |
| DUO-009 | Dialog opened while spanned stays on the left screen | Span the app and open a dialog from the left-side content. | The dialog stays on the left screen. It does not straddle the hinge. | not run |
| DUO-010 | Keyboard open while spanned | Span the app and open the on-screen keyboard. | The layout remains usable. The keyboard does not break the split-screen layout. | not run |
| DUO-011 | Dark theme | Switch the app to dark theme. | Text, controls, and panes remain readable. Colors follow the dark theme. | not run |
| DUO-012 | Light theme | Switch the app to light theme. | Text, controls, and panes remain readable. Colors follow the light theme. | not run |
| DUO-013 | TalkBack focus order | Turn on TalkBack and move through the app. | Focus order is logical. Focus does not jump across the hinge in a confusing way. | not run |
| DUO-014 | Large font size | Set a large font size in system settings and reopen the app. | Text wraps or scrolls as needed. No important content is hidden or clipped. | not run |
| DUO-015 | Unplug and replug the cable while spanned | Span the app, then unplug and replug the cable used by the app. | The app handles the disconnect and reconnect without a crash. The layout remains usable. | not run |
| DUO-016 | App launch directly in spanned mode | Launch the app while the device is already spanned. | The app opens in the correct spanned layout. No extra manual resize is needed. | not run |
| DUO-017 | Flip cover layout unchanged | Check the Flip cover layout after Surface Duo changes. | The Flip cover layout is unchanged. | not run |
| DUO-018 | Phone layout unchanged | Check the phone layout after Surface Duo changes. | The phone layout is unchanged. | not run |

## How to record a result

Use one of these values in the Result column:

- `pass`
- `fail`
- `blocked`
- `not run`

Add a short note after the value if needed. Keep the note brief. Use the same test id in any issue or bug report.

## Known gaps

- Dialogs outside the common helpers can still straddle the hinge.
- The stacked layout is not built yet.
- There are no screenshots yet.
