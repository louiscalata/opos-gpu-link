package os.opos.launcher;

import java.util.Objects;

import static os.opos.launcher.DeviceProfile.Posture.*;
import static os.opos.launcher.WindowSizeClass.Family.*;
import static os.opos.launcher.WindowSizeClass.Size.*;

public final class WindowSizeClassTest {
    public static void main(String[] args) {
        defaultPhone();
        foldableShapes();
        primaryDisplayMultiWindow();
        physicalPanes();
        horizontalPanes();
        separatingCrease();
        System.out.println("WindowSizeClassTest: OK");
    }

    private static void defaultPhone() {
        DeviceProfile compact = profile(599, 800, UNKNOWN, null);
        eq(DEFAULT_COMPACT, compact.window.family());
        eq(COMPACT, compact.window.width());
        eq(MEDIUM, compact.window.height());
        eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE,
                FormFactorLayoutPolicy.resolve(compact, 800).layout);
        eq(1, DeviceLayoutPolicy.columns(compact.widthDp, false, 4));

        DeviceProfile medium = profile(600, 900, UNKNOWN, null);
        eq(DEFAULT_MEDIUM, medium.window.family());
        eq(MEDIUM, medium.window.width());
        eq(EXPANDED, medium.window.height());
        eq(FormFactorLayoutPolicy.Layout.TWO_PANE, FormFactorLayoutPolicy.resolve(medium, 900).layout);
        eq(2, DeviceLayoutPolicy.columns(medium.widthDp, false, 4));
        eq(DEFAULT_MEDIUM, profile(839, 899, UNKNOWN, null).window.family());
        eq(MEDIUM, profile(839, 899, UNKNOWN, null).window.height());

        DeviceProfile expanded = profile(840, 480, UNKNOWN, null);
        eq(DEFAULT_EXPANDED, expanded.window.family());
        eq(EXPANDED, expanded.window.width());
        eq(MEDIUM, expanded.window.height());
        eq(COMPACT, profile(840, 479, UNKNOWN, null).window.height());
        eq(FormFactorLayoutPolicy.Layout.TWO_PANE, FormFactorLayoutPolicy.resolve(expanded, 480).layout);
        eq(2, DeviceLayoutPolicy.columns(expanded.widthDp, false, 4));
        eq(0, expanded.window.gutterPx());
    }

    private static void foldableShapes() {
        DeviceProfile cover = profile(374, 360, CLOSED, null);
        eq(COVER_COMPACT, cover.window.family());
        eq(COMPACT, cover.window.height());
        eq(CoverScreenPolicy.Mode.COVER, FormFactorLayoutPolicy.pageMode(cover));
        eq(DEFAULT_COMPACT, profile(374, 360, OPENED, null).window.family());

        var fold = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true,
                SpanGeometry.of(822, 2012, 0, 1006, 822, 1006));
        DeviceProfile tall = profile(411, 1006, OTHER, fold);
        eq(SEPARATING_TWO_PANE, tall.window.family());
        eq(EXPANDED, tall.window.height());
        eq(DeviceProfile.Kind.FLIP6_INNER, tall.kind);
        eq(411, tall.widthDp);
        eq(503, tall.heightDp);
        eq(0, tall.window.gutterPx());

        var crease = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, false,
                SpanGeometry.of(2176, 1642, 1088, 0, 1088, 1642));
        DeviceProfile wide = profile(1088, 821, OPENED, crease);
        eq(DEFAULT_EXPANDED, wide.window.family());
        eq(DeviceProfile.Kind.FOLD8_INNER, wide.kind);
        eq(0, wide.window.gutterPx());
        eq(1.5f, wide.window.fontScale());

        var book = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, false,
                SpanGeometry.of(800, 1728, 400, 0, 400, 1728));
        DeviceProfile compactInner = profile(400, 864, OPENED, book);
        eq(DeviceProfile.Kind.FOLD8_INNER, compactInner.kind);
        eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(compactInner));
    }

    private static void primaryDisplayMultiWindow() {
        DeviceProfile split = DeviceProfile.identify(420, 390, 2f, 1f, UNKNOWN, null, true, false, true);
        eq(DEFAULT_COMPACT, split.window.family());
        eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(split));

        DeviceProfile fullScreen = DeviceProfile.identify(420, 390, 2f, 1f, UNKNOWN, null, true, false, false);
        eq(COVER_COMPACT, fullScreen.window.family());
        DeviceProfile secondary = DeviceProfile.identify(420, 390, 2f, 1f, UNKNOWN, null, true, true, true);
        eq(COVER_COMPACT, secondary.window.family());
    }

    private static void physicalPanes() {
        SpanGeometry geometry = SpanGeometry.of(2000, 1600, 800, 0, 872, 1600);
        var hinge = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, true, geometry);
        DeviceProfile wide = profile(1000, 800, OPENED, hinge);
        eq(DeviceProfile.Kind.FOLD8_INNER, wide.kind);
        eq(SEPARATING_TWO_PANE, wide.window.family());
        eq(EXPANDED, wide.window.width());
        eq(72, wide.window.gutterPx());
        var panes = wide.window.split();
        eq(new WindowSizeClass.Pane(0, 0, 800, 1600), panes.first());
        eq(new WindowSizeClass.Pane(872, 0, 2000, 1600), panes.second());
        eq(panes.second(), panes.primaryPane());
        eq(564, wide.widthDp);
        eq(800, wide.heightDp);
        eq(1, DeviceLayoutPolicy.columns(wide.widthDp, false, 4));
        eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE,
                FormFactorLayoutPolicy.resolve(wide, 800).layout);
        eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(wide));
        eq(DeviceProfile.Kind.GENERIC, profile(1000, 800, UNKNOWN, hinge).kind);

        var small = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, true,
                SpanGeometry.of(800, 900, 350, 0, 380, 900));
        eq(SEPARATING_TWO_PANE, profile(400, 450, OPENED, small).window.family());
        eq(SpanPolicy.Mode.NONE, SpanPolicy.resolve(small.bounds(), 320));
        noGap(new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, false, geometry));
        noGap(new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true, geometry));
        noGap(new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, true,
                SpanGeometry.of(2000, 1600, 800, 32, 872, 1600)));
    }

    private static void horizontalPanes() {
        SpanGeometry geometry = SpanGeometry.of(2000, 1600, 0, 600, 2000, 672);
        var hinge = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true, geometry);
        DeviceProfile generic = DeviceProfile.identify(500, 400, 4f, 1.5f, UNKNOWN, hinge, false);
        eq(DeviceProfile.Kind.GENERIC, generic.kind);
        eq(SEPARATING_TWO_PANE, generic.window.family());
        eq(72, generic.window.gutterPx());
        var panes = generic.window.split();
        eq(new WindowSizeClass.Pane(0, 0, 2000, 600), panes.first());
        eq(new WindowSizeClass.Pane(0, 672, 2000, 1600), panes.second());
        eq(panes.second(), panes.primaryPane());
        eq(500, generic.widthDp);
        eq(232, generic.heightDp);
        eq(232, FormFactorLayoutPolicy.resolve(generic, 400).availableHeightDp);

        var crease = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true,
                SpanGeometry.of(2000, 1600, 0, 960, 2000, 960));
        DeviceProfile top = profile(1000, 800, OPENED, crease);
        eq(SEPARATING_TWO_PANE, top.window.family());
        eq(0, top.window.gutterPx());
        eq(new WindowSizeClass.Pane(0, 0, 2000, 960), top.window.split().primaryPane());
        eq(480, top.heightDp);

        noGap(new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, false, geometry));
        noGap(new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true,
                SpanGeometry.of(2000, 1600, 32, 600, 2000, 672)));
    }

    private static void separatingCrease() {
        SpanGeometry geometry = SpanGeometry.of(2000, 1600, 1000, 0, 1000, 1600);
        var crease = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, true, geometry);
        DeviceProfile profile = profile(1000, 800, OTHER, crease);
        eq(DeviceProfile.Kind.FOLD8_INNER, profile.kind);
        eq(SEPARATING_TWO_PANE, profile.window.family());
        eq(0, profile.window.gutterPx());
        eq(new WindowSizeClass.Pane(0, 0, 1000, 1600), profile.window.split().first());
        eq(new WindowSizeClass.Pane(1000, 0, 2000, 1600), profile.window.split().second());
        eq(profile.window.split().first(), profile.window.split().primaryPane());
        eq(500, profile.widthDp);
        eq(1, DeviceLayoutPolicy.columns(profile.widthDp, false, 4));
        eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE,
                FormFactorLayoutPolicy.resolve(profile, 800).layout);
        eq(SpanPolicy.Mode.NONE, SpanPolicy.resolve(geometry, 320));
    }

    private static void noGap(WindowSizeClass.Feature feature) {
        var window = profile(1000, 800, OPENED, feature).window;
        eq(DEFAULT_EXPANDED, window.family());
        eq(0, window.gutterPx());
        eq(null, window.split());
    }

    private static DeviceProfile profile(int width, int height, DeviceProfile.Posture posture,
                                         WindowSizeClass.Feature feature) {
        return DeviceProfile.identify(width, height, 2f, 1.5f, posture, feature, false);
    }

    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
