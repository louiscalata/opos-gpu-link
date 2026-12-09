package os.opos.launcher;

public final class NotesSheetTest {
    public static void main(String[] args) {
        check(NotesSheet.available(false));
        check(NotesSheet.available(true));
        equal(0, NotesSheet.noteCount(null));
        equal(0, NotesSheet.noteCount(""));
        equal(0, NotesSheet.noteCount("   \n  "));
        equal(1, NotesSheet.noteCount("A single note"));
        equal(2, NotesSheet.noteCount("First note\n\nSecond note"));
        equal(3, NotesSheet.noteCount("One\n\n\nTwo\n\nThree"));
        equal("NOTES", NotesSheet.tabLabel(0));
        equal("NOTES · 2", NotesSheet.tabLabel(2));
        equal(NotesSheet.State.HALF, NotesSheet.onTabTap(NotesSheet.State.COLLAPSED));
        equal(NotesSheet.State.COLLAPSED, NotesSheet.onTabTap(NotesSheet.State.HALF));
        equal(NotesSheet.State.COLLAPSED, NotesSheet.onTabTap(NotesSheet.State.FULL));
        equal(36, NotesSheet.height(NotesSheet.State.COLLAPSED, 36, 200, 400));
        equal(200, NotesSheet.height(NotesSheet.State.HALF, 36, 200, 400));
        equal(400, NotesSheet.height(NotesSheet.State.FULL, 36, 200, 400));
        equal(200, NotesSheet.halfHeight(400, 36));
        equal(400, NotesSheet.fullHeight(400, 36));
        equal(NotesSheet.State.COLLAPSED, NotesSheet.snap(40, 36, 200, 400, 0));
        equal(NotesSheet.State.HALF, NotesSheet.snap(180, 36, 200, 400, 0));
        equal(NotesSheet.State.FULL, NotesSheet.snap(360, 36, 200, 400, 0));
        equal(NotesSheet.State.HALF, NotesSheet.snap(36, 36, 200, 400, -800));
        equal(NotesSheet.State.FULL, NotesSheet.snap(200, 36, 200, 400, -800));
        equal(NotesSheet.State.HALF, NotesSheet.snap(400, 36, 200, 400, 800));
        equal(NotesSheet.State.COLLAPSED, NotesSheet.snap(200, 36, 200, 400, 800));
        equal("Saved to Notes", NotesSheet.CONFIRMATION);
        equal(36, NotesSheet.TAB_DP);
        equal(80, NotesSheet.dockInset(40, 80, 0));
        equal(100, NotesSheet.dockInset(40, 80, 100));
        equal(36, NotesSheet.TAB_DP);
        equal(56, NotesSheet.SUMMARY_MIN_DP);
        equal(48, NotesSheet.TAB_TOUCH_DP);
        equal(12, NotesSheet.TAB_SLOP_DP);
        equal(104, NotesSheet.CONTENT_BOTTOM_PAD_DP);
        equal(0, NotesSheet.contentBottomPad(0, 0));
        equal(92, NotesSheet.contentBottomPad(36, 56));
        equal(200, NotesSheet.contentBottomPad(120, 80));
        equal(8, NotesSheet.contentBottomPad(36, 56, 92, 8));
        equal(172, NotesSheet.contentBottomPad(200, 56, 92, 8));
        equal(72, NotesSheet.summaryMaxDp(true));
        equal(208, NotesSheet.summaryMaxDp(false));
        equal(104, NotesSheet.summaryMaxDp(false, true));
        equal(104, NotesSheet.summaryMaxDp(false, true, false));
        equal(140, NotesSheet.summaryMaxDp(false, true, true));
        equal(72, NotesSheet.summaryMaxDp(true, false, true));
        check(NotesSheet.summaryOpensFullPage(false));
        check(!NotesSheet.summaryOpensFullPage(true));
        equal(48, NotesSheet.summaryMinDp(true));
        equal(0, NotesSheet.collapsedTabHeightPx(
                CoverScreenPolicy.frontPageMode(880, 360) == CoverScreenPolicy.Mode.WIDE, 0, 48));
        equal(0, NotesSheet.collapsedTabHeightPx(
                CoverScreenPolicy.frontPageMode(1024, 419) == CoverScreenPolicy.Mode.WIDE, 0, 48));
        equal(48, NotesSheet.collapsedTabHeightPx(
                CoverScreenPolicy.frontPageMode(360, 880) == CoverScreenPolicy.Mode.WIDE, 0, 48));
        equal(48, NotesSheet.collapsedTabHeightPx(
                CoverScreenPolicy.frontPageMode(374, 360) == CoverScreenPolicy.Mode.WIDE, 0, 48));
        equal(0, NotesSheet.collapsedTabHeightPx(true, 72, 48));
        equal(48, NotesSheet.collapsedTabHeightPx(false, 0, 48));
        equal(48, NotesSheet.collapsedTabHeightPx(false, 36, 48));
        equal(72, NotesSheet.collapsedTabHeightPx(false, 72, 48));
        equal(56, NotesSheet.summaryMinDp(false));
        // Summary body: whole lines only. Six 30 px lines (180 px) in a 100 px budget show 3;
        // the heading counts the other 3.
        int[] lines = {30, 60, 90, 120, 150, 180};
        equal(3, NotesSheet.summaryVisibleLines(180, lines, 100));
        equal(6, NotesSheet.summaryVisibleLines(180, lines, 180));
        // Only the text's bottom padding is past the budget: every line still shows whole.
        equal(6, NotesSheet.summaryVisibleLines(184, lines, 180));
        // A budget under one line still shows the first line whole; it never cuts it.
        equal(1, NotesSheet.summaryVisibleLines(180, lines, 20));
        // The heading counts the lines below the scrolled view: 3 at the top, none at the end.
        equal(3, NotesSheet.summaryLinesBelow(lines, 90));
        equal(1, NotesSheet.summaryLinesBelow(lines, 150));
        equal(0, NotesSheet.summaryLinesBelow(lines, 180));
        // Louis 2026-11-28: the Notes handle and Summary were drawn over typed words. The dock
        // steps aside whenever words are typed outside it (inner and cover screens alike).
        // (c) The editor layer is showing (expanding, focused or closing): hidden and inert.
        check(NotesSheet.dockStepsAside(true, false, true, false));
        check(NotesSheet.dockStepsAside(true, false, false, false));
        // (a) The ask field typed into directly, editor not used: on-screen keyboard up, or a
        // hardware keyboard.
        check(NotesSheet.dockStepsAside(false, true, true, false));
        check(NotesSheet.dockStepsAside(false, true, false, true));
        // Ask field focused but no keyboard at all: nothing is being typed, the dock stays.
        check(!NotesSheet.dockStepsAside(false, true, false, false));
        // Typing in Notes (keyboard up, ask field not focused) keeps the dock and its editor.
        check(!NotesSheet.dockStepsAside(false, false, true, false));
        check(!NotesSheet.dockStepsAside(false, false, false, true));
        check(!NotesSheet.dockStepsAside(false, false, false, false));
        // Review #177: a pairing request's prompt shares the dock's root and the dock is in
        // front of it, so while the prompt shows the dock is hidden whatever else is true.
        boolean[] bits = {false, true};
        for (boolean editor : bits) for (boolean ask : bits) for (boolean ime : bits)
            for (boolean hard : bits) {
                check(NotesSheet.dockHidden(true, editor, ask, ime, hard));
                // Without the prompt the typing rule alone decides (restored afterwards).
                equal(NotesSheet.dockStepsAside(editor, ask, ime, hard),
                        NotesSheet.dockHidden(false, editor, ask, ime, hard));
            }
        // The editor closing for the prompt (layer gone, nothing typed) leaves the dock hidden.
        check(NotesSheet.dockHidden(true, false, false, false, false));
        // The prompt dismissed with nothing typed: the dock is back.
        check(!NotesSheet.dockHidden(false, false, false, false, false));
        // (b) The cover screen has the same dock (so the same rule applies there too).
        check(NotesSheet.available(true));
        check(NotesSheet.available(false));
        // Cover choices use measured host, inset, and Summary heights. Opening removes the
        // measured Summary reserve and retains the tab's measured touch floor.
        equal(488, NotesSheet.coverAvailablePx(720, 50, 70, 112, false));
        equal(600, NotesSheet.coverAvailablePx(720, 50, 70, 112, true));
        equal(48, NotesSheet.coverTimelineHeightPx(36, 48));
        equal(72, NotesSheet.coverTimelineHeightPx(72, 48));
        equal("30 NOV", NotesSheet.compactTimelineLabel("30 NOV"));
        equal("Timeline", NotesSheet.compactTimelineLabel(""));
        equal(300, NotesSheet.coverMastheadMaxWidthPx(374, 50, 12));
        equal(0, NotesSheet.coverMastheadMaxWidthPx(20, 50, 12));
        equal(100, NotesSheet.coverListHeightPx(600, 300, 400, 80));
        equal(80, NotesSheet.coverListHeightPx(600, 300, 80, 80));
        equal(0, NotesSheet.coverListHeightPx(200, 300, 80, 48));
        equal(592, NotesSheet.innerOpenHeightPx(1000, 48, 240, 64, 20, 8));
        equal(500, NotesSheet.innerOpenHeightPx(500, 48, 240, 64, 20, 8));
        equal(192, NotesSheet.innerListHeightPx(400, 200, 500, 64));
        equal(100, NotesSheet.innerListHeightPx(400, 200, 100, 64));
        check(CoverScreenPolicy.hideSummaryForOpenNotes(NotesSheet.State.FULL));
        check(!CoverScreenPolicy.hideSummaryForOpenNotes(NotesSheet.State.COLLAPSED));
        check(!CoverScreenPolicy.hideSummaryForNotes(false, NotesSheet.State.FULL));
        check(NotesSheet.openFullHeight(NotesSheet.State.HALF));
        check(!NotesSheet.openFullHeight(NotesSheet.State.COLLAPSED));
        System.out.println("NotesSheetTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
    private static void equal(NotesSheet.State expected, NotesSheet.State actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
