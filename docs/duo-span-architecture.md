# Surface Duo two-screen support

When the app window spans both screens of a Microsoft Surface Duo, the page stays on the left screen and a stats view fills the right screen. This page describes how that is built, which parts are host-tested, and what has not been checked on a device. All classes named here are in `android/app/src/main/java/os/opos/launcher/`; their tests are in `android/tests/`.

## Build constraints

The app is plain Java against Android platform APIs. It has no AndroidX or Jetpack dependency, so hinge detection does not use Jetpack WindowManager; `HingeProbe` uses `Activity`, `WindowManager`, `Build`, `PackageManager` and reflection instead.

There are two build definitions:

- `android/scripts/build-debug-apk.sh` compiles every source with `javac -source 17 -target 17` against the `android-37.0` `android.jar`, dexes with `d8`, and links resources with `aapt2 --min-sdk-version 29`. This is the build that [CONTRIBUTING.md](../CONTRIBUTING.md#build-the-apk) documents.
- `android/build.gradle` and `android/app/build.gradle` define an Android Gradle Plugin build (plugin 9.5.1, `compileSdk = 37`, `minSdk = 29`, `targetSdk = 36`). The repository has no Gradle wrapper, and the CI workflow does not run this build.

Both builds set the minimum API level to 29, which is the limit new code has to respect (see [Rules for adding code](#rules-for-adding-code)).

## Hinge detection

`HingeProbe.probe(Activity)` runs these steps in order and stops at the first one that returns:

1. If the activity is null or `Build.VERSION.SDK_INT < 30`, return `SpanGeometry.NONE`. Neither `DisplayMask` nor the fallback table is tried, so on Android 10 (API 29) the app never spans.
2. Read the window bounds from `getWindowManager().getCurrentWindowMetrics().getBounds()`. If the width or height is zero or less, return `NONE`.
3. If `PackageManager.hasSystemFeature("com.microsoft.device.display.displaymask")` is true, load `com.microsoft.device.display.DisplayMask` by reflection and call `fromResourcesRectApproximation(Context)`, then `getBoundingRectsForRotation(int)` with the display rotation. Take the first non-empty rect, move it into window coordinates, and return it if it passes `SpanPolicy.verticalHinge`. If that first rect is not a vertical hinge, the loop stops; later rects are not tried.
4. Otherwise call `DuoHingeTable.geometry(Build.MANUFACTURER, Build.MODEL, windowW, windowH)`. This step runs when the feature is absent, when `DisplayMask` returns no non-empty rect, when the first rect is not a vertical hinge, or when steps 2–3 throw (any `Throwable` is caught).
5. If the table result is not a vertical hinge, return `NONE`.

Each result change is logged under the tag `OposSpan`, either as `none` or as `primary window WxH hinge l,t,r,b` / `table window WxH hinge l,t,r,b`. On a device, `adb logcat -s OposSpan` shows which path ran and the numbers it produced.

### Fallback table

`DuoHingeTable` matches only when the manufacturer is `microsoft` and the model is one of two strings (both compared after trimming and lower-casing), and only at one window size each:

| `Build.MODEL` | Window (px) | Hinge rect left, top, right, bottom (px) |
| --- | --- | --- |
| `surface duo` | 2784 × 1800 | 1350, 0, 1434, 1800 |
| `surface duo 2` | 2754 × 1892 | 1344, 0, 1410, 1892 |

Any other manufacturer, model or window size returns `NONE`, and the app does not span.

## Host-tested classes

These classes have no Android imports. `android/scripts/run-host-tests.sh` compiles them with JDK 17 and runs each `*Test` class in `android/tests/`; the CI workflow runs the same script.

| Class | Role | Test |
| --- | --- | --- |
| `SpanGeometry` | Value object: window size and hinge rect in window coordinates, `NONE`, `of(...)`, `hasHinge()`. | `SpanGeometryTest` |
| `SpanPolicy` | Decides the span mode and the width the page is laid out for. | `SpanPolicyTest`, `SpanLayoutFamilyTest` |
| `SpanPaneMetrics` | Splits a geometry into left pane, gutter and right pane widths. | `SpanPaneMetricsTest` |
| `DuoHingeTable` | Fallback hinge rect for the two table entries above. | `DuoHingeTableTest` |
| `SpanStatsModel` | Immutable snapshot of what the stats view shows. | `SpanStatsModelTest` |
| `SpanPaneAssignment` | Maps UI sections to a pane. Not called by app code. | `SpanPaneAssignmentTest` |

### `SpanPolicy`

`resolve(SpanGeometry, int densityDpi)` returns `NONE` when the density is zero or less or the hinge is not vertical. Otherwise it returns `SIDE_BY_SIDE` when both panes are at least `MIN_PANE_DP = 320` dp wide. The comparison is done in pixels (`hingeLeft * 160 >= 320 * densityDpi`, and the same for `windowW - hingeRight`) so that dp rounding cannot let a pane one pixel under the minimum through. At 400 dpi the minimum is 800 px.

`verticalHinge(g)` is true when the window has a positive size, the hinge rect is non-empty, the hinge runs the full window height (`hingeTop <= 0` and `hingeBottom >= windowH`), and there is room on both sides (`hingeLeft > 0` and `hingeRight < windowW`).

`contentWidthDp(g, densityDpi, windowWidthDp)` returns the left pane width in dp when the mode is `SIDE_BY_SIDE`, and `windowWidthDp` otherwise. [Configuration changes](#configuration-changes-and-recreation) explains why. `pxToDp` rounds to the nearest dp.

### `SpanPaneMetrics`

`from(g)` returns `leftWidthPx = hingeLeft`, `gutterPx = hingeRight - hingeLeft` and `rightWidthPx = windowW - hingeRight`. For a geometry that is not a vertical hinge it returns the full window width as the left pane, with a zero gutter and right pane. App code reads only `rightWidthPx`, in `SpanLayoutController`; `leftWidthDp`, `rightWidthDp` and `gutterDp` are called only from `SpanPaneMetricsTest`.

### `SpanStatsModel`

`SpanStatsModel.of(...)` takes the heat status, the link label, a list of lanes (name, state, word count), the working-indicator tick and the reduced-motion setting. It copies the lane list with `new ArrayList<>(lanes)`. It derives display text and tones through `HeatMeter`, `UiPalette.tone` and `WorkingIndicator`, and `sameAs(other)` lets the view skip a redraw when nothing visible changed.

### `SpanPaneAssignment`

`paneFor(Section, Mode)` puts `STATS`, `HEAT` and `WORKING` on the right pane in `SIDE_BY_SIDE` mode, and everything else, and everything in `NONE` mode, on the left. Nothing in `android/app` calls it. The actual placement is hard-coded in `SpanLayoutController.sync()`: the whole page stays left and one `SpanStatsView` goes right.

## Android-bound classes

`HingeProbe`, `SpanLayoutController`, `SpanStatsView` and `MainActivity` import Android classes. They are on the exclusion list in `run-host-tests.sh` and have no host tests.

### `SpanLayoutController`

`MainActivity.onCreate` creates the controller with the `root` `FrameLayout` and the `screen` view, then calls `sync()`. `sync()` probes the geometry and density and returns early if neither changed. Then:

- In `SIDE_BY_SIDE` mode it sets `screen`'s right margin to `max(0, windowW - hingeLeft)`, which covers the gutter and the right pane. It creates one `SpanStatsView` if none exists and, if the view has no parent, adds it to `root` as a sibling of `screen` with width `SpanPaneMetrics.rightWidthPx`, full height and `Gravity.END`.
- In `NONE` mode it sets the right margin to 0 and removes the stats view if its parent is `root`.
- If a `RuntimeException` is thrown, it resets the stored geometry to `NONE` and the stored density to -1, sets the right margin to 0, removes the stats view and reports not spanned. With the density at -1, `contentWidthDp` returns the window width unchanged.

The controller never moves `screen` into another container and never recreates the activity.

### Stats data path

`SpanStatsView` is a `ScrollView` that shows a "Live stats" heading, a heat line, the USB link line and, for each answer lane, a name line, a state line and a working line that shows only while the lane is working. It pads for system bars on API 30 and later. It holds no app state and only draws the last `SpanStatsModel` it was given.

`MainActivity.applyUi` calls `span.style(typography, palette)` so the view follows theme and type changes, then `refreshSpanStats()`. `refreshSpanStats()` does nothing unless the controller reports spanned. Otherwise it builds one lane per entry in `paneOrder` from that pane's kicker text, state text and word count, adds the heat status, the status line text, the working tick and the reduced-motion setting, and passes the model to `SpanLayoutController.update`, which calls `SpanStatsView.render`. `MainActivity` calls `refreshSpanStats()` from five places.

## Configuration changes and recreation

Spanning avoids an activity restart through three pieces:

1. The manifest declares `android:configChanges="screenSize|smallestScreenSize|screenLayout"` on `MainActivity`, so a size change is delivered to `onConfigurationChanged` instead of restarting the activity.
2. `MainActivity.onConfigurationChanged` calls `span.sync()`, then asks `CoverScreenPolicy.needsRecreate(layoutMode, currentLayoutMode(newConfig))`. If the layout family changed, it calls `recreate()`. Otherwise it calls `arrangeArticles()` and `applyUi()`.
3. `currentLayoutMode` picks the family from `MainActivity.layoutWidthDp`, which returns `span.contentWidthDp(config.screenWidthDp)`. While spanned that is the left pane width, so the family matches the one-screen family.

At 400 dpi the Surface Duo table entry gives a 540 dp left pane and a 1114 dp spanned window. `SpanLayoutFamilyTest` checks that 540 dp selects the same family as one screen, so `needsRecreate` is false, and that 1114 dp would have selected a different family. This keeps span and unspan from recreating for that geometry. It does not rule out a recreate if the left pane width falls into a different family than the one-screen width.

## Window layout

The Surface Duo table entry, roughly to scale:

```text
0                         1350  1434                      2784 px
+----------------------------+--+----------------------------+
| screen (the page)          |  | SpanStatsView              |
| left pane, 1350 px         |  | right pane, 1350 px        |
| right margin = 1434 px     |  | width = rightWidthPx       |
| (gutter + right pane)      |  | Gravity.END                |
+----------------------------+--+----------------------------+
                             ^--^ hinge gutter, 84 px
```

Nothing is drawn in the gutter: `screen` ends at `hingeLeft` and the stats view starts at `hingeRight`.

## Rules for adding code

- Put decisions in classes with no Android imports, and add a `*Test` class with a `main` method in `android/tests/`. Run them with `android/scripts/run-host-tests.sh` (needs `JAVA_HOME` set to a JDK 17).
- Keep Android code to thin wrappers like `HingeProbe`, `SpanLayoutController` and `SpanStatsView`. Avoid adding logic to `Activity` or `View` classes.
- A new class that imports Android classes must be added to the exclusion list on line 10 of `run-host-tests.sh`, or the host compile fails.
- Do not use any platform or `java.*` API added after API 29 without an `SDK_INT` guard. Neither build catches this: the host tests compile against JDK 17 with `--release 17`, and the scripted APK build compiles against the API 37 `android.jar` with no lint step. Commit `e2d9944` is an example: `SpanStatsModel` used `List.copyOf`, which needs API 31, and was changed to `new ArrayList<>(...)`. `DesignLab.java` line 15 uses `List.of`, which Android added in API 30; whether `d8` rewrites that call for API 29 has not been checked.
- Add anything that can only be checked on a device to the list below.

## Not verified

None of the following has been checked on a Surface Duo or Surface Duo 2:

- The hinge rects that `DisplayMask` returns, and whether `com.microsoft.device.display.DisplayMask` resolves on either device's OS.
- Whether the table's model strings and window sizes match the real `Build.MODEL` values and `getCurrentWindowMetrics()` bounds. The repository does not record where the table values came from.
- The 400 dpi used by `SpanPolicyTest`, `SpanPaneMetricsTest` and `SpanLayoutFamilyTest`. Commit `ed758a5` says the Surface Duo reports `wm density` 400; that was not re-checked, and no test covers the Surface Duo 2's density.
- Whether spanning arrives as a configuration change through `onConfigurationChanged` rather than as an activity restart.
- The API 29 path, where `HingeProbe` returns `NONE` and the app does not span.
- `HingeProbe`, `SpanLayoutController`, `SpanStatsView` and the `MainActivity` span wiring, which have no host tests, including the controller's `RuntimeException` reset path.
- How the stats pane renders: its width, insets, styling and live updates.

`SpanPaneAssignment` is host-tested but has no callers, so its tests say nothing about the layout on a device.
