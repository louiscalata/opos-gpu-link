package os.opos.launcher;

/** Selects the debug-only Duo span preview when no device hinge is available. */
final class SpanPreviewPolicy {
    private SpanPreviewPolicy() {}

    static boolean enabled(boolean debuggable, boolean designActive, String extra) {
        return debuggable && designActive && "duo".equals(extra);
    }

    static boolean singleEnabled(boolean debuggable, boolean designActive, String extra) {
        return debuggable && designActive && "single".equals(extra);
    }

    static boolean singleProfilePreview(boolean enabled, int windowWidth, int windowHeight) {
        return enabled && windowWidth == 1350 && windowHeight == 1800;
    }

    static boolean profilePreview(boolean enabled, int windowWidth) {
        return enabled && windowWidth == 2784;
    }

    static SpanGeometry geometry(boolean enabled, int windowWidth, int windowHeight,
                                 SpanGeometry observed) {
        if (observed.hasHinge()) return observed;
        if (enabled && windowWidth == 2784 && (windowHeight == 1800 || windowHeight == 1732)) {
            return SpanGeometry.of(windowWidth, windowHeight, 1350, 0, 1434, windowHeight);
        }
        return observed;
    }
}
