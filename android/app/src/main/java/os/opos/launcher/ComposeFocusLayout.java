package os.opos.launcher;

/** Size and placement of the focused editor: above the keyboard, never under it. */
final class ComposeFocusLayout {
    /** On a wide inner screen the editor stops at a readable measure and is centred. */
    static final int MAX_WIDTH_DP = 600;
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

    /**
     * Height left for the text area once the card's label, error line, buttons and margins
     * (measured, so a larger system font counts) are placed. Never more than that, so the
     * Close / Send row always stays on screen; the text scrolls inside the area instead.
     */
    static int editorMaxHeightPx(int layerHeightPx, int topMarginPx, int bottomMarginPx,
                                 int chromePx) {
        return Math.max(0, layerHeightPx - topMarginPx - bottomMarginPx - chromePx);
    }

    /** A text area tall enough for this many lines, padding included. */
    static int linesHeightPx(int lines, int lineHeightPx, int paddingPx) {
        return Math.max(0, lines) * Math.max(0, lineHeightPx) + Math.max(0, paddingPx);
    }

    /**
     * The text area's resting height: its usual lines (4, or 2 on the cover screen), shrunk
     * to whatever fits on a short window with the keyboard up, never above the maximum.
     */
    static int editorMinHeightPx(int editorMaxPx, int lines, int lineHeightPx, int paddingPx) {
        return Math.min(Math.max(0, editorMaxPx), linesHeightPx(lines, lineHeightPx, paddingPx));
    }

    /** Start scale for growing out of the ask field; never a sliver, never larger than 1. */
    static float sourceScale(int sourcePx, int targetPx) {
        if (sourcePx <= 0 || targetPx <= 0) return 1f;
        return Math.max(0.3f, Math.min(1f, sourcePx / (float) targetPx));
    }
}
