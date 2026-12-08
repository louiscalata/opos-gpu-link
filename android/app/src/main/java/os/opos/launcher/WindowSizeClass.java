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

    record Feature(Orientation orientation, boolean isSeparating, SpanGeometry bounds) {
        boolean separatesPanes() {
            return isSeparating && switch (orientation) {
                case HORIZONTAL -> SpanPolicy.horizontalPaneBoundary(bounds);
                case VERTICAL -> SpanPolicy.verticalPaneBoundary(bounds);
            };
        }
    }

    // Half-open bounds in window pixels.
    record Pane(int leftPx, int topPx, int rightPx, int bottomPx) {
        int widthPx() { return rightPx - leftPx; }
        int heightPx() { return bottomPx - topPx; }
    }

    record Split(Orientation orientation, Pane first, Pane second) {
        int windowWidthPx() { return second.rightPx(); }
        int windowHeightPx() { return second.bottomPx(); }

        int gutterPx() {
            return orientation == Orientation.HORIZONTAL
                    ? second.topPx() - first.bottomPx() : second.leftPx() - first.rightPx();
        }

        Pane primaryPane() {
            boolean firstIsLarger = orientation == Orientation.HORIZONTAL
                    ? first.heightPx() >= second.heightPx() : first.widthPx() >= second.widthPx();
            return firstIsLarger ? first : second;
        }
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
                           DeviceProfile.Posture posture, Feature feature,
                           boolean hasHingeSensor, boolean onSecondaryDisplay, boolean inMultiWindow) {
        Size width = widthOf(widthDp);
        Size height = heightDp < MEDIUM_HEIGHT_DP ? Size.COMPACT
                : heightDp < EXPANDED_HEIGHT_DP ? Size.MEDIUM : Size.EXPANDED;
        float scale = Float.isNaN(fontScale) ? 1f : Math.max(0.8f, Math.min(fontScale, 1.5f));
        if (feature != null && feature.separatesPanes()) {
            SpanGeometry bounds = feature.bounds();
            Split split = switch (feature.orientation()) {
                case HORIZONTAL -> new Split(Orientation.HORIZONTAL,
                        new Pane(0, 0, bounds.windowW, bounds.hingeTop),
                        new Pane(0, bounds.hingeBottom, bounds.windowW, bounds.windowH));
                case VERTICAL -> new Split(Orientation.VERTICAL,
                        new Pane(0, 0, bounds.hingeLeft, bounds.windowH),
                        new Pane(bounds.hingeRight, 0, bounds.windowW, bounds.windowH));
            };
            return new Result(width, height, Family.SEPARATING_TWO_PANE, scale, split);
        }
        // The cover may report no folding feature. An open device's short window is a resize.
        if (widthDp > 0 && heightDp > 0 && feature == null && (!inMultiWindow || onSecondaryDisplay)
                && (posture == DeviceProfile.Posture.UNKNOWN || posture == DeviceProfile.Posture.CLOSED)) {
            int longSideDp = Math.max(widthDp, heightDp);
            boolean closedCompact = posture == DeviceProfile.Posture.CLOSED
                    && width == Size.COMPACT && height == Size.COMPACT;
            int coverMaxDp = onSecondaryDisplay ? MEDIUM_WIDTH_DP
                    : hasHingeSensor ? COVER_MAX_SIDE_WITH_HINGE_DP : COVER_MAX_SIDE_DP;
            if (closedCompact || longSideDp <= coverMaxDp) {
                return new Result(width, height, Family.COVER_COMPACT, scale, null);
            }
        }
        Family family = switch (width) {
            case COMPACT -> Family.DEFAULT_COMPACT;
            case MEDIUM -> Family.DEFAULT_MEDIUM;
            case EXPANDED -> Family.DEFAULT_EXPANDED;
        };
        return new Result(width, height, family, scale, null);
    }
}
