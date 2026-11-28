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

    /**
     * The editor layer's Z. The Summary / Notes dock shares the root with the layer and is
     * brought to front whenever it is pinned, so child order alone cannot keep the editor on
     * top; Z orders both drawing and touch dispatch. Outline provider none: no shadow.
     */
    static final int LAYER_Z_DP = Space.XL;

    /** Most lines the inline error line shows (ellipsized); TalkBack still reads all of it. */
    static int errorMaxLines(boolean cover) {
        return cover ? 2 : 3;
    }

    /** The inline error line's measured height (top margin excluded) when cut to {@code lines}. */
    interface ErrorHeight {
        int px(int lines);
    }

    /**
     * Error lines that fit beside the tight card, one text line and the Close / Send row, so a
     * long error never pushes the row off a short window. The row comes first: when not even
     * one error line fits, this is 0 and the line is hidden (a Toast says the text instead).
     * At most the max.
     *
     * <p>Each candidate is checked with the error line's own measured height at that many lines
     * (padding and font padding included), the same figure the fit then counts as chrome, so
     * the budget can never promise a line the fit then takes from the text area's last line.
     *
     * @param tightChromeNoErrorPx the tight card's chrome without the error line
     * @param errorTopPx           the error line's top margin
     * @param minEditorPx          one line of text area, tight padding included
     * @param errorHeight          the error line measured at the tight card's inner width
     */
    static int errorLines(int spacePx, int tightChromeNoErrorPx, int errorTopPx, int minEditorPx,
                          int maxLines, ErrorHeight errorHeight) {
        int room = spacePx - tightChromeNoErrorPx - errorTopPx - minEditorPx;
        for (int lines = maxLines; lines > 0; lines--) {
            if (errorHeight.px(lines) <= room) return lines;
        }
        return 0;
    }

    /** How a refused Send is explained to someone looking at the editor. */
    enum ErrorNotice {
        /** The inline error line under the text area (it has room for at least one line). */
        INLINE,
        /**
         * No line fits beside Close / Send, so the inline line is hidden: a short Toast says it
         * instead. It takes no room on the card.
         */
        TOAST
    }

    /** INLINE when the inline line has at least one line ({@link #errorLines}), else TOAST. */
    static ErrorNotice errorNotice(int errorLines) {
        return errorLines > 0 ? ErrorNotice.INLINE : ErrorNotice.TOAST;
    }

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

    /** Gap between the text area and the Close / Send row. */
    static int actionGapDp(boolean cover) {
        return cover ? Space.XS : Space.M;
    }

    /** Gap above the text area (under the heading). */
    static final int EDITOR_GAP_DP = Space.S;
    /** The text area's own inner padding. */
    static final int EDITOR_PADDING_DP = Space.M;
    /**
     * On a window too short for the heading, the usual paddings and one line of text, the
     * heading is hidden and the card padding, both gaps and the text area's padding drop to this.
     */
    static final int TIGHT_DP = Space.XS;

    /** How the card fits: tight (heading hidden, small paddings), top gap, text area bounds. */
    static final class Fit {
        final boolean tight;
        final int topGapPx;
        final int editorMinPx;
        final int editorMaxPx;

        Fit(boolean tight, int topGapPx, int editorMinPx, int editorMaxPx) {
            this.tight = tight;
            this.topGapPx = topGapPx;
            this.editorMinPx = editorMinPx;
            this.editorMaxPx = editorMaxPx;
        }
    }

    /**
     * Fit the card into {@code spacePx} (the layer less the top inset, the keyboard or bar,
     * and the gap above it). Order of giving way: the text area shrinks toward one line; then
     * the heading hides and the paddings drop to {@link #TIGHT_DP}; then the gap under the
     * status bar goes. The Close / Send row is never given up: if even one line cannot fit
     * after all that, the text area takes only what is left (it scrolls inside itself).
     *
     * @param fullChromePx  everything but the text area with heading and usual paddings
     * @param tightChromePx the same without the heading and with tight paddings
     */
    static Fit fit(int spacePx, int topGapPx, int fullChromePx, int tightChromePx,
                   int lineHeightPx, int fullEditorPaddingPx, int tightEditorPaddingPx,
                   int minLines, int maxLines) {
        int room = spacePx - topGapPx - fullChromePx;
        if (room >= linesHeightPx(1, lineHeightPx, fullEditorPaddingPx)) {
            return sized(false, topGapPx, room, lineHeightPx, fullEditorPaddingPx, minLines, maxLines);
        }
        int gap = Math.max(0, topGapPx);
        room = spacePx - gap - tightChromePx;
        if (room < linesHeightPx(1, lineHeightPx, tightEditorPaddingPx)) {
            room += gap;
            gap = 0;
        }
        return sized(true, gap, room, lineHeightPx, tightEditorPaddingPx, minLines, maxLines);
    }

    private static Fit sized(boolean tight, int gap, int room, int lineHeightPx, int paddingPx,
                             int minLines, int maxLines) {
        int max = Math.min(Math.max(0, room), linesHeightPx(maxLines, lineHeightPx, paddingPx));
        return new Fit(tight, gap, editorMinHeightPx(max, minLines, lineHeightPx, paddingPx), max);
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
