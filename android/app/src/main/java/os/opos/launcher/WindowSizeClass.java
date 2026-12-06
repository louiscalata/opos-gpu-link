package os.opos.launcher;

/** Window classes in dp, with physical pane bounds in window pixels. */
final class WindowSizeClass {
    static final int MEDIUM_WIDTH_DP = 600;
    static final int EXPANDED_WIDTH_DP = 840;
    static final int MEDIUM_HEIGHT_DP = 480;
    static final int EXPANDED_HEIGHT_DP = 900;
    private static final int COVER_MAX_SIDE_DP = 400;
    private static final int COVER_MAX_SIDE_WITH_HINGE_DP = 432;

    enum Size { COMPACT, MEDIUM, EXPANDED }
    enum Family { DEFAULT_COMPACT, DEFAULT_MEDIUM, DEFAULT_EXPANDED, COVER_COMPACT, SEPARATING_TWO_PANE }
    enum Orientation { HORIZONTAL, VERTICAL }

    record Feature(Orientation orientation, boolean isSeparating, SpanGeometry bounds) {}

    // Half-open range [leftPx, rightPx) in the window.
    record Pane(int leftPx, int rightPx) {
        int widthPx() { return rightPx - leftPx; }
    }

    record Split(Pane left, Pane right, int windowWidthPx) {
        int gutterPx() { return right.leftPx() - left.rightPx(); }
        Pane primaryPane() { return left.widthPx() >= right.widthPx() ? left : right; }
    }

    record Result(Size width, Size height, Family family, float fontScale, Split split) {
        int gutterPx() { return split == null ? 0 : split.gutterPx(); }
    }

    private WindowSizeClass() {}

    static Size widthOf(int widthDp) {
        if (widthDp < MEDIUM_WIDTH_DP) return Size.COMPACT;
        return widthDp < EXPANDED_WIDTH_DP ? Size.MEDIUM : Size.EXPANDED;
    }

    static Result classify(int widthDp, int heightDp, float fontScale,
                           DeviceProfile.Posture posture, Feature feature, boolean hasHingeSensor) {
        Size width = widthOf(widthDp);
        Size height = heightDp < MEDIUM_HEIGHT_DP ? Size.COMPACT
                : heightDp < EXPANDED_HEIGHT_DP ? Size.MEDIUM : Size.EXPANDED;
        float scale = Float.isNaN(fontScale) ? 1f : Math.max(0.8f, Math.min(fontScale, 1.5f));
        if (feature != null && feature.orientation() == Orientation.VERTICAL
                && feature.isSeparating() && SpanPolicy.verticalHinge(feature.bounds())) {
            SpanGeometry bounds = feature.bounds();
            Split split = new Split(new Pane(0, bounds.hingeLeft),
                    new Pane(bounds.hingeRight, bounds.windowW), bounds.windowW);
            return new Result(width, height, Family.SEPARATING_TWO_PANE, scale, split);
        }
        boolean shortNarrow = widthDp > 0 && heightDp > 0
                && width == Size.COMPACT && height == Size.COMPACT;
        // The cover may report no folding feature. An open device's short window is a resize.
        int coverMaxSideDp = hasHingeSensor ? COVER_MAX_SIDE_WITH_HINGE_DP : COVER_MAX_SIDE_DP;
        if (shortNarrow && feature == null && (posture == DeviceProfile.Posture.CLOSED
                || (posture == DeviceProfile.Posture.UNKNOWN
                && Math.max(widthDp, heightDp) <= coverMaxSideDp))) {
            return new Result(width, height, Family.COVER_COMPACT, scale, null);
        }
        Family family = switch (width) {
            case COMPACT -> Family.DEFAULT_COMPACT;
            case MEDIUM -> Family.DEFAULT_MEDIUM;
            case EXPANDED -> Family.DEFAULT_EXPANDED;
        };
        return new Result(width, height, family, scale, null);
    }
}
