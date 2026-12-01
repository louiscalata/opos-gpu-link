# Foldable layout policy wiring

These policies are pure Java and deliberately do not read Android services. `MainActivity` supplies the current app window dimensions, density, font scale, fold posture, and model hint.

## Profile and layout selection

At `MainActivity.currentLayoutMode(Configuration)` (around line 883), replace the display-id-only `CoverScreenPolicy.select(...)` decision with `DeviceProfile.identify(config.screenWidthDp, config.screenHeightDp, getResources().getDisplayMetrics().density, posture, Build.MODEL)`, then pass the profile and dimensions to `FormFactorLayoutPolicy.resolve(...)`. Obtain posture from Android's window/folding feature callback where available; map CLOSED, OPENED, other known states, and unavailable state to `DeviceProfile.Posture`. Dimensions plus posture remain authoritative; model is only a tiebreak.

Consume `Result.layout` at `onCreate` layout selection around line 687 and in `onConfigurationChanged` around lines 915–923. Map `COVER_LEDGER` to the Flip cover family, `CANDYBAR_FRONT_PAGE` to the compact single-answer Front Page, and `TWO_PANE` to the master/detail Fold layout. On Fold 8 CLOSED outer dimensions (about 555 × 876 dp), the Front Page policy must retain its ledger at font scale 1.5. On OPENED inner dimensions (1088 × 821 dp), use `ledgerWidthDp` for the left spine and reserve `foldGutterDp` around the crease; the dossier does not establish physical crease coordinates, so the gutter remains a starting layout reserve.

Feed `rowBudget` and `bodyTextSp` into the layout builders where ledger rows and answer text are created. Keep insets in the available-height calculation before calling `resolve`, so cutout, status bar, composer, navigation, and gesture areas do not consume the content budget.

## Fold continuity

At `onConfigurationChanged` around lines 915–919, capture `PostureContinuity` before `recreate()`. Populate it from the current question, lane states and answer text in `snapshot`, the current selected lane from `laneSelection`, composer text, and `capturePageAnchor()`. At `onCreate` restore around lines 720–745, apply that value to the new layout before the first render and restore `scrollAnchor` after measurement. This replaces/organizes the existing `foldSnapshot` plus `foldPosition` path; avoid a parallel snapshot path. Include an active composer draft even when no request is pending.

No protected UI or Notes/Info implementation files are changed by this policy layer.
