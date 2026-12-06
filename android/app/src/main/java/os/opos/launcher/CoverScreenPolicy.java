package os.opos.launcher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Host-testable decisions for the Galaxy Z Flip cover screen (748x720 px at 320 dpi, about
 * 374x360 dp). Nothing here touches Android classes.
 */
final class CoverScreenPolicy {
    enum Mode { FULL, COMPACT, COVER, WIDE }

    /** One full answer at a time; the rest are available when the phone is opened. */
    static final int MAX_PANES = 1;
    static final int MASTHEAD_DP = 40;
    static final int COMPOSER_ROW_DP = 52;
    static final int KEYBOARD_COMPOSER_ROW_DP = 48;
    static final int MIN_ACTION_ROW_DP = 48;
    /** Minimum height of a lane's Retry button on the cover screen. The inner screen uses MIN_ACTION_ROW_DP. */
    static final int COVER_RETRY_MIN_DP = MIN_ACTION_ROW_DP + Space.XS;
    static final int RETRY_TOP_MARGIN_DP = Space.S;
    static final int LANE_WITH_RETRY_MIN_DP =
            LaneCardLayout.MIN_LANE_DP + RETRY_TOP_MARGIN_DP + COVER_RETRY_MIN_DP;
    /** The cover masthead is a display mark sized for its short header. */
    static final int MASTHEAD_SP = 24;

    private CoverScreenPolicy() {}

    /**
     * Cover on a small non-default display (at most 600 dp on both sides), or on the default display
     * when both sides are at most 400 dp. A wide inner window keeps its own short-screen layout
     * instead of being treated like the cover. Undefined (zero) sizes never select the cover.
     */
    static Mode select(int widthDp, int heightDp, int displayId) {
        if (widthDp > 0 && heightDp > 0) {
            int longSide = Math.max(widthDp, heightDp);
            // Flex Window is display 1 on the Flip 6. On the default display only a window that is
            // small on both sides (the cover is 374x360 dp) counts, so an inner-screen split-screen
            // half (for example 360x440 dp) stays on the compact page.
            if (displayId != 0 && longSide <= 600) return Mode.COVER;
            if (displayId == 0 && widthDp <= 400 && heightDp <= 400) return Mode.COVER;
            if (widthDp >= DeviceLayoutPolicy.TWO_COLUMN_MIN_WIDTH_DP
                    && widthDp > heightDp && heightDp < 700) {
                return Mode.WIDE;
            }
        }
        return NewspaperLayoutDecision.compact(widthDp, heightDp) ? Mode.COMPACT : Mode.FULL;
    }

    static boolean cover(Mode mode) {
        return mode == Mode.COVER;
    }

    /** A configChanges callback only rebuilds the page when the layout family really changes. */
    static boolean needsRecreate(Mode applied, Mode now) {
        return applied != now;
    }

    /** Smaller values are more important. Live work first, then frozen, failed, done, idle. */
    static int priority(String state) {
        if (state == null) return 4;
        switch (state) {
            case "answering": case "loading": case "queued": case "waiting": return 0;
            case "paused": return 1;
            case "failed": return 2;
            case "done": return 3;
            default: return 4;
        }
    }

    /**
     * Picks up to {@code max} panes in their original newspaper order. With one slot, show the
     * most active answer from either device. With more room, the best phone and computer panes
     * are both kept; remaining slots go to active panes. A visible pane wins ties so the page
     * does not reshuffle under the reader.
     */
    static List<String> visiblePanes(List<String> order, Map<String, String> states,
                                     List<String> current, int max) {
        if (max < 1) throw new IllegalArgumentException("max must be at least 1");
        List<String> ranked = new ArrayList<>(order);
        ranked.sort(Comparator
                .comparingInt((String pane) -> priority(states.get(pane)))
                .thenComparingInt(pane -> max == 1 && "gpu".equals(pane)
                        && "answering".equals(states.get(pane)) ? 0 : 1)
                .thenComparingInt(pane -> current.contains(pane) ? 0 : 1)
                .thenComparingInt(order::indexOf));
        if (max == 1) {
            List<String> one = new ArrayList<>();
            if (!ranked.isEmpty()) one.add(ranked.get(0));
            return one;
        }
        List<String> chosen = new ArrayList<>();
        for (boolean pc : new boolean[]{false, true}) {
            for (String pane : ranked) {
                if (PaneKeys.pc(pane) == pc) {
                    if (chosen.size() < max) chosen.add(pane);
                    break;
                }
            }
        }
        for (String pane : ranked) {
            if (chosen.size() >= max) break;
            if (!chosen.contains(pane)) chosen.add(pane);
        }
        List<String> result = new ArrayList<>();
        for (String pane : order) if (chosen.contains(pane)) result.add(pane);
        return result;
    }

    static final long INTERACTION_GRACE_MS = 3000;

    /** Busy while a finger is down, an article dialog is open, or for a grace period after scrolling. */
    static boolean userBusy(boolean touching, boolean dialogOpen, long nowMs, long lastInteractionMs) {
        return touching || dialogOpen || nowMs - lastInteractionMs < INTERACTION_GRACE_MS;
    }

    /** Re-arranging while a reader holds or scrolls a pane would yank the text away. */
    static boolean shouldRearrange(List<String> shown, List<String> wanted, boolean userBusy) {
        return !userBusy && !shown.equals(wanted);
    }

    static int hiddenCount(int totalPanes, int shownPanes) {
        return Math.max(0, totalPanes - shownPanes);
    }

    /** Rows above an excerpt on the short cover page; keep a three row ledger when it fits. */
    static int scoreboardRows(int availablePx, int rowHeightPx, int fontScale) {
        if (rowHeightPx <= 0) return 0;
        int preferred = fontScale >= 15 ? 2 : 3;
        return Math.min(preferred, Math.max(1, availablePx / rowHeightPx));
    }

    static String moreLabel(int hidden) {
        if (hidden <= 0) return "";
        return "+" + hidden + (hidden == 1 ? " more model" : " more models")
                + " · open the phone";
    }

    /** Derive the cover badge from the words on the card, including offline and waiting paths. */
    static String visibleState(String words) {
        if (words == null) return "";
        String state = words.trim().toLowerCase(Locale.US);
        if (UiPalette.tone(state) == UiPalette.Tone.ERROR) return "failed";
        if (state.startsWith("paused")) return "paused";
        if (state.startsWith("streaming") || state.startsWith("answering")) return "answering";
        if (state.startsWith("done")) return "done";
        if (state.startsWith("stopped")) return "cancelled";
        if (state.startsWith("thinking") || state.startsWith("checking")
                || state.startsWith("waiting") || state.startsWith("loading")
                || state.startsWith("queued")) {
            return "waiting";
        }
        return "";
    }

    /** Short status word for the pane kicker. Empty means the pane has nothing to flag. */
    static String indicator(String state) {
        if (state == null) return "";
        switch (state) {
            case "answering": return "LIVE";
            case "loading": case "queued": case "waiting": return "WAITING";
            case "paused": return "PAUSED";
            case "done": return "DONE";
            case "failed": return "FAILED";
            case "cancelled": return "STOPPED";
            default: return "";
        }
    }

    /** Paused panes get an inverted chip (black on white) so a frozen pane reads at a glance. */
    static boolean invertIndicator(String state) {
        return "paused".equals(state);
    }

    static String kicker(String pane, String state) {
        String base = PaneKeys.kicker(pane);
        String word = indicator(state);
        return word.isEmpty() ? base : base + " · " + word;
    }

    static int composerRowDp(boolean keyboardVisible) {
        return keyboardVisible ? KEYBOARD_COMPOSER_ROW_DP : COMPOSER_ROW_DP;
    }

    static int composerRowDp(boolean keyboardVisible, boolean active) {
        return composerRowDp(keyboardVisible)
                + (active && !keyboardVisible ? 2 * (Space.S - Space.XS) : 0);
    }

    static int laneRetryVerticalPaddingDp(boolean cover) {
        return cover ? Space.M : Space.S;
    }

    static int laneRetryMinHeightDp(boolean cover) {
        return cover ? COVER_RETRY_MIN_DP : MIN_ACTION_ROW_DP;
    }

    static int resultsMinDp(boolean retryVisible) {
        return retryVisible ? LANE_WITH_RETRY_MIN_DP : LaneCardLayout.MIN_LANE_DP;
    }

    static boolean inlineDock(int pinnedSummaryPx, boolean notesOpen, boolean retryAboveDock) {
        return pinnedSummaryPx == 0 && !notesOpen && !retryAboveDock;
    }

    /** The collapsed dock may cover a stopped lane only while the whole Retry button fits above it. */
    static boolean retryFitsAboveDock(int availablePx, int chromePx, int notesPx,
                                      int summaryMinPx, int retryPx) {
        return availablePx - chromePx - notesPx - summaryMinPx >= retryPx;
    }

    static boolean allowPageAnchorRestore(boolean cover, boolean stoppedRetry,
                                          boolean focusedInlineDock) {
        return !cover || (!stoppedRetry && !focusedInlineDock);
    }

    static boolean compactMastheadForLane(int availablePx, int fullChromePx, int resultsMinPx) {
        return availablePx - fullChromePx < resultsMinPx;
    }

    /**
     * The device band is the first row of the results lane on the cover, so the lane must hold
     * at least the whole band before the full masthead may stay. At large font the band wraps
     * and grows; this switches the cover to its compact masthead instead of clipping the band.
     */
    static int laneMinWithDeviceBand(int resultsMinPx, int deviceBandPx) {
        return Math.max(resultsMinPx, Math.max(0, deviceBandPx));
    }

    /** Cover Notes opens to the measured available height so its editor is not clipped in half. */
    static boolean notesOpenFullHeight(boolean cover, NotesSheet.State state) {
        return cover && state != NotesSheet.State.COLLAPSED;
    }

    static boolean hideSummaryForNotes(boolean cover, NotesSheet.State state) {
        return cover && state != NotesSheet.State.COLLAPSED;
    }

    static boolean hideSummaryForOpenNotes(NotesSheet.State state) {
        return state != NotesSheet.State.COLLAPSED;
    }

    /** Summary shrinks to its readable minimum, then the whole dock becomes a scroll footer. */
    static int pinnedSummaryHeight(int availablePx, int chromePx, int resultsMinPx,
                                   int notesPx, int summaryMinPx, int summaryMaxPx) {
        int room = availablePx - chromePx - resultsMinPx - notesPx;
        return room < summaryMinPx ? 0 : Math.min(room, summaryMaxPx);
    }

    static int summaryCapPx(int pinnedSummaryPx, int minimumPx, int maximumPx,
                            boolean retryAboveDock) {
        if (pinnedSummaryPx > 0) return pinnedSummaryPx;
        return pinnedSummaryPx == 0 && retryAboveDock ? minimumPx : maximumPx;
    }

    /** The overlay dock covers everything below its top, measured from the results top. */
    static int retryRevealViewportHeight(int resultsHeight, int dockTop) {
        return Math.max(0, Math.min(resultsHeight, dockTop));
    }

    static boolean keepRetryRevealPending(boolean fullyVisible, boolean scrollMoved,
                                          boolean dockFocusPending) {
        return dockFocusPending || (!fullyVisible && scrollMoved);
    }

    /** Keep Retry in view even when the state row has to scroll off the top. */
    static int retryScrollTop(int cardTop, int stateTop, int retryBottom, int previewBottom,
                              int viewportHeight) {
        int preferredTop = Math.min(stateTop, Math.max(cardTop, previewBottom - viewportHeight));
        return Math.max(preferredTop, retryBottom - viewportHeight);
    }

    static final class Chrome {
        final int statusLines;
        final boolean heat;

        Chrome(int statusLines, boolean heat) {
            this.statusLines = statusLines;
            this.heat = heat;
        }
    }

    /** The action row and one live status line always stay; a second line takes priority over heat. */
    static Chrome chromeForSpace(int availablePx, int essentialPx, int statusExtraPx, int heatPx) {
        int free = Math.max(0, availablePx - essentialPx);
        int statusLines = statusExtraPx > 0 && free >= statusExtraPx ? 2 : 1;
        boolean heat = heatPx > 0 && free >= statusExtraPx + heatPx
                && (statusExtraPx == 0 || statusLines == 2);
        return new Chrome(statusLines, heat);
    }

    static int mastheadDp(boolean keyboardVisible) {
        return keyboardVisible ? 0 : MASTHEAD_DP;
    }

    static boolean showNewQuestion(boolean cover, boolean restoring, String previous,
                                   String current, boolean newRun) {
        return cover && !restoring && !current.isEmpty()
                && (newRun || !current.equals(previous));
    }

    /**
     * Caps {@code scrollY} at the headline's top on the cover so the headline stays in view.
     * A reader who was already past the headline ({@code readerScrollY}) keeps their place.
     */
    static int keepHeadlineVisible(int scrollY, int readerScrollY, int headlineTop,
                                   boolean cover, boolean headlineShown) {
        int y = Math.max(0, scrollY);
        if (!cover || !headlineShown || readerScrollY > headlineTop) return y;
        return Math.min(y, Math.max(0, headlineTop));
    }
}
