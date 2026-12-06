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
        WindowSizeClass.Result window = WindowSizeClass.classify(widthDp, heightDp, fontScale,
                posture, feature, hasHingeSensor, onSecondaryDisplay);
        if (window.split() != null && density > 0) {
            int paneWidthDp = Math.max(1, (int) (window.split().primaryPane().widthPx() / density));
            return new DeviceProfile(Kind.GENERIC, paneWidthDp, heightDp, density, window);
        }
        int shortSide = Math.min(widthDp, heightDp);
        int longSide = Math.max(widthDp, heightDp);
        boolean open = posture == Posture.OPENED || posture == Posture.OTHER || feature != null;
        boolean foldable = open || hasHingeSensor;
        Kind kind = Kind.GENERIC;
        if (window.family() == WindowSizeClass.Family.COVER_COMPACT) {
            kind = Kind.FLIP6_COVER;
        } else if (foldable && posture != Posture.CLOSED && shortSide > 0
                && shortSide < WindowSizeClass.MEDIUM_HEIGHT_DP && longSide >= 760
                && longSide >= 2L * shortSide) {
            kind = Kind.FLIP6_INNER;
        } else if (foldable && posture != Posture.CLOSED && shortSide >= WindowSizeClass.MEDIUM_WIDTH_DP
                && (open || longSide >= WindowSizeClass.EXPANDED_WIDTH_DP)) {
            kind = Kind.FOLD8_INNER;
        } else if ((posture == Posture.CLOSED || (hasHingeSensor && !open))
                && window.width() == WindowSizeClass.Size.COMPACT
                && widthDp >= WindowSizeClass.MEDIUM_HEIGHT_DP && heightDp >= 760) {
            kind = Kind.FOLD8_OUTER;
        }
        return new DeviceProfile(kind, widthDp, heightDp, density, window);
    }
}
