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
                ComposeFocusLayout.errorMaxLines(true), plain(bigLine));
        // 224 px of space: the tight card (128) and one text line (76) leave 4 px, under one
        // 60 px error line plus its 16 px margin, so the error hides (it was forced to 1 line,
        // which squeezed the text area under one line). Hidden error: no chrome at all.
        equal(0, errorLines);
        int errorChrome = errorLines == 0 ? 0 : errorTop + errorLines * bigLine;
        check(fit(space, topGap, fullChrome + (bigHeading - 32), tightChrome, bigLine, fullPad,
                tightPad).editorMaxPx >= oneLine); // one line of the typed words still shows
        fit = ComposeFocusLayout.fit(space, topGap, fullChrome + (bigHeading - 32) + errorChrome,
                tightChrome + errorChrome, bigLine, fullPad, tightPad, 2, 4);
        check(fit.tight);
        int rowBottom = status + fit.topGapPx + tightChrome + errorChrome + fit.editorMaxPx;
        check(rowBottom <= coverLayer - keyboard);
        check(fit.editorMinPx <= fit.editorMaxPx);
        // Default font, roomier keyboard-down cover: the error may use its two lines.
        int downSpace = coverLayer - status - 48 - 8;
        errorLines = ComposeFocusLayout.errorLines(downSpace, tightChrome, errorTop,
                ComposeFocusLayout.linesHeightPx(1, coverLine, tightPad),
                ComposeFocusLayout.errorMaxLines(true), plain(coverLine));
        equal(2, errorLines);
        errorChrome = errorTop + errorLines * coverLine;
        fit = ComposeFocusLayout.fit(downSpace, topGap, fullChrome + errorChrome,
                tightChrome + errorChrome, coverLine, fullPad, tightPad, 2, 4);
        int chromeUsed = (fit.tight ? tightChrome : fullChrome) + errorChrome;
        check(status + fit.topGapPx + chromeUsed + fit.editorMaxPx <= coverLayer - 48 - 8);
        // Inner screen: up to three lines, ellipsized beyond that.
        equal(3, ComposeFocusLayout.errorLines(1200, 200, errorTop, 80,
                ComposeFocusLayout.errorMaxLines(false), plain(bigLine)));
        check(ComposeFocusLayout.errorMaxLines(true) < ComposeFocusLayout.errorMaxLines(false));
        // Codex #177: the row has priority. When the tight card, one text line and even one
        // error line overflow (editor at its one-line floor), no error line shows: 0, never 1.
        equal(0, ComposeFocusLayout.errorLines(0, 200, errorTop, 80, 3, plain(bigLine)));
        // Cover screen, keyboard up, largest font, a taller keyboard (520 px + gap): the room
        // left beside the tight card and one line is under one error line.
        int tallSpace = coverLayer - status - (520 + 8);
        check(tightChrome + errorTop + bigLine + oneLine > tallSpace);
        equal(0, ComposeFocusLayout.errorLines(tallSpace, tightChrome, errorTop, oneLine,
                ComposeFocusLayout.errorMaxLines(true), plain(bigLine)));
        // With the error hidden, the row's bottom still sits above the keyboard gap.
        fit = ComposeFocusLayout.fit(tallSpace, topGap, fullChrome + (bigHeading - 32),
                tightChrome, bigLine, fullPad, tightPad, 2, 4);
        check(status + fit.topGapPx + tightChrome + fit.editorMaxPx <= coverLayer - 520 - 8);
        // Exactly one line of room: one line, not zero.
        equal(1, ComposeFocusLayout.errorLines(200 + errorTop + 80 + bigLine, 200, errorTop, 80,
                3, plain(bigLine)));
        equal(0, ComposeFocusLayout.errorLines(200 + errorTop + 80 + bigLine - 1, 200, errorTop,
                80, 3, plain(bigLine)));
        // Review #177 follow-up: the budget and the fit use one measured height. A TextView's
        // measured height is more than lines x line height (padding, font padding: here 14 px).
        // 2 x 60 = 120 px "fits" by line height alone in 216 px of room, but the measured two
        // lines are 134 px; counting those in the fit would take the text area's last line.
        ComposeFocusLayout.ErrorHeight padded = n -> 14 + n * bigLine;
        int roomFor = 200 + errorTop + 80; // tight chrome, error margin, one text line
        int budgetSpace = roomFor + 2 * bigLine + 6; // two bare lines fit, two measured do not
        check(roomFor + 2 * bigLine <= budgetSpace); // the old line-height-only budget: 2
        int cut = ComposeFocusLayout.errorLines(budgetSpace, 200, errorTop, 80, 3, padded);
        equal(1, cut);
        // The fit, charged the same measured figure, keeps at least one text line.
        int tightPadded = 200 + errorTop + padded.px(cut);
        ComposeFocusLayout.Fit kept = ComposeFocusLayout.fit(budgetSpace, topGap,
                tightPadded + 50, tightPadded, 64, 2 * 24, 16, 2, 4);
        check(kept.editorMaxPx >= ComposeFocusLayout.linesHeightPx(1, 64, 16));
        // ... whereas two lines (what the line-height budget allowed) would leave under one.
        int tightTwo = 200 + errorTop + padded.px(2);
        check(ComposeFocusLayout.fit(budgetSpace, topGap, tightTwo + 50, tightTwo, 64,
                2 * 24, 16, 2, 4).editorMaxPx < ComposeFocusLayout.linesHeightPx(1, 64, 16));
        // Every case: whatever the budget picks, the same measured height leaves one line.
        for (int extra = 0; extra <= 30; extra += 5) {
            int pad0 = extra;
            ComposeFocusLayout.ErrorHeight h = n -> pad0 + n * bigLine;
            for (int sp = 0; sp <= 800; sp += 7) {
                int got = ComposeFocusLayout.errorLines(sp, 200, errorTop, 80, 3, h);
                check(got >= 0 && got <= 3);
                if (got > 0) check(sp - 200 - errorTop - h.px(got) >= 80);
                if (got < 3) check(sp - 200 - errorTop - h.px(got + 1) < 80);
            }
        }
        // Text shorter than the cap measures the same at every cut: the full cap is chosen.
        equal(3, ComposeFocusLayout.errorLines(roomFor + bigLine, 200, errorTop, 80, 3,
                n -> bigLine));

        // Layer order: the editor layer's Z puts it above the Summary / Notes dock and every
        // other root child (Z 0), however often the dock is brought to front.
        check(ComposeFocusLayout.LAYER_Z_DP > 0);

        // A refused Send is always explained to a sighted reader: inline when one line fits,
        // otherwise a Toast, which takes no room from Close / Send.
        equal(ComposeFocusLayout.ErrorNotice.TOAST, ComposeFocusLayout.errorNotice(0));
        equal(ComposeFocusLayout.ErrorNotice.INLINE, ComposeFocusLayout.errorNotice(1));
        equal(ComposeFocusLayout.ErrorNotice.INLINE, ComposeFocusLayout.errorNotice(3));
        // The short-window case above (no line fits) gets the Toast.
        equal(ComposeFocusLayout.ErrorNotice.TOAST, ComposeFocusLayout.errorNotice(
                ComposeFocusLayout.errorLines(0, 200, errorTop, 80, 3, plain(bigLine))));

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

    /** An error line with no padding: exactly {@code line} px per line. */
    private static ComposeFocusLayout.ErrorHeight plain(int line) {
        return n -> n * line;
    }

    private static ComposeFocusLayout.Fit fit(int space, int topGap, int full, int tight,
                                              int line, int fullPad, int tightPad) {
        return ComposeFocusLayout.fit(space, topGap, full, tight, line, fullPad, tightPad, 2, 4);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
