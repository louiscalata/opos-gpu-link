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

        // fit(): Flip cover screen, 720 px tall at density 2 (CoverScreenPolicy), keyboard up.
        // Status bar 48 px; keyboard 440 px + 8 px gap; 8 px top gap. Cover chrome in px:
        // padding 2*16, heading 32, editor gap 16, row gap 8, row 96 = 184. Tight chrome:
        // padding 2*8, editor gap 8, row gap 8, row 96 = 128. Body line 46 px.
        int coverLayer = 720, status = 48, keyboard = 440 + 8, topGap = 8;
        int fullChrome = 32 + 32 + 16 + 8 + 96, tightChrome = 16 + 8 + 8 + 96;
        int coverLine = 46, fullPad = 48, tightPad = 16;
        int space = coverLayer - status - keyboard;
        // Before: the usual chrome left no line, so the text area was set to 0 px.
        check(ComposeFocusLayout.editorMaxHeightPx(coverLayer, status + topGap, keyboard,
                fullChrome) < ComposeFocusLayout.linesHeightPx(1, coverLine, fullPad));
        ComposeFocusLayout.Fit fit = ComposeFocusLayout.fit(space, topGap, fullChrome,
                tightChrome, coverLine, fullPad, tightPad, 2, 4);
        check(fit.tight); // heading hidden, paddings reduced
        equal(topGap, fit.topGapPx);
        equal(88, fit.editorMaxPx);
        equal(88, fit.editorMinPx);
        check(fit.editorMinPx >= ComposeFocusLayout.linesHeightPx(1, coverLine, tightPad));
        equal(coverLayer, status + fit.topGapPx + tightChrome + fit.editorMaxPx + keyboard);
        // Same cover screen, keyboard down (48 px bar): roomy, usual card, two-line rest.
        fit = ComposeFocusLayout.fit(coverLayer - status - 48 - 8, topGap, fullChrome,
                tightChrome, coverLine, fullPad, tightPad, 2, 4);
        check(!fit.tight);
        equal(ComposeFocusLayout.linesHeightPx(2, coverLine, fullPad), fit.editorMinPx);
        equal(ComposeFocusLayout.linesHeightPx(4, coverLine, fullPad), fit.editorMaxPx);
        // Taller keyboard: the top gap goes too, so one line still shows above the row.
        fit = ComposeFocusLayout.fit(space - 30, topGap, fullChrome, tightChrome,
                coverLine, fullPad, tightPad, 2, 4);
        check(fit.tight);
        equal(0, fit.topGapPx);
        equal(66, fit.editorMinPx);
        check(fit.editorMinPx >= ComposeFocusLayout.linesHeightPx(1, coverLine, tightPad));
        check(status + tightChrome + fit.editorMaxPx + keyboard + 30 <= coverLayer);
        // Not even one line fits once everything gave way: the row still fits, never < 0.
        fit = ComposeFocusLayout.fit(140, topGap, fullChrome, tightChrome,
                coverLine, fullPad, tightPad, 2, 4);
        check(fit.tight);
        equal(0, fit.topGapPx);
        equal(12, fit.editorMaxPx);
        check(tightChrome + fit.editorMaxPx <= 140);
        fit = ComposeFocusLayout.fit(50, topGap, fullChrome, tightChrome,
                coverLine, fullPad, tightPad, 2, 4);
        equal(0, fit.editorMaxPx);
        equal(0, fit.editorMinPx);
        // Exactly one usual line of room: the usual card is kept.
        fit = ComposeFocusLayout.fit(topGap + fullChrome + 94, topGap, fullChrome,
                tightChrome, coverLine, fullPad, tightPad, 2, 4);
        check(!fit.tight);
        equal(94, fit.editorMaxPx);

        // A long error line on the cover screen, keyboard up, largest font (body line 60 px):
        // the error is cut to the lines that fit and the Close / Send ROW stays on screen.
        // Card height is chrome + text area, and the row is its last child, so the row's
        // bottom is the card's bottom (less padding); it must sit at or above the keyboard gap.
        int bigLine = 60, errorTop = 16, longErrorLines = 6;
        int bigHeading = 42;
        int oneLine = ComposeFocusLayout.linesHeightPx(1, bigLine, tightPad);
        // Without a cap the error alone pushes the row under the keyboard (the old behaviour).
        check(tightChrome + errorTop + longErrorLines * bigLine > space);
        int errorLines = ComposeFocusLayout.errorLines(space, tightChrome, errorTop, oneLine,
                bigLine, ComposeFocusLayout.errorMaxLines(true));
        equal(1, errorLines);
        int errorChrome = errorTop + errorLines * bigLine;
        fit = ComposeFocusLayout.fit(space, topGap, fullChrome + (bigHeading - 32) + errorChrome,
                tightChrome + errorChrome, bigLine, fullPad, tightPad, 2, 4);
        check(fit.tight);
        int rowBottom = status + fit.topGapPx + tightChrome + errorChrome + fit.editorMaxPx;
        check(rowBottom <= coverLayer - keyboard);
        check(fit.editorMinPx <= fit.editorMaxPx);
        // Default font, roomier keyboard-down cover: the error may use its two lines.
        int downSpace = coverLayer - status - 48 - 8;
        errorLines = ComposeFocusLayout.errorLines(downSpace, tightChrome, errorTop,
                ComposeFocusLayout.linesHeightPx(1, coverLine, tightPad), coverLine,
                ComposeFocusLayout.errorMaxLines(true));
        equal(2, errorLines);
        errorChrome = errorTop + errorLines * coverLine;
        fit = ComposeFocusLayout.fit(downSpace, topGap, fullChrome + errorChrome,
                tightChrome + errorChrome, coverLine, fullPad, tightPad, 2, 4);
        int chromeUsed = (fit.tight ? tightChrome : fullChrome) + errorChrome;
        check(status + fit.topGapPx + chromeUsed + fit.editorMaxPx <= coverLayer - 48 - 8);
        // Inner screen: up to three lines, ellipsized beyond that.
        equal(3, ComposeFocusLayout.errorLines(1200, 200, errorTop, 80, bigLine,
                ComposeFocusLayout.errorMaxLines(false)));
        check(ComposeFocusLayout.errorMaxLines(true) < ComposeFocusLayout.errorMaxLines(false));
        equal(1, ComposeFocusLayout.errorLines(0, 200, errorTop, 80, bigLine, 3)); // never 0
        equal(3, ComposeFocusLayout.errorLines(100, 200, errorTop, 80, 0, 3)); // unmeasured

        // Layer order: the editor layer's Z puts it above the Summary / Notes dock and every
        // other root child (Z 0), however often the dock is brought to front.
        check(ComposeFocusLayout.LAYER_Z_DP > 0);
        check(ComposeFocusLayout.layerAbove(ComposeFocusLayout.LAYER_Z_DP, 0f));
        check(!ComposeFocusLayout.layerAbove(0f, 0f)); // child order alone is not enough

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
