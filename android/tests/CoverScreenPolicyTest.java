package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CoverScreenPolicyTest {
    private static final List<String> ORDER =
            Arrays.asList("phone", "gpu", "m1", "m2", "m3", "m4", "g1", "g2", "g3");

    public static void main(String[] args) {
        mode();
        largerSecondaryDisplayKeepsCoverBudget();
        priorities();
        selection();
        stability();
        labels();
        sizes();
        retrySizes();
        space();
        foldedStopBudget();
        retryReveal();
        stoppedRetryWinsOverPageAnchor();
        headline();
        scoreboardFit();
        System.out.println("CoverScreenPolicyTest: OK");
    }

    private static CoverScreenPolicy.Mode pageMode(int width, int height) {
        return pageMode(width, height, false);
    }

    private static CoverScreenPolicy.Mode pageMode(int width, int height, boolean onSecondaryDisplay) {
        return FormFactorLayoutPolicy.pageMode(DeviceProfile.identify(width, height, 1f, 1f,
                DeviceProfile.Posture.UNKNOWN, null, false, onSecondaryDisplay));
    }

    private static void mode() {
        // Flip 6 cover: 748x720 px at 320 dpi.
        eq(CoverScreenPolicy.Mode.COVER, pageMode(374, 360));
        eq(CoverScreenPolicy.Mode.COVER, pageMode(360, 374));
        // Flip 6 inner: 1080x2640 px at 420 dpi.
        eq(CoverScreenPolicy.Mode.FULL, pageMode(411, 1006));
        CoverScreenPolicy.Mode landscape = pageMode(1006, 411);
        eq(CoverScreenPolicy.Mode.WIDE, landscape);
        check(!CoverScreenPolicy.cover(landscape));
        // Smaller inner viewport in both orientations.
        eq(CoverScreenPolicy.Mode.FULL, pageMode(360, 880));
        CoverScreenPolicy.Mode smallerLandscape = pageMode(880, 360);
        eq(CoverScreenPolicy.Mode.WIDE, smallerLandscape);
        check(!CoverScreenPolicy.cover(smallerLandscape));
        eq(CoverScreenPolicy.Mode.FULL, pageMode(1200, 800));
        // Inner screen in a short split window: compact, never the cover layout.
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(360, 520));
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(360, 440));
        eq(CoverScreenPolicy.Mode.COVER, pageMode(400, 400));
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(401, 400));
        // Undefined sizes (0) never pick the cover.
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(0, 0));
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(0, 0, true));
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(300, 1000));
        eq(CoverScreenPolicy.Mode.COMPACT, pageMode(420, 560));
        eq(CoverScreenPolicy.Mode.FULL, pageMode(960, 1200, true));
        check(CoverScreenPolicy.cover(CoverScreenPolicy.Mode.COVER));
        check(!CoverScreenPolicy.cover(CoverScreenPolicy.Mode.COMPACT));
        check(CoverScreenPolicy.needsRecreate(CoverScreenPolicy.Mode.FULL, CoverScreenPolicy.Mode.COVER));
        check(!CoverScreenPolicy.needsRecreate(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.Mode.COVER));
    }

    private static void largerSecondaryDisplayKeepsCoverBudget() {
        DeviceProfile profile = DeviceProfile.identify(420, 560, 1f, 1f,
                DeviceProfile.Posture.UNKNOWN, null, false, true);
        eq(CoverScreenPolicy.Mode.COVER, FormFactorLayoutPolicy.pageMode(profile));
        FormFactorLayoutPolicy.Result budget = FormFactorLayoutPolicy.resolve(profile, 520);
        eq(FormFactorLayoutPolicy.Layout.COVER_LEDGER, budget.layout);
        eq(5, budget.rowBudget);
    }

    private static void headline() {
        check(CoverScreenPolicy.showNewQuestion(true, false, "old", "new", false));
        check(CoverScreenPolicy.showNewQuestion(true, false, "same", "same", true));
        check(!CoverScreenPolicy.showNewQuestion(true, false, "same", "same", false));
        check(!CoverScreenPolicy.showNewQuestion(true, true, "", "same", false));
        check(!CoverScreenPolicy.showNewQuestion(false, false, "old", "new", true));
        check(!CoverScreenPolicy.showNewQuestion(true, false, "old", "", true));
    }

    private static void scoreboardFit() {
        eq(3, CoverScreenPolicy.scoreboardRows(180, 48, 10));
        eq(2, CoverScreenPolicy.scoreboardRows(180, 48, 15));
        eq(1, CoverScreenPolicy.scoreboardRows(47, 48, 10));
        eq(1, CoverScreenPolicy.scoreboardRows(0, 48, 10));
        eq(1, CoverScreenPolicy.scoreboardRows(-40, 48, 15));
        eq(0, CoverScreenPolicy.scoreboardRows(180, 0, 10));
    }

    private static void priorities() {
        for (String live : new String[]{"answering", "loading", "queued", "waiting"}) {
            eq(0, CoverScreenPolicy.priority(live));
        }
        eq(1, CoverScreenPolicy.priority("paused"));
        eq(2, CoverScreenPolicy.priority("failed"));
        eq(3, CoverScreenPolicy.priority("done"));
        eq(4, CoverScreenPolicy.priority(""));
        eq(4, CoverScreenPolicy.priority(null));
        eq(4, CoverScreenPolicy.priority("cancelled"));
    }

    private static void selection() {
        eq(1, CoverScreenPolicy.MAX_PANES);
        // Nothing asked yet: the first three in newspaper order, one phone and one computer guaranteed.
        eq(Arrays.asList("phone", "gpu", "m1"), CoverScreenPolicy.visiblePanes(
                ORDER, states(), new ArrayList<>(), 3));
        // Busy phone models would crowd out the computer pane; it still stays.
        Map<String, String> busy = states("phone", "answering", "m1", "answering",
                "m2", "answering", "m3", "answering", "gpu", "done");
        eq(Arrays.asList("phone", "gpu", "m1"), CoverScreenPolicy.visiblePanes(
                ORDER, busy, new ArrayList<>(), 3));
        // Cable pulled: three computer panes frozen, phone panes live. Best of each side plus one more.
        Map<String, String> pulled = states("phone", "answering", "m1", "answering",
                "gpu", "paused", "g1", "paused", "g2", "paused");
        eq(Arrays.asList("phone", "gpu", "m1"), CoverScreenPolicy.visiblePanes(
                ORDER, pulled, new ArrayList<>(), 3));
        // An extra computer lane that is live beats a finished lane for the third slot.
        Map<String, String> mix = states("phone", "done", "gpu", "done", "m1", "done",
                "g2", "answering");
        eq(Arrays.asList("phone", "gpu", "g2"), CoverScreenPolicy.visiblePanes(
                ORDER, mix, new ArrayList<>(), 3));
        // Only phone lanes exist: no computer pane to keep, three phone panes.
        eq(Arrays.asList("phone", "m1", "m2"), CoverScreenPolicy.visiblePanes(
                Arrays.asList("phone", "m1", "m2", "m3"), states("m2", "answering"),
                new ArrayList<>(), 3));
        // One cover card shows the most active answer from either device.
        eq(Arrays.asList("m2"), CoverScreenPolicy.visiblePanes(
                ORDER, states("m2", "answering"), new ArrayList<>(), 1));
        eq(Arrays.asList("gpu"), CoverScreenPolicy.visiblePanes(
                ORDER, states("phone", "done", "gpu", "answering"),
                new ArrayList<>(), CoverScreenPolicy.MAX_PANES));
        eq(Arrays.asList("gpu"), CoverScreenPolicy.visiblePanes(
                ORDER, states("phone", "answering", "gpu", "answering"),
                Arrays.asList("phone"), CoverScreenPolicy.MAX_PANES));
        eq(Arrays.asList("phone"), CoverScreenPolicy.visiblePanes(
                ORDER, states("phone", "answering", "gpu", "waiting"),
                Arrays.asList("phone"), CoverScreenPolicy.MAX_PANES));
        List<String> stopped = CoverScreenPolicy.visiblePanes(
                ORDER, states("phone", "cancelled", "gpu", "cancelled"),
                Arrays.asList("phone"), CoverScreenPolicy.MAX_PANES);
        eq(Arrays.asList("phone"), stopped);
        eq(Arrays.asList("phone", "gpu"), CoverScreenPolicy.visiblePanes(
                Arrays.asList("phone", "gpu"), states(), new ArrayList<>(), 3));
        try {
            CoverScreenPolicy.visiblePanes(ORDER, states(), new ArrayList<>(), 0);
            throw new AssertionError("max 0 accepted");
        } catch (IllegalArgumentException expected) {}
        eq(6, CoverScreenPolicy.hiddenCount(9, 3));
        eq(0, CoverScreenPolicy.hiddenCount(2, 3));
    }

    private static void stability() {
        // A pane already on screen keeps its slot over an equally active newcomer.
        Map<String, String> tie = states("phone", "answering", "m1", "answering", "m2", "answering",
                "gpu", "answering");
        List<String> shown = Arrays.asList("phone", "gpu", "m2");
        eq(shown, CoverScreenPolicy.visiblePanes(ORDER, tie, shown, 3));
        // A strictly more active newcomer does replace a done pane.
        Map<String, String> later = states("phone", "answering", "m2", "done", "gpu", "answering",
                "m3", "answering");
        eq(Arrays.asList("phone", "gpu", "m3"), CoverScreenPolicy.visiblePanes(
                ORDER, later, shown, 3));
        check(!CoverScreenPolicy.shouldRearrange(shown, shown, false));
        check(CoverScreenPolicy.shouldRearrange(shown, Arrays.asList("phone", "gpu", "m3"), false));
        check(!CoverScreenPolicy.shouldRearrange(shown, Arrays.asList("phone", "gpu", "m3"), true));
    }

    private static void labels() {
        eq("LIVE", CoverScreenPolicy.indicator("answering"));
        eq("WAITING", CoverScreenPolicy.indicator("queued"));
        eq("PAUSED", CoverScreenPolicy.indicator("paused"));
        eq("DONE", CoverScreenPolicy.indicator("done"));
        eq("FAILED", CoverScreenPolicy.indicator("failed"));
        eq("STOPPED", CoverScreenPolicy.indicator("cancelled"));
        eq("", CoverScreenPolicy.indicator(""));
        eq("", CoverScreenPolicy.indicator(null));
        eq("paused", CoverScreenPolicy.visibleState("Paused · plug the cable back in"));
        eq("answering", CoverScreenPolicy.visibleState("Streaming…"));
        eq("waiting", CoverScreenPolicy.visibleState("Checking…"));
        eq("", CoverScreenPolicy.visibleState("Showing the last answer"));
        eq("done", CoverScreenPolicy.visibleState("Done · 2.1 s"));
        eq("cancelled", CoverScreenPolicy.visibleState("Stopped"));
        eq("cancelled", CoverScreenPolicy.visibleState("Stopped · 1.2 s"));
        eq("failed", CoverScreenPolicy.visibleState("Could not finish. Try again."));
        eq("failed", CoverScreenPolicy.visibleState("Paused — stuck"));
        eq("", CoverScreenPolicy.visibleState("Ready"));
        eq("", CoverScreenPolicy.visibleState("Not connected"));
        eq("", CoverScreenPolicy.visibleState("Not ready"));
        check(CoverScreenPolicy.invertIndicator("paused"));
        check(!CoverScreenPolicy.invertIndicator("answering"));
        eq("Computer GPU · PAUSED", CoverScreenPolicy.kicker("g1", "paused"));
        eq("PHONE · LIVE", CoverScreenPolicy.kicker("m1", "answering"));
        eq("Computer GPU", CoverScreenPolicy.kicker("gpu", ""));
        eq("", CoverScreenPolicy.moreLabel(0));
        eq("", CoverScreenPolicy.moreLabel(-1));
        eq("+1 more model · open the phone", CoverScreenPolicy.moreLabel(1));
        eq("+6 more models · open the phone", CoverScreenPolicy.moreLabel(6));
        check(!CoverScreenPolicy.userBusy(false, false, 10_000, 5_000));
        check(CoverScreenPolicy.userBusy(true, false, 10_000, 0));
        check(CoverScreenPolicy.userBusy(false, true, 10_000, 0));
        check(CoverScreenPolicy.userBusy(false, false, 6_999, 5_000));
        check(!CoverScreenPolicy.userBusy(false, false, 8_000, 5_000));
    }

    private static void sizes() {
        eq(40, CoverScreenPolicy.mastheadDp(false));
        eq(0, CoverScreenPolicy.mastheadDp(true));
        eq(52, CoverScreenPolicy.composerRowDp(false));
        eq(48, CoverScreenPolicy.composerRowDp(true));
        check(CoverScreenPolicy.composerRowDp(false) >= CoverScreenPolicy.MIN_ACTION_ROW_DP);
        check(CoverScreenPolicy.composerRowDp(true) >= CoverScreenPolicy.MIN_ACTION_ROW_DP);
        // The keyboard row matches the compact layout's touch target size.
        check(CoverScreenPolicy.MASTHEAD_DP < CoverLayoutPolicy.MASTHEAD_DP);
        check(CoverScreenPolicy.COMPOSER_ROW_DP < CoverLayoutPolicy.COMPOSER_ROW_DP);
        check(CoverScreenPolicy.KEYBOARD_COMPOSER_ROW_DP
                == CoverLayoutPolicy.KEYBOARD_COMPOSER_ROW_DP);
        eq(32, CoverScreenPolicy.keepHeadlineVisible(120, 0, 32, true, true));
        eq(32, CoverScreenPolicy.keepHeadlineVisible(120, 32, 32, true, true));
        eq(10, CoverScreenPolicy.keepHeadlineVisible(10, 0, 32, true, true));
        eq(0, CoverScreenPolicy.keepHeadlineVisible(0, 0, 32, true, true));
        eq(120, CoverScreenPolicy.keepHeadlineVisible(120, 0, 32, false, true));
        eq(120, CoverScreenPolicy.keepHeadlineVisible(120, 0, 32, true, false));
        eq(0, CoverScreenPolicy.keepHeadlineVisible(-4, 0, 32, true, true));
        // A reader scrolled past the headline is not pulled back up on the next snapshot.
        eq(120, CoverScreenPolicy.keepHeadlineVisible(120, 120, 32, true, true));
        eq(140, CoverScreenPolicy.keepHeadlineVisible(140, 120, 32, true, true));
        check(CoverScreenPolicy.notesOpenFullHeight(true, NotesSheet.State.FULL));
        check(CoverScreenPolicy.notesOpenFullHeight(true, NotesSheet.State.HALF));
        check(!CoverScreenPolicy.notesOpenFullHeight(true, NotesSheet.State.COLLAPSED));
        check(!CoverScreenPolicy.notesOpenFullHeight(false, NotesSheet.State.FULL));
        check(CoverScreenPolicy.hideSummaryForNotes(true, NotesSheet.State.FULL));
        check(!CoverScreenPolicy.hideSummaryForNotes(false, NotesSheet.State.FULL));
        check(!CoverScreenPolicy.hideSummaryForNotes(true, NotesSheet.State.COLLAPSED));
    }

    private static void retrySizes() {
        eq(48, CoverScreenPolicy.MIN_ACTION_ROW_DP);
        eq(52, CoverScreenPolicy.COVER_RETRY_MIN_DP);
        for (CoverScreenPolicy.Mode mode : CoverScreenPolicy.Mode.values()) {
            boolean cover = CoverScreenPolicy.cover(mode);
            eq(cover ? Space.M : Space.S,
                    CoverScreenPolicy.laneRetryVerticalPaddingDp(cover));
            eq(cover ? CoverScreenPolicy.COVER_RETRY_MIN_DP
                            : CoverScreenPolicy.MIN_ACTION_ROW_DP,
                    CoverScreenPolicy.laneRetryMinHeightDp(cover));
        }
    }

    private static void space() {
        // Synthetic space budgets include the action row and the first status line.
        int essential = 120;
        int secondLine = 24;
        int heatLine = 30;
        CoverScreenPolicy.Chrome tight = CoverScreenPolicy.chromeForSpace(
                130, essential, secondLine, heatLine);
        eq(1, tight.statusLines);
        check(!tight.heat);

        // A second line appears first; heat follows only when both fit.
        CoverScreenPolicy.Chrome second = CoverScreenPolicy.chromeForSpace(
                144, essential, secondLine, heatLine);
        eq(2, second.statusLines);
        check(!second.heat);
        CoverScreenPolicy.Chrome almost = CoverScreenPolicy.chromeForSpace(
                173, essential, secondLine, heatLine);
        eq(2, almost.statusLines);
        check(!almost.heat);
        CoverScreenPolicy.Chrome roomy = CoverScreenPolicy.chromeForSpace(
                174, essential, secondLine, heatLine);
        eq(2, roomy.statusLines);
        check(roomy.heat);

        // The decision has no memory of a previous compact layout: detail and heat recover.
        CoverScreenPolicy.Chrome tightAgain = CoverScreenPolicy.chromeForSpace(
                130, essential, secondLine, heatLine);
        eq(1, tightAgain.statusLines);
        check(!tightAgain.heat);
        CoverScreenPolicy.Chrome recovered = CoverScreenPolicy.chromeForSpace(
                174, essential, secondLine, heatLine);
        eq(2, recovered.statusLines);
        check(recovered.heat);

        CoverScreenPolicy.Chrome noReading = CoverScreenPolicy.chromeForSpace(
                144, essential, secondLine, 0);
        eq(2, noReading.statusLines);
        check(!noReading.heat);
        CoverScreenPolicy.Chrome oneLineText = CoverScreenPolicy.chromeForSpace(
                150, essential, 0, heatLine);
        eq(1, oneLineText.statusLines);
        check(oneLineText.heat);
        CoverScreenPolicy.Chrome tallStatus = CoverScreenPolicy.chromeForSpace(
                144, essential, 50, heatLine);
        eq(1, tallStatus.statusLines);
        check(!tallStatus.heat);
    }

    private static void foldedStopBudget() {
        int height = 720;
        int inset = 84;
        int chrome = 410;
        int masthead = 129;
        int density = 2;
        // Synthetic px budget: a 720 px cover whose full masthead leaves no room for Retry.
        eq(LaneCardLayout.MIN_LANE_DP, CoverScreenPolicy.resultsMinDp(false));
        eq(CoverScreenPolicy.LANE_WITH_RETRY_MIN_DP, CoverScreenPolicy.resultsMinDp(true));
        LaneHealth health = new LaneHealth();
        LaneHealth.Verdict stopped = health.observe("phone", "stopped", "cancelled",
                null, 0, "Question", true, 0);
        eq(LaneHealth.Status.CANCELLED, stopped.status);
        check(stopped.retryVisible);
        int plainLane = density * CoverScreenPolicy.resultsMinDp(false);
        int minLane = density * CoverScreenPolicy.resultsMinDp(stopped.retryVisible);
        int notes = density * NotesSheet.TAB_TOUCH_DP;
        int summaryMin = density * NotesSheet.SUMMARY_MIN_DP;
        int summaryMax = density * NotesSheet.SUMMARY_MAX_COVER_DP;
        int available = height - inset;
        check(!CoverScreenPolicy.compactMastheadForLane(available, chrome, plainLane));
        check(CoverScreenPolicy.compactMastheadForLane(available, chrome, minLane));
        // Cover (density 2): a wrapped large-font device band taller than the lane left under
        // the full masthead must switch the cover to its compact masthead.
        check(!CoverScreenPolicy.compactMastheadForLane(available, chrome, plainLane));
        check(CoverScreenPolicy.compactMastheadForLane(available, chrome,
                CoverScreenPolicy.laneMinWithDeviceBand(plainLane, available - chrome + 1)));
        // A band that fits in that lane changes nothing.
        check(!CoverScreenPolicy.compactMastheadForLane(available, chrome,
                CoverScreenPolicy.laneMinWithDeviceBand(plainLane, available - chrome)));
        eq(plainLane, CoverScreenPolicy.laneMinWithDeviceBand(plainLane, plainLane - 1));
        // No band (inner screen, or band hidden) keeps the existing lane minimum.
        eq(plainLane, CoverScreenPolicy.laneMinWithDeviceBand(plainLane, 0));
        eq(plainLane, CoverScreenPolicy.laneMinWithDeviceBand(plainLane, -5));

        int compactChrome = chrome - masthead;
        eq(0, CoverScreenPolicy.pinnedSummaryHeight(
                available, compactChrome, minLane, notes, summaryMin, summaryMax));
        eq(summaryMax, CoverScreenPolicy.summaryCapPx(-1, summaryMin, summaryMax, true));
        eq(summaryMax, CoverScreenPolicy.summaryCapPx(0, summaryMin, summaryMax, false));
        eq(summaryMin, CoverScreenPolicy.summaryCapPx(0, summaryMin, summaryMax, true));
        eq(summaryMin + 1, CoverScreenPolicy.summaryCapPx(
                summaryMin + 1, summaryMin, summaryMax, true));
        check(CoverScreenPolicy.inlineDock(0, false, false));
        check(!CoverScreenPolicy.inlineDock(0, true, false));
        check(!CoverScreenPolicy.inlineDock(summaryMin, false, false));
        check(!CoverScreenPolicy.inlineDock(0, false, true));

        int resultsHeight = available - compactChrome;
        int viewport = CoverScreenPolicy.retryRevealViewportHeight(resultsHeight,
                resultsHeight - notes - summaryMin);
        int retryHeight = density * CoverScreenPolicy.COVER_RETRY_MIN_DP;
        check(viewport >= retryHeight);
        int retryTop = 360;
        int retryBottom = retryTop + retryHeight;
        int scrollTop = CoverScreenPolicy.retryScrollTop(100, 220,
                retryBottom, retryBottom + 36, viewport);
        check(scrollTop <= retryTop && retryBottom <= scrollTop + viewport);
        check(!CoverScreenPolicy.inlineDock(0, true, true));

        // The dock covers a stopped lane only while the measured Retry fits above it.
        int fitChrome = available - notes - summaryMin - retryHeight;
        check(CoverScreenPolicy.retryFitsAboveDock(
                available, fitChrome, notes, summaryMin, retryHeight));
        check(!CoverScreenPolicy.retryFitsAboveDock(
                available, fitChrome + 1, notes, summaryMin, retryHeight));
        // Larger text makes Retry taller than its minimum.
        check(!CoverScreenPolicy.retryFitsAboveDock(
                available, fitChrome, notes, summaryMin, retryHeight + 1));
        // A 150 dp results viewport leaves 46 dp above the 48 dp tab and 56 dp Summary.
        int shortChrome = available - density * 150;
        boolean fits = CoverScreenPolicy.retryFitsAboveDock(
                available, shortChrome, notes, summaryMin, retryHeight);
        check(!fits);
        check(CoverScreenPolicy.inlineDock(0, false, fits));
        eq(summaryMax, CoverScreenPolicy.summaryCapPx(0, summaryMin, summaryMax, fits));

        // Summary shrinks to its usable minimum and recovers to the existing cap.
        int plainBudget = compactChrome + plainLane + notes + summaryMin;
        eq(summaryMin, CoverScreenPolicy.pinnedSummaryHeight(
                plainBudget, compactChrome, plainLane, notes, summaryMin, summaryMax));
        eq(0, CoverScreenPolicy.pinnedSummaryHeight(
                plainBudget, compactChrome, minLane, notes, summaryMin, summaryMax));
        int minimumBudget = compactChrome + minLane + notes + summaryMin;
        eq(0, CoverScreenPolicy.pinnedSummaryHeight(
                minimumBudget - 1, compactChrome, minLane, notes, summaryMin, summaryMax));
        eq(summaryMin, CoverScreenPolicy.pinnedSummaryHeight(
                minimumBudget, compactChrome, minLane, notes, summaryMin, summaryMax));
        eq(summaryMin + 1, CoverScreenPolicy.pinnedSummaryHeight(
                minimumBudget + 1, compactChrome, minLane, notes, summaryMin, summaryMax));
        eq(summaryMax, CoverScreenPolicy.pinnedSummaryHeight(
                compactChrome + minLane + notes + summaryMax,
                compactChrome, minLane, notes, summaryMin, summaryMax));
    }

    private static void retryReveal() {
        // Synthetic view offsets: use the card top when it fits, then give up its heading.
        eq(100, CoverScreenPolicy.retryScrollTop(100, 220, 420, 460, 360));
        eq(148, CoverScreenPolicy.retryScrollTop(100, 220, 420, 460, 312));
        eq(220, CoverScreenPolicy.retryScrollTop(100, 220, 420, 460, 240));

        // A short viewport must show the whole button even if the state row scrolls away.
        int retryTop = 360;
        int retryBottom = 420;
        int viewport = 140;
        int scrollTop = CoverScreenPolicy.retryScrollTop(100, 220, retryBottom, 460, viewport);
        check(scrollTop > 220);
        check(scrollTop <= retryTop);
        check(scrollTop + viewport >= retryBottom);
        check(CoverScreenPolicy.keepRetryRevealPending(
                scrollTop <= retryTop && retryBottom <= scrollTop + viewport, true, true));

        // Synthetic offsets: open Notes leaves less room than the Retry button needs.
        int openViewport = CoverScreenPolicy.retryRevealViewportHeight(viewport, 40);
        check(scrollTop + openViewport < retryBottom);
        check(openViewport < retryBottom - retryTop);
        eq(0, CoverScreenPolicy.retryRevealViewportHeight(viewport, -20));
        // After the overlay moves below results, the pending reveal can show all of Retry.
        int closedViewport = CoverScreenPolicy.retryRevealViewportHeight(viewport, 160);
        eq(viewport, closedViewport);
        check(scrollTop + closedViewport >= retryBottom);

        check(CoverScreenPolicy.keepRetryRevealPending(false, true, false));
        check(!CoverScreenPolicy.keepRetryRevealPending(
                scrollTop <= retryTop && retryBottom <= scrollTop + viewport, true, false));
        check(!CoverScreenPolicy.keepRetryRevealPending(false, false, false));
    }

    private static void stoppedRetryWinsOverPageAnchor() {
        int viewport = 312;
        int previewBottom = 460;
        int revealed = CoverScreenPolicy.retryScrollTop(100, 220, 420, previewBottom, viewport);
        int restored = CoverScreenPolicy.keepHeadlineVisible(revealed, 0, 32, true, true);
        check(restored + viewport < previewBottom);
        check(revealed + viewport >= previewBottom);

        // The cancelled answer stays active after the pending reveal has been consumed.
        check(!CoverScreenPolicy.allowPageAnchorRestore(true, true, false));
        check(!CoverScreenPolicy.allowPageAnchorRestore(true, false, true));
        check(CoverScreenPolicy.allowPageAnchorRestore(true, false, false));
        check(CoverScreenPolicy.allowPageAnchorRestore(false, true, false));
    }

    private static Map<String, String> states(String... pairs) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put(pairs[i], pairs[i + 1]);
        return result;
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
