package os.opos.launcher;

/** Pure sizing and accessibility decisions for the bottom destination bar. */
final class ThumbBarPolicy {
    enum Destination { ASK, NOTES, INFO }

    static final int HEIGHT_DP = 56;
    static final int LARGE_FONT_HEIGHT_DP = 64;
    static final int MIN_TOUCH_TARGET_DP = 48;

    private ThumbBarPolicy() {}

    static int heightDp(float fontScale) {
        return fontScale >= 1.5f ? LARGE_FONT_HEIGHT_DP : HEIGHT_DP;
    }

    static int touchTargetDp(int availableHeightDp) {
        return Math.max(MIN_TOUCH_TARGET_DP, availableHeightDp);
    }

    static String label(Destination destination) {
        switch (destination) {
            case NOTES: return "Notes";
            case INFO: return "Info";
            default: return "Ask";
        }
    }

    static String accessibilityLabel(Destination destination, boolean selected) {
        return label(destination) + (selected ? ", selected" : "");
    }
}
