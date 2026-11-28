package os.opos.launcher;

public final class WorkingIndicatorTest {
    public static void main(String[] args) throws Exception {
        check(WorkingIndicator.working("Streaming…"), "streaming works");
        check(WorkingIndicator.working("Thinking…"), "thinking works");
        check(WorkingIndicator.working("  Streaming…"), "leading space");
        for (String s : new String[] {null, "", "Paused — will continue when the MacBook is back",
                "Done 28.4 s", "Done", "Stopped", "Failed — model stopped", "Waiting for its turn…",
                "Ready to ask", "Not asked this time", "streaming"}) {
            check(!WorkingIndicator.working(s), "not working: " + s);
        }
        equal("● Working...", WorkingIndicator.line("Streaming…"));
        equal("● Working...", WorkingIndicator.line("Thinking…"));
        equal("", WorkingIndicator.line("Stopped"));
        equal("", WorkingIndicator.count(0));
        equal("", WorkingIndicator.count(-4));
        equal(" · 1 word", WorkingIndicator.count(1));
        equal(" · 312 words", WorkingIndicator.count(312));
        equal("Working...", WorkingIndicator.display("Streaming…"));
        equal("Working...", WorkingIndicator.display("Thinking…"));
        equal("Paused", WorkingIndicator.display("Paused"));
        equal("Working", WorkingIndicator.spoken("  Streaming…  ", 0));
        equal("Working, 1 word", WorkingIndicator.spoken("Streaming…", 1));
        equal("Working, 12 words", WorkingIndicator.spoken("  Streaming…  ", 12));
        equal("Working, 7 words", WorkingIndicator.spoken("Thinking…", 7));
        equal("Working", WorkingIndicator.spoken("Thinking…", -4));
        equal("", WorkingIndicator.spoken(null, 5));
        equal("", WorkingIndicator.spoken("   ", 5));
        equal("", WorkingIndicator.line(null));
        equal("", WorkingIndicator.line("   "));
        // MainActivity.setWorkingText puts one span on each of DOT_COUNT dots starting at
        // firstDot(line); a typographic ellipsis here made indexOf return -1 and setSpan throw.
        for (String live : new String[] {"Streaming…", "Thinking…", "  Streaming…  "}) {
            String shown = WorkingIndicator.line(live);
            int first = WorkingIndicator.firstDot(shown);
            check(first >= 0, "live line has ASCII dots: " + shown);
            for (int dot = 0; dot < WorkingIndicator.DOT_COUNT; dot++) {
                int at = first + dot;
                check(at >= 0 && at + 1 <= shown.length(), "dot span fits: " + shown);
                check(shown.charAt(at) == '.', "dot span covers a period: " + shown);
            }
        }
        int displayFirst = WorkingIndicator.firstDot(WorkingIndicator.DISPLAY);
        check(displayFirst >= 0 && displayFirst + WorkingIndicator.DOT_COUNT
                <= WorkingIndicator.DISPLAY.length(), "DISPLAY carries every animated dot");
        check(WorkingIndicator.DISPLAY.chars().allMatch(c -> c < 128), "DISPLAY is ASCII");
        // setWorkingText's span ranges, checked the way SpannableString.setSpan checks them:
        // the green span covers only a real bullet glyph, and each dot span covers one period.
        equal("...", WorkingIndicator.DOTS);
        equal(WorkingIndicator.DOT_COUNT, WorkingIndicator.DOTS.length());
        spanRanges("● Working...", 1, new int[][] {{9, 10}, {10, 11}, {11, 12}});
        spanRanges(WorkingIndicator.line("Streaming…"), 1,
                new int[][] {{9, 10}, {10, 11}, {11, 12}});
        spanRanges("Working...", 0, new int[][] {{7, 8}, {8, 9}, {9, 10}});
        spanRanges("Done", 0, new int[0][]);
        spanRanges("Done...", 0, new int[][] {{4, 5}, {5, 6}, {6, 7}});
        spanRanges("● Working…", 1, new int[0][]);
        spanRanges("Working..", 0, new int[0][]);
        spanRanges("", 0, new int[0][]);
        spanRanges(null, 0, new int[0][]);
        equal("Working...", WorkingIndicator.DISPLAY);
        // setWorkingText normalises its line with shownLine before styling it, so a null line
        // becomes empty text with no bullet or dot spans rather than a crash.
        equal("", WorkingIndicator.shownLine(null));
        equal("● Working...", WorkingIndicator.shownLine("● Working..."));
        spanRanges(WorkingIndicator.shownLine(null), 0, new int[0][]);
        // styling() is what setWorkingText calls: it normalises first, so its text and its span
        // ranges always agree, and every range fits the text it is set on.
        WorkingIndicator.Styling none = WorkingIndicator.styling(null);
        equal("", none.text);
        equal(0, none.bulletEnd);
        equal(0, none.dotSpans.length);
        WorkingIndicator.Styling live = WorkingIndicator.styling(WorkingIndicator.line("Streaming…"));
        equal("● Working...", live.text);
        equal(1, live.bulletEnd);
        equal("[[9, 10], [10, 11], [11, 12]]", java.util.Arrays.deepToString(live.dotSpans));
        for (String s : new String[] {null, "", "● Working...", "Working...", "● Working…",
                "Done...", "Working..", " ● Working..."}) {
            WorkingIndicator.Styling plan = WorkingIndicator.styling(s);
            equal(WorkingIndicator.shownLine(s), plan.text);
            if (plan.bulletEnd > 0) span(plan.text, 0, plan.bulletEnd);
            for (int[] dot : plan.dotSpans) span(plan.text, dot[0], dot[1]);
        }
        equal(0, WorkingIndicator.bulletEnd(" ● Working..."));
        equal(0, WorkingIndicator.bulletEnd("• Working..."));
        equal(-1, WorkingIndicator.firstDot("● Working…"));
        equal(-1, WorkingIndicator.firstDot(null));
        for (String s : new String[] {"Streaming paused", "Streaming failed", "Thinking stopped",
                "Streaming… paused"}) {
            check(!WorkingIndicator.working(s), "qualified label is not live: " + s);
        }
        near(1f, WorkingIndicator.bulletAlpha(0f, false));
        near(0.71f, WorkingIndicator.bulletAlpha(0.25f, false));
        near(0.42f, WorkingIndicator.bulletAlpha(0.5f, false));
        near(1f, WorkingIndicator.bulletAlpha(1f, false));
        check(WorkingIndicator.bulletAlpha(0.1f, false)
                > WorkingIndicator.bulletAlpha(0.2f, false), "bullet fades smoothly");
        for (int dot = 0; dot < WorkingIndicator.DOT_COUNT; dot++) {
            near(1f, WorkingIndicator.trailingAlpha(dot / 3f, dot, false));
            near(1f, WorkingIndicator.trailingAlpha(0.37f, dot, true));
        }
        check(WorkingIndicator.trailingAlpha(0f, 0, false)
                > WorkingIndicator.trailingAlpha(0f, 1, false), "first trailing dot leads");
        check(WorkingIndicator.trailingAlpha(1f / 3f, 1, false)
                > WorkingIndicator.trailingAlpha(1f / 3f, 0, false), "second dot follows");
        near(1f, WorkingIndicator.bulletAlpha(0.37f, true));
        check(WorkingIndicator.animate(true, true, true, false, true), "live visible lane animates");
        check(!WorkingIndicator.animate(false, true, true, false, true), "stopped lane is static");
        check(!WorkingIndicator.animate(true, false, true, false, true), "off-screen lane is static");
        check(!WorkingIndicator.animate(true, true, false, false, true), "paused activity is static");
        check(!WorkingIndicator.animate(true, true, true, true, true), "reduce motion is static");
        check(!WorkingIndicator.animate(true, true, true, false, false), "disabled animators are static");
        System.out.println("WorkingIndicatorTest OK");
    }

    /** Applies every span setWorkingText would set; an out-of-range span throws, as on Android. */
    private static void spanRanges(String line, int bulletEnd, int[][] dotSpans) {
        String text = line == null ? "" : line;
        equal(bulletEnd, WorkingIndicator.bulletEnd(line));
        if (bulletEnd > 0) {
            span(text, 0, bulletEnd);
            equal(WorkingIndicator.BULLET, text.substring(0, bulletEnd));
        }
        int[][] spans = WorkingIndicator.dotSpans(line);
        equal(java.util.Arrays.deepToString(dotSpans), java.util.Arrays.deepToString(spans));
        check(spans.length == 0 || spans.length == WorkingIndicator.DOT_COUNT,
                "all dots or none: " + line);
        for (int[] dot : spans) {
            span(text, dot[0], dot[1]);
            equal(".", text.substring(dot[0], dot[1]));
        }
    }

    private static void span(String text, int start, int end) {
        if (start < 0 || end > text.length() || start >= end) {
            throw new AssertionError("span " + start + ".." + end + " outside <" + text + ">");
        }
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void near(float expected, float actual) {
        if (Math.abs(expected - actual) > 0.0001f) {
            throw new AssertionError("expected " + expected + " but was " + actual);
        }
    }
}
