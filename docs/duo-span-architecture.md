# Surface Duo two-screen support

This app uses plain Java sources in `android/app/src/main/java`.
It is built with `javac` and `d8` against `android.jar`.
There is no AndroidX in the app code.

## Why the hinge signal is framework-only

The app does not use Jetpack WindowManager.

Reason:

- the build is plain Java + Android platform APIs only
- there is no AndroidX dependency in the app source set
- the code needs to stay buildable with `javac` and `d8` only

So hinge detection stays in framework-level code.
`HingeProbe` uses `Activity`, `WindowManager`, `Build`, `PackageManager`, and reflection.
No Jetpack types are referenced.

## Hinge signal flow

The app uses this order:

1. Read the current window bounds from the platform.
2. If the Microsoft display mask feature exists, try `DisplayMask` by reflection.
3. If that fails, use a small fallback table.
4. If neither path gives a valid vertical hinge, treat the device as not spanned.

### Primary signal: Microsoft `DisplayMask`

`HingeProbe` checks:

- `activity.getPackageManager().hasSystemFeature("com.microsoft.device.display.displaymask")`

Only when that feature exists does it try the Microsoft class.

It then loads:

- `com.microsoft.device.display.DisplayMask`

by reflection, and calls:

- `fromResourcesRectApproximation(Context)`
- `getBoundingRectsForRotation(int)`

The first non-empty rect is translated into window coordinates.
If it passes `SpanPolicy.verticalHinge(...)`, it becomes the primary geometry.

This path is the preferred source.
It is still runtime-only.
If anything throws, the code falls through to the table.

### Fallback table

`DuoHingeTable` is the fallback.
It is only for Microsoft devices.

It matches:

- manufacturer: `microsoft`
- model: `surface duo`
- model: `surface duo 2`

and only for the specific window sizes in the table.

If the size does not match, it returns `SpanGeometry.NONE`.

The table is narrow on purpose.
It only covers known Duo window sizes that were put into the code.
Any other case stays unspanned.

## Pure classes

These classes have no Android runtime dependency.
They can be unit tested on the host first.

| Class | Role |
| --- | --- |
| `SpanGeometry` | Holds window size and hinge rectangle in window coordinates. |
| `SpanPolicy` | Decides whether the window can span and how wide the content should be built. |
| `SpanPaneMetrics` | Splits the hinge geometry into left pane width, gutter width, and right pane width. |
| `DuoHingeTable` | Returns a fallback hinge rectangle for known Microsoft Duo models and sizes. |
| `SpanPaneAssignment` | Maps UI sections to left or right pane in side-by-side mode. |

### `SpanGeometry`

`SpanGeometry` is a value object.

It stores:

- `windowW`
- `windowH`
- `hingeLeft`
- `hingeTop`
- `hingeRight`
- `hingeBottom`

It also defines:

- `NONE`
- `of(...)`
- `hasHinge()`

It does not decide layout by itself.
It only carries geometry.

### `SpanPolicy`

`SpanPolicy` decides the span mode.

Rules:

- if density is invalid, return `NONE`
- if the hinge is not a vertical hinge, return `NONE`
- if either pane is smaller than the minimum pane size, return `NONE`
- otherwise return `SIDE_BY_SIDE`

It also defines:

- `verticalHinge(...)`
- `contentWidthDp(...)`
- `pxToDp(...)`

`contentWidthDp(...)` is important.
When the app spans, it returns the left pane width in dp.
That keeps the page layout family the same as the one-screen layout.

### `SpanPaneMetrics`

`SpanPaneMetrics` turns the hinge rectangle into pane measurements.

It decides:

- left pane width in pixels
- hinge gutter width in pixels
- right pane width in pixels

If the geometry is not a vertical hinge, it falls back to one full-width pane and zero gutter.

This class is used when the layout needs the right pane width.

### `DuoHingeTable`

`DuoHingeTable` is a fallback lookup.

It decides:

- whether the manufacturer is Microsoft
- whether the model name matches a known Duo
- whether the current window size matches a known Duo window size
- the hinge rectangle for that case

It does not probe the device.
It only maps known inputs to known outputs.

### `SpanPaneAssignment`

`SpanPaneAssignment` decides which pane a UI section belongs to.

In side-by-side mode:

- `MASTHEAD`, `ANSWERS`, `COMPOSER` go left
- `STATS`, `HEAT`, `WORKING` go right

In non-spanned mode, everything goes left.

This keeps the main page on the left screen and the stats content on the right screen.

## Layout control

`SpanLayoutController` applies the span result to the view tree.

It does not recreate the activity.
It does not move the main page into another container.

It only does two things:

1. changes the page `screen` right margin
2. adds or removes one sibling stats view

### Right margin

When side-by-side mode is active, the controller sets:

- `screenLp.rightMargin = max(0, g.windowW - g.hingeLeft)`

This confines the page to the left pane.
The right margin covers the hinge gap and the right pane space.

When span is off, the right margin returns to `0`.

### Stats view

The controller creates `SpanStatsView` only when needed.

It is added to `root` as a sibling view.
It is not re-parented from the page.
The code checks `statsView.getParent()` before adding or removing it.

This means:

- the page stays where it is
- the stats pane is separate
- the view hierarchy stays stable

## Why the page is built for the left pane width

When the device spans, `SpanPolicy.contentWidthDp(...)` returns the left pane width only.

That means the page layout is measured as if it were still on one screen.
It keeps the same layout family.

So:

- one screen and spanned mode use the same page family
- the page does not switch to a different width class just because the device spans
- spanning does not force activity recreation

This is the key rule for stable span behavior.

## Window layout model

```text
+--------------------------------------------------------------+
|                       full window width                      |
|                                                              |
|   left pane            hinge gutter              right pane   |
|   content              no content                stats view   |
|                                                              |
+------------------------+------------------------+-------------+
                         hinge
```

## Rules for adding code

Keep new code in this order:

1. pure classes first
2. host-tested logic first
3. Android-bound code as thin wrappers

Rules:

- put decisions in pure classes when possible
- keep Android framework code at the edges
- avoid moving logic into `Activity` or `View` classes
- do not add Java 9+ library APIs in app code
- keep source compatible with the current plain Java build
- if a behavior cannot be tested on the host, mark it as not run

## Unverified items

These items are not verified here:

- hinge values on a real Surface Duo device: not run
- whether `DisplayMask` resolves on the Duo Android 12 image: not run

The code has a fallback table for known cases.
That does not replace device verification.
