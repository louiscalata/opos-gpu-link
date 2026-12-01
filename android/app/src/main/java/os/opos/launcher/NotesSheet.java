package os.opos.launcher;

/**
 * Host-testable rules for the Notes folder tab and pull-up sheet.
 * The tab sits above the pinned Summary bar except in wide layout, where it
 * shares the Summary row.
 */
final class NotesSheet {
    enum State { COLLAPSED, HALF, FULL }

    static final int TAB_DP = 36;
    /** The tab's touch height: the 36 dp tab plus a clear strip above it, so it is a 48 dp target. */
    static final int TAB_TOUCH_DP = 48;
    static final int TAB_SLOP_DP = TAB_TOUCH_DP - TAB_DP;
    /** Minimum height reserved for the pinned Summary bar under the Notes tab. */
    static final int SUMMARY_MIN_DP = 56;
    /** Cover cap; only a heading plus one line taller than this (large font) grows past it. */
    static final int SUMMARY_MAX_COVER_DP = 72;
    /** Inner cap: lines past it scroll and the heading counts them. */
    static final int SUMMARY_MAX_INNER_DP = 208;
    /** An expanded wide Summary stops here so the answers keep most of the short window. */
    static final int SUMMARY_MAX_WIDE_OPEN_DP = 140;
    /** One touch-height row for Summary and Notes in a short wide window. */
    static final int SUMMARY_WIDE_DP = 48;
    /** Wide cap: that row plus room for whole model lines under it. */
    static final int SUMMARY_MAX_WIDE_DP = 104;
    /** Fallback bottom padding (tab + summary) when the dock has not been measured. */
    static final int CONTENT_BOTTOM_PAD_DP = TAB_TOUCH_DP + SUMMARY_MIN_DP;
    static final int FLING_PX_S = 600;
    static final int CONFIRM_MS = 1400;
    static final String CONFIRMATION = "Saved to Notes";

    private NotesSheet() {}

    static boolean available(boolean coverMode) {
        return true;
    }

    /** Results scroll padding so cards sit above the Notes tab and the Summary bar. */
    static int contentBottomPad(int notesHeightPx, int summaryHeightPx) {
        return Math.max(0, notesHeightPx) + Math.max(0, summaryHeightPx);
    }

    /**
     * Results padding when the collapsed dock is already reserved as padding on the screen
     * itself (so the Ask box stays clear of the tab): whatever the open sheet adds above that
     * reserve, plus the card gap, so the last card ends clear of the dock.
     */
    static int contentBottomPad(int notesHeightPx, int summaryHeightPx, int reservedPx, int gapPx) {
        return Math.max(0, contentBottomPad(notesHeightPx, summaryHeightPx)
                - Math.max(0, reservedPx)) + gapPx;
    }

    static int summaryMaxDp(boolean coverMode) {
        return coverMode ? SUMMARY_MAX_COVER_DP : SUMMARY_MAX_INNER_DP;
    }

    static int summaryMaxDp(boolean coverMode, boolean wide) {
        return wide ? SUMMARY_MAX_WIDE_DP : summaryMaxDp(coverMode);
    }

    static int summaryMaxDp(boolean coverMode, boolean wide, boolean expanded) {
        return wide && expanded ? SUMMARY_MAX_WIDE_OPEN_DP : summaryMaxDp(coverMode, wide);
    }

    /** Wide layout expands in place; a short portrait or cover preview opens the full report. */
    static boolean summaryOpensFullPage(boolean wide) {
        return !wide;
    }

    static int summaryMinDp(boolean wide) {
        return wide ? SUMMARY_WIDE_DP : SUMMARY_MIN_DP;
    }

    /** Use the laid-out tab row when large text makes it taller than its touch floor. */
    static int collapsedTabHeightPx(boolean wide, int measuredPx, int floorPx) {
        return wide ? 0 : Math.max(Math.max(0, floorPx), measuredPx);
    }

    /**
     * Summary body lines shown whole: all of them when the text fits the budget, otherwise
     * those whose bottom fits (at least the first). The rest scroll.
     */
    static int summaryVisibleLines(int textPx, int[] lineBottomsPx, int budgetPx) {
        if (textPx <= budgetPx || lineBottomsPx.length == 0) return lineBottomsPx.length;
        int fit = 1;
        while (fit < lineBottomsPx.length && lineBottomsPx[fit] <= budgetPx) fit++;
        return fit;
    }

    /** Summary body lines whose bottom is below the scrolled view; the heading counts them. */
    static int summaryLinesBelow(int[] lineBottomsPx, int viewBottomPx) {
        int below = 0;
        for (int bottom : lineBottomsPx) {
            if (bottom > viewBottomPx) below++;
        }
        return below;
    }

    /** Non-empty note blocks, split on blank lines. */
    static int noteCount(CharSequence text) {
        if (text == null) return 0;
        String value = text.toString().trim();
        if (value.isEmpty()) return 0;
        int count = 0;
        for (String block : value.split("\\n\\s*\\n")) {
            if (!block.trim().isEmpty()) count++;
        }
        return count;
    }

    static String tabLabel(int count) {
        return count <= 0 ? "NOTES" : "NOTES · " + count;
    }

    static State onTabTap(State current) {
        return current == State.COLLAPSED ? State.HALF : State.COLLAPSED;
    }

    static State snap(float height, float collapsed, float half, float full, float velocityY) {
        if (velocityY <= -FLING_PX_S) {
            if (height >= (half + full) / 2f) return State.FULL;
            return height < collapsed + 1 ? State.HALF : State.FULL;
        }
        if (velocityY >= FLING_PX_S) {
            if (height <= (collapsed + half) / 2f) return State.COLLAPSED;
            return height > full - 1 ? State.HALF : State.COLLAPSED;
        }
        float dCollapsed = Math.abs(height - collapsed);
        float dHalf = Math.abs(height - half);
        float dFull = Math.abs(height - full);
        if (dCollapsed <= dHalf && dCollapsed <= dFull) return State.COLLAPSED;
        if (dHalf <= dFull) return State.HALF;
        return State.FULL;
    }

    static int height(State state, int collapsed, int half, int full) {
        if (state == State.HALF) return half;
        if (state == State.FULL) return full;
        return collapsed;
    }

    static int halfHeight(int available, int collapsed) {
        return Math.max(collapsed, available / 2);
    }

    static int fullHeight(int available, int collapsed) {
        return Math.max(collapsed, available);
    }

    /** Cover Notes uses the measured host height and leaves its Summary row out of the sheet. */
    static int coverAvailablePx(int hostPx, int topInsetPx, int bottomInsetPx,
                                int measuredSummaryPx, boolean notesOpen) {
        int usable = Math.max(0, hostPx - Math.max(0, topInsetPx) - Math.max(0, bottomInsetPx));
        return Math.max(0, usable - (notesOpen ? 0 : Math.max(0, measuredSummaryPx)));
    }

    /** Keep the timeline touchable while collapsing its date labels to one measured row. */
    static int coverTimelineHeightPx(int measuredPx, int touchFloorPx) {
        return Math.max(Math.max(0, measuredPx), Math.max(0, touchFloorPx));
    }

    /** Keep the first date visible when the cover timeline has room for only one short label. */
    static String compactTimelineLabel(String dateLabel) {
        return dateLabel == null || dateLabel.isEmpty() ? "Timeline" : dateLabel;
    }

    /** Reserve the right side for the Notes tab, leaving a readable ellipsized masthead. */
    static int coverMastheadMaxWidthPx(int screenWidthPx, int tabWidthPx, int sideMarginPx) {
        return Math.max(0, screenWidthPx - Math.max(0, tabWidthPx) - 2 * Math.max(0, sideMarginPx));
    }

    /** The list scrolls inside one third of the measured room left after cover controls. */
    static int coverListHeightPx(int availableBodyPx, int measuredChromePx,
                                 int measuredRowsPx, int measuredRowPx) {
        int remaining = Math.max(0, availableBodyPx - Math.max(0, measuredChromePx));
        int budget = Math.max(Math.max(0, measuredRowPx), remaining / 3);
        return Math.min(Math.max(0, measuredRowsPx), Math.min(remaining, budget));
    }

    /** Inner sheet height needed for measured controls, three note rows, and editor lines. */
    static int innerOpenHeightPx(int availablePx, int collapsedPx, int measuredChromePx,
                                 int measuredRowPx, int measuredEditorLinePx, int lineCount) {
        int rows = Math.max(0, measuredRowPx) * 3;
        int editor = Math.max(0, measuredEditorLinePx) * Math.max(8, lineCount);
        return Math.min(Math.max(collapsedPx, availablePx),
                Math.max(collapsedPx, measuredChromePx + rows + editor));
    }

    /** Inner note rows stay within three measured rows and scroll when more notes exist. */
    static int innerListHeightPx(int availableBodyPx, int measuredChromePx,
                                 int measuredRowsPx, int measuredRowPx) {
        int remaining = Math.max(0, availableBodyPx - Math.max(0, measuredChromePx));
        int cap = Math.max(0, measuredRowPx) * 3;
        return Math.min(Math.max(0, measuredRowsPx), Math.min(remaining, cap));
    }

    static boolean openFullHeight(State state) {
        return state != State.COLLAPSED;
    }

    /**
     * The Summary / Notes dock steps aside (INVISIBLE: not drawn, no touches, not read by
     * TalkBack; its reserve stays, so the page does not jump) while words are being typed
     * outside it: the editor layer is showing (open or closing), or the ask field has focus
     * with a keyboard up (on screen or a hardware one). Same rule on the inner and cover
     * screens. Typing in Notes itself keeps the dock: the ask field is not focused then.
     */
    static boolean dockStepsAside(boolean editorLayerShowing, boolean askFocused,
                                  boolean imeVisible, boolean hardKeyboard) {
        return editorLayerShowing || (askFocused && (imeVisible || hardKeyboard));
    }

    /**
     * Whether the dock is hidden (INVISIBLE: not drawn, takes no touches or focus, not read
     * by TalkBack). A pairing request's prompt shares the dock's root and the dock is brought
     * to the front of it, so while the prompt shows the dock is hidden whatever else is true;
     * Allow / Not now must never sit under the Notes handle or the Summary strip. When the
     * prompt goes, the dock returns by the typing rule (dockStepsAside, applied inside dockHidden).
     */
    static boolean dockHidden(boolean pairingShowing, boolean editorLayerShowing,
                              boolean askFocused, boolean imeVisible, boolean hardKeyboard) {
        return pairingShowing
                || dockStepsAside(editorLayerShowing, askFocused, imeVisible, hardKeyboard);
    }

    /** Extra bottom inset so the tab stays above the system gesture area. */
    static int dockInset(int systemBarBottom, int gestureBottom, int imeBottom) {
        int bottom = Math.max(systemBarBottom, imeBottom);
        return Math.max(bottom, Math.max(0, gestureBottom));
    }
}
