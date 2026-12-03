Historical wiring plan. Bus is wired in the app.

# Bus layout wiring for phase B

The Bus building blocks live in `android/app/src/main/java/os/opos/launcher/BusSpineModel.java`, `BusSpineLayout.java`, `FrameStatePolicy.java`, `FrameStateDrawable.java`, `LayoutChoice.java`, `LayoutPreference.java`, and `InfoDisplayLayoutRow.java`. This phase does not wire them into the app.

## MainActivity

In `onCreate`, alongside `uiSettings`, create `LayoutPreference layoutPreference = new LayoutPreference(getPreferences(MODE_PRIVATE))`. Its `get()` method returns `FRONT_PAGE` when unset or invalid.

In `setupFrontPageChrome()` (`MainActivity.java`, currently around line 1812), keep constructing `frontScoreboard` for `FRONT_PAGE`. For `BUS`, construct the spine from current lane snapshot data with `BusSpineModel.full(macStop, phoneName, phoneStops, connected, pairingCode, pairing, selectedCable)`, then create `BusSpineLayout`. Translate lane state to `FrameStatePolicy.State`; preserve phone queue order. The stop listener receives the selected `BusSpineModel.Stop` and should open the full-height answer inspector. In `arrangeArticles()` (currently around line 2984), add either `frontScoreboard` or `BusSpineLayout` to `answers` at the existing scoreboard insertion point.

Call `updateFrame(stopIndex, frame)` when lane state changes and from a UI frame callback while an answering stop is active. Compute elapsed active time modulo `FrameStatePolicy.SPIN_PERIOD_MS`; this gives one linear turn every 2.4 seconds. On cable pull, capture the current Mac frame phase and pass it as `frozenMacPhaseDegrees`, set `cablePaused`, and leave the stop data unchanged. On replug, resume active elapsed time with the paused interval excluded.

For pairing, pass the server's actual code through `pairingCode`; `BusSpineModel.full` formats six digits as `NNN NNN`. Connected cable frames are neutral white; a pulled cable is dashed and labeled `Paused`.

## InfoPageBuilder

In `InfoPageBuilder.build(...)`, add `InfoDisplayLayoutRow.build(context, selected, ink, paper, typography.bodySp(), listener)` to the Display group. `selected` comes from `layoutPreference.get()`. In the listener, call `layoutPreference.set(choice)` and rebuild the main content so the saved layout takes effect. The two option labels are `LayoutChoice.FRONT_PAGE.label` and `LayoutChoice.BUS.label`. The segmented options already provide a 48dp minimum touch height and selected-state accessibility descriptions.

The current Info display controls are attached under the Theme row from `MainActivity.showInfo(boolean)` after `InfoPageBuilder.build(...)`; place the new row in `InfoPageBuilder` before that existing controls block so Display contains both choices and the existing controls.

## Cover

When `coverMode` is true and Bus is selected, use `BusSpineModel.cover(...)` with the active phone first in `phones`, the available cover height, and the current font scale. It returns the Mac, cable, active phone, then `+N` when another row fits. `coverRowHeightDp(fontScale)` determines the one-line stop height; `minimumCoverHeightDp(fontScale)` is the minimum height for Mac, cable, and one phone. Build the rows with `BusSpineLayout(..., cover=true, ...)`, passing `typography.bodySp()` and `typography.labelSp()` for the full and compact sizes, and place it at the same `answers` insertion point as the full-screen spine. Keep the existing Front Page cover path unchanged.
