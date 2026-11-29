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
        priorities();
        selection();
        stability();
        labels();
        sizes();
        headlineRestore();
        answerFit();
        largeTextShortAnswerRest();
        restFrameHold();
        retrySizes();
        space();
        System.out.println("CoverScreenPolicyTest: OK");
    }

    private static void mode() {
        // Flip 6 cover: 748x720 px at 320 dpi.
        eq(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.select(374, 360, 1));
        eq(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.select(374, 360, 0));
        eq(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.select(360, 374, 1));
        // Flip 6 inner: 1080x2640 px at 420 dpi.
        eq(CoverScreenPolicy.Mode.FULL, CoverScreenPolicy.select(411, 1006, 0));
        CoverScreenPolicy.Mode landscape = CoverScreenPolicy.select(1006, 411, 0);
        eq(CoverScreenPolicy.Mode.WIDE, landscape);
        check(!CoverScreenPolicy.cover(landscape));
        // Smaller inner viewport in both orientations.
        eq(CoverScreenPolicy.Mode.FULL, CoverScreenPolicy.select(360, 880, 0));
        CoverScreenPolicy.Mode smallerLandscape = CoverScreenPolicy.select(880, 360, 0);
        eq(CoverScreenPolicy.Mode.WIDE, smallerLandscape);
        check(!CoverScreenPolicy.cover(smallerLandscape));
        eq(CoverScreenPolicy.Mode.FULL, CoverScreenPolicy.select(1200, 800, 0));
        // Inner screen in a short split window: compact, never the cover layout.
        eq(CoverScreenPolicy.Mode.COMPACT, CoverScreenPolicy.select(360, 520, 0));
        eq(CoverScreenPolicy.Mode.COMPACT, CoverScreenPolicy.select(360, 440, 0));
        eq(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.select(400, 400, 0));
        eq(CoverScreenPolicy.Mode.COMPACT, CoverScreenPolicy.select(401, 400, 0));
        // Undefined sizes (0) never pick the cover.
        eq(CoverScreenPolicy.Mode.COMPACT, CoverScreenPolicy.select(0, 0, 0));
        eq(CoverScreenPolicy.Mode.COMPACT, CoverScreenPolicy.select(0, 0, 1));
        eq(CoverScreenPolicy.Mode.COMPACT, CoverScreenPolicy.select(300, 1000, 0));
        // A somewhat larger secondary display still counts, a big external monitor does not.
        eq(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.select(420, 560, 1));
        eq(CoverScreenPolicy.Mode.FULL, CoverScreenPolicy.select(960, 1200, 2));
        check(CoverScreenPolicy.cover(CoverScreenPolicy.Mode.COVER));
        check(!CoverScreenPolicy.cover(CoverScreenPolicy.Mode.COMPACT));
        check(CoverScreenPolicy.needsRecreate(CoverScreenPolicy.Mode.FULL, CoverScreenPolicy.Mode.COVER));
        check(CoverScreenPolicy.needsRecreate(CoverScreenPolicy.Mode.WIDE, CoverScreenPolicy.Mode.COVER));
        check(!CoverScreenPolicy.needsRecreate(CoverScreenPolicy.Mode.COVER, CoverScreenPolicy.Mode.COVER));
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
    }

    private static void headlineRestore() {
        // A restore from the resting position never pushes the headline off the top.
        eq(32, CoverScreenPolicy.keepHeadlineVisible(120, 32, 32, true, true, false));
        eq(32, CoverScreenPolicy.keepHeadlineVisible(120, 0, 32, true, true, false));
        eq(10, CoverScreenPolicy.keepHeadlineVisible(10, 10, 32, true, true, false));
        eq(0, CoverScreenPolicy.keepHeadlineVisible(0, 0, 32, true, true, false));
        eq(120, CoverScreenPolicy.keepHeadlineVisible(120, 0, 32, false, true, false));
        eq(120, CoverScreenPolicy.keepHeadlineVisible(120, 0, 32, true, false, false));
        eq(0, CoverScreenPolicy.keepHeadlineVisible(-4, 0, 32, true, true, false));
        // A reader scrolled into the answer is not pulled back by a refresh.
        eq(200, CoverScreenPolicy.keepHeadlineVisible(200, 200, 32, true, true, false));
        eq(230, CoverScreenPolicy.keepHeadlineVisible(230, 200, 32, true, true, false));
        // A new question in the same snapshot rests at its headline, from the top or from deep
        // in the last answer.
        eq(32, CoverScreenPolicy.keepHeadlineVisible(0, 0, 32, true, true, true));
        eq(32, CoverScreenPolicy.keepHeadlineVisible(400, 400, 32, true, true, true));
        eq(400, CoverScreenPolicy.keepHeadlineVisible(400, 400, 32, false, true, true));
    }

    private static void answerFit() {
        // Room under a resting headline: 300 viewport, answer 90 below the headline, 40 below
        // the answer, 16 padding.
        eq(154, CoverScreenPolicy.answerRoom(300, 32, 122, 40, 16));
        eq(154, CoverScreenPolicy.answerRoom(300, 0, 90, 40, 16));
        eq(-20, CoverScreenPolicy.answerRoom(100, 0, 90, 14, 16));
        // Whole answer lines by their rendered bottoms, a taller fallback line included.
        int[] bottoms = {34, 64, 94, 130, 160, 190};
        eq(3, CoverScreenPolicy.answerLines(129, bottoms.length, i -> bottoms[i]));
        eq(4, CoverScreenPolicy.answerLines(130, bottoms.length, i -> bottoms[i]));
        eq(6, CoverScreenPolicy.answerLines(500, bottoms.length, i -> bottoms[i]));
        // No room still shows the first line; the card opens the rest.
        eq(1, CoverScreenPolicy.answerLines(10, bottoms.length, i -> bottoms[i]));
        eq(1, CoverScreenPolicy.answerLines(-40, bottoms.length, i -> bottoms[i]));
        int largeTextRoom = CoverScreenPolicy.answerRoom(300, 32, 152, 40, 16);
        int[] largeTextBottoms = {51, 96, 141};
        eq(2, CoverScreenPolicy.answerLines(largeTextRoom, largeTextBottoms.length,
                i -> largeTextBottoms[i]));
    }

    private static void largeTextShortAnswerRest() {
        int viewport = 360;
        int headlineTop = 164;
        int answerTop = 310;
        int belowAnswer = 64;
        int answerPadding = 24;
        int[] lineBottoms = {52, 100, 148};
        int room = CoverScreenPolicy.answerRoom(viewport, headlineTop, answerTop,
                belowAnswer, answerPadding);
        int visibleLines = CoverScreenPolicy.answerLines(room, lineBottoms.length,
                i -> lineBottoms[i]);
        eq(2, visibleLines);
        int shortContent = answerTop + lineBottoms[visibleLines - 1]
                + belowAnswer + answerPadding;
        check(ScrollPolicy.maxScroll(shortContent, viewport, 0, 0) < headlineTop);
        int masthead = 80;
        int laidOutContent = Math.max(shortContent,
                CoverScreenPolicy.minimumContentHeight(headlineTop, viewport, masthead));
        int maxScroll = ScrollPolicy.maxScroll(laidOutContent, viewport, 0, 0);
        for (int previousScroll : new int[]{0, 420}) {
            int restored = PageScrollAnchor.adjust(previousScroll, answerTop,
                    answerTop, maxScroll);
            int target = CoverScreenPolicy.keepHeadlineVisible(restored, previousScroll,
                    headlineTop, true, true, true);
            eq(headlineTop, Math.min(target, maxScroll));
        }
        // Resting there collapses the masthead. The taller viewport must not clamp the scroll
        // back above the headline before the next layout, at any stage of the collapse.
        for (int collapsed : new int[]{0, 28, masthead}) {
            int grownViewport = viewport + collapsed;
            eq(laidOutContent, Math.max(shortContent, CoverScreenPolicy.minimumContentHeight(
                    headlineTop, grownViewport, masthead - collapsed)));
            check(ScrollPolicy.maxScroll(laidOutContent, grownViewport, 0, 0) >= headlineTop);
        }
        check(ScrollPolicy.maxScroll(Math.max(shortContent, headlineTop + viewport),
                viewport + masthead, 0, 0) < headlineTop);
        // A headline already at the top collapses nothing, so nothing extra scrolls.
        eq(viewport, CoverScreenPolicy.minimumContentHeight(0, viewport, masthead));
    }

    private static void restFrameHold() {
        int required = CoverScreenPolicy.minimumContentHeight(164, 360, 80);
        check(CoverScreenPolicy.awaitsScrollRange(required - 1, required, 0));
        check(!CoverScreenPolicy.awaitsScrollRange(required, required, 0));
        // Content that never reaches the range stops holding frames and the restore runs.
        int held = 0;
        while (CoverScreenPolicy.awaitsScrollRange(0, required, held)) held++;
        eq(CoverScreenPolicy.REST_LAYOUT_PASSES, held);
    }

    private static void retrySizes() {
        for (CoverScreenPolicy.Mode mode : CoverScreenPolicy.Mode.values()) {
            boolean cover = CoverScreenPolicy.cover(mode);
            eq(cover ? 12 : 8, CoverScreenPolicy.laneRetryVerticalPaddingDp(cover));
            eq(cover ? 52 : 48, CoverScreenPolicy.laneRetryMinHeightDp(cover));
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
