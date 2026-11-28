package os.opos.launcher;

/** Size and placement of the focused editor: above the keyboard, never under it. */
final class ComposeFocusLayout {
    /** On a wide inner screen the editor stops at a readable measure and is centred. */
    static final int MAX_WIDTH_DP = 600;
    /** The text area never drops below one comfortable touch row. */
    static final int MIN_EDITOR_DP = 48;
    /** The lifted card's ink outline; heavier than a lane card's 0.5 dp hairline. */
    static final int OUTLINE_DP = 1;

    /** Close / Send row: the ask card's 54 dp button, 48 dp on the cover screen. */
    static int actionRowDp(boolean cover) {
        return cover ? CoverScreenPolicy.MIN_ACTION_ROW_DP : 54;
    }

    private ComposeFocusLayout() {}

    /** Side margin; on the cover screen the editor stays nearly full width. */
    static int sideMarginDp(int layerWidthDp, boolean cover, boolean compact) {
        int base = cover ? Space.S : compact ? 12 : Space.L;
        if (cover || layerWidthDp <= 0) return base;
        return Math.max(base, (layerWidthDp - MAX_WIDTH_DP) / 2);
    }

    /** Gap between the editor and the keyboard (or the bottom bar), and above it. */
    static int gapDp(boolean cover) {
        return cover ? Space.XS : Space.M;
    }

    static int paddingDp(boolean cover) {
        return cover ? Space.S : Space.L;
    }

    static int minLines(boolean cover) {
        return cover ? 2 : 4;
    }

    static int maxLines(boolean cover) {
        return cover ? 4 : 10;
    }

    /** The keyboard covers the navigation bar when it is up; use whichever is taller. */
    static int bottomInsetPx(int imeBottomPx, int barsBottomPx) {
        return Math.max(Math.max(0, imeBottomPx), Math.max(0, barsBottomPx));
    }

    /** Height left for the text area once the card's label, buttons and margins are placed. */
    static int editorMaxHeightPx(int layerHeightPx, int topMarginPx, int bottomMarginPx,
                                 int chromePx, int minEditorPx) {
        int available = layerHeightPx - topMarginPx - bottomMarginPx - chromePx;
        return Math.max(minEditorPx, available);
    }

    /** Card label, button row and padding, estimated before the first layout pass. */
    static int chromeDp(boolean cover) {
        return cover ? 2 * Space.S + 20 + Space.XS + actionRowDp(true) + Space.XS
                : 2 * Space.L + 24 + Space.S + actionRowDp(false) + Space.M;
    }

    /** Start scale for growing out of the ask field; never a sliver, never larger than 1. */
    static float sourceScale(int sourcePx, int targetPx) {
        if (sourcePx <= 0 || targetPx <= 0) return 1f;
        return Math.max(0.3f, Math.min(1f, sourcePx / (float) targetPx));
    }
}
