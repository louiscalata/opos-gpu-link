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
        check(ComposeFocusLayout.chromeDp(true) < ComposeFocusLayout.chromeDp(false));
        equal(54, ComposeFocusLayout.actionRowDp(false));
        equal(CoverScreenPolicy.MIN_ACTION_ROW_DP, ComposeFocusLayout.actionRowDp(true));

        // Above the keyboard when it is up, above the navigation bar when it is not.
        equal(900, ComposeFocusLayout.bottomInsetPx(900, 60));
        equal(60, ComposeFocusLayout.bottomInsetPx(0, 60));
        equal(0, ComposeFocusLayout.bottomInsetPx(-5, -1));

        // Illustrative pixels, not a device measurement: the text area takes what is left,
        // and never less than one touch row on a short cover screen with the keyboard up.
        equal(1000, ComposeFocusLayout.editorMaxHeightPx(2000, 100, 600, 300, 144));
        equal(144, ComposeFocusLayout.editorMaxHeightPx(700, 60, 500, 260, 144));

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
