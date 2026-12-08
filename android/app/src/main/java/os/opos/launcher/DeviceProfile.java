package os.opos.launcher;

/** Host-testable panel identification from app-window geometry and folding state. */
final class DeviceProfile {
    enum Kind { FLIP6_COVER, FLIP6_INNER, FOLD8_OUTER, FOLD8_INNER, GENERIC }
    enum Posture { CLOSED, OPENED, OTHER, UNKNOWN }

    final Kind kind;
    final int widthDp;
    final int heightDp;
    final float density;
    final WindowSizeClass.Result window;

    private DeviceProfile(Kind kind, int widthDp, int heightDp, float density,
                          WindowSizeClass.Result window) {
        this.kind = kind;
        this.widthDp = widthDp;
        this.heightDp = heightDp;
        this.density = density;
        this.window = window;
    }

    static DeviceProfile identify(int widthDp, int heightDp, float density, float fontScale,
                                  Posture posture, WindowSizeClass.Feature feature,
                                  boolean hasHingeSensor) {
        return identify(widthDp, heightDp, density, fontScale, posture, feature, hasHingeSensor, false);
    }

    static DeviceProfile identify(int widthDp, int heightDp, float density, float fontScale,
                                  Posture posture, WindowSizeClass.Feature feature,
                                  boolean hasHingeSensor, boolean onSecondaryDisplay) {
        return identify(widthDp, heightDp, density, fontScale, posture, feature, hasHingeSensor,
                onSecondaryDisplay, false);
    }

    static DeviceProfile identify(int widthDp, int heightDp, float density, float fontScale,
                                  Posture posture, WindowSizeClass.Feature feature,
                                  boolean hasHingeSensor, boolean onSecondaryDisplay, boolean inMultiWindow) {
        WindowSizeClass.Result window = WindowSizeClass.classify(widthDp, heightDp, fontScale,
                posture, feature, hasHingeSensor, onSecondaryDisplay, inMultiWindow);
        int shortSide = Math.min(widthDp, heightDp);
        int longSide = Math.max(widthDp, heightDp);
        boolean openPosture = posture == Posture.OPENED || posture == Posture.OTHER;
        boolean open = openPosture || feature != null;
        boolean foldable = open || hasHingeSensor;
        boolean foldInner = foldable && posture != Posture.CLOSED && shortSide > 0
                && matchesFoldInner(shortSide, longSide, widthDp < heightDp, open, feature);
        WindowSizeClass.Split split = window.split();
        Kind kind = Kind.GENERIC;
        if (split != null && split.orientation() == WindowSizeClass.Orientation.VERTICAL) {
            if (foldInner && (openPosture || hasHingeSensor)) kind = Kind.FOLD8_INNER;
            if (density > 0) {
                widthDp = Math.max(1, (int) (split.primaryPane().widthPx() / density));
            }
        } else if (window.family() == WindowSizeClass.Family.COVER_COMPACT) {
            kind = Kind.FLIP6_COVER;
        } else if (foldInner) {
            kind = Kind.FOLD8_INNER;
        } else if (foldable && posture != Posture.CLOSED && shortSide > 0
                && shortSide < WindowSizeClass.MEDIUM_HEIGHT_DP && longSide >= 760
                && longSide >= 2L * shortSide) {
            kind = Kind.FLIP6_INNER;
        } else if (!open && (posture == Posture.CLOSED || hasHingeSensor)
                && shortSide > 0 && WindowSizeClass.widthOf(shortSide) == WindowSizeClass.Size.COMPACT
                && longSide >= 760) {
            kind = Kind.FOLD8_OUTER;
        }
        if (split != null && split.orientation() == WindowSizeClass.Orientation.HORIZONTAL && density > 0) {
            heightDp = Math.min(heightDp, Math.max(1, (int) (split.primaryPane().heightPx() / density)));
        }
        return new DeviceProfile(kind, widthDp, heightDp, density, window);
    }

    private static boolean matchesFoldInner(int shortSide, int longSide, boolean portrait,
                                            boolean open, WindowSizeClass.Feature feature) {
        if (shortSide >= WindowSizeClass.MEDIUM_WIDTH_DP) {
            return open || longSide >= WindowSizeClass.EXPANDED_WIDTH_DP;
        }
        if (feature == null || longSide < WindowSizeClass.MEDIUM_WIDTH_DP) return false;
        return shortSide >= WindowSizeClass.MEDIUM_HEIGHT_DP
                || (portrait && feature.orientation() == WindowSizeClass.Orientation.VERTICAL
                        && SpanPolicy.verticalPaneBoundary(feature.bounds()));
    }
}
