package os.opos.launcher;

public final class ComposeFocusLayoutTest {
    public static void main(String[] args) {
        // Cover: nearly full width, tight margins, fewer lines.
        equal(8, ComposeFocusLayout.sideMarginDp(260, true, true));
        equal(8, ComposeFocusLayout.sideMarginDp(900, true, true));
        equal(12, ComposeFocusLayout.sideMarginDp(360, false, true));
        equal(16, ComposeFocusLayout.sideMarginDp(412, false, false));
        // Wide inner screen: a 600 dp measure, centred.
        equal(150, ComposeFocusLayout.sideMarginDp(900, false, false));
        equal(16, ComposeFocusLayout.sideMarginDp(0, false, false));
        check(ComposeFocusLayout.gapDp(true) < ComposeFocusLayout.gapDp(false));
        check(ComposeFocusLayout.paddingDp(true) < ComposeFocusLayout.paddingDp(false));
        equal(2, ComposeFocusLayout.minLines(true));
        equal(4, ComposeFocusLayout.minLines(false));
        check(ComposeFocusLayout.maxLines(true) < ComposeFocusLayout.maxLines(false));
        equal(54, ComposeFocusLayout.actionRowDp(false));
        equal(CoverScreenPolicy.MIN_ACTION_ROW_DP, ComposeFocusLayout.actionRowDp(true));

        // Above the keyboard when it is up, above the navigation bar when it is not.
        equal(900, ComposeFocusLayout.bottomInsetPx(900, 60));
        equal(60, ComposeFocusLayout.bottomInsetPx(0, 60));
        equal(0, ComposeFocusLayout.bottomInsetPx(-5, -1));

        // Illustrative pixels, not a device measurement. Roomy inner screen: the text area
        // takes what is left and rests at its usual four lines.
        int line = 60, pad = 48;
        equal(1000, ComposeFocusLayout.editorMaxHeightPx(2000, 100, 600, 300));
        equal(288, ComposeFocusLayout.editorMinHeightPx(1000, 4, line, pad));
        // Flip cover screen, keyboard up: 700 px window, 60 px top, 500 px keyboard + gap.
        // The text area shrinks below its two lines rather than push Close / Send away.
        int layer = 700, top = 60, bottom = 500, chrome = 120;
        int max = ComposeFocusLayout.editorMaxHeightPx(layer, top, bottom, chrome);
        int min = ComposeFocusLayout.editorMinHeightPx(max, 2, line, pad);
        equal(20, max);
        check(min <= max);
        check(top + chrome + max + bottom <= layer); // the action row fits on screen
        // Room for exactly two lines: they fit and the row still fits.
        max = ComposeFocusLayout.editorMaxHeightPx(layer, top, bottom - 200, chrome);
        min = ComposeFocusLayout.editorMinHeightPx(max, 2, line, pad);
        equal(168, min);
        check(top + chrome + min + bottom - 200 <= layer);
        // The inline error line and a larger system font add chrome; the text area pays.
        int bigChrome = 120 + 90 + 60;
        max = ComposeFocusLayout.editorMaxHeightPx(layer, top, bottom - 200, bigChrome);
        check(top + bigChrome + max + bottom - 200 <= layer);
        check(ComposeFocusLayout.editorMinHeightPx(max, 2, line, pad) <= max);
        // No room at all: zero, never negative, never oversize.
        equal(0, ComposeFocusLayout.editorMaxHeightPx(400, 60, 500, 120));
        equal(0, ComposeFocusLayout.editorMinHeightPx(0, 2, line, pad));
        equal(648, ComposeFocusLayout.linesHeightPx(10, line, pad));

        near(0.5f, ComposeFocusLayout.sourceScale(100, 200));
        near(0.3f, ComposeFocusLayout.sourceScale(10, 200));
        near(1f, ComposeFocusLayout.sourceScale(300, 200));
        near(1f, ComposeFocusLayout.sourceScale(0, 200));
        near(1f, ComposeFocusLayout.sourceScale(100, 0));
        System.out.println("ComposeFocusLayoutTest: OK");
    }

    private static void near(float expected, float actual) {
        if (Math.abs(expected - actual) > 0.0001f) throw new AssertionError(expected + " != " + actual);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
