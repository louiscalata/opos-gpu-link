package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Host audit of editor wiring. The decisions themselves (open over pairing, keyboard reissue,
 * resize-mid-close cleanup, layer Z) are pure policy tested in ComposeFocusStateTest and
 * ComposeFocusLayoutTest; these source checks only guard that MainActivity still calls them.
 * TalkBack and the keyboard still need an installed phone check.
 */
public final class ComposeFocusWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));

        // The keyboard Send key goes only through the send path, never to Stop.
        String keys = between(source, "focusEditor.setOnEditorActionListener(",
                "focusEditor.addTextChangedListener(");
        require(keys, "focusSendQuestion()");
        forbid(keys, "focusPrimaryAction()");
        forbid(keys, "stopAnswers()");
        String send = between(source, "private void focusSendQuestion()",
                "private void copyFocusTextToPrompt()");
        require(send, "askModels()");
        require(send, "R.string.compose_not_sent");
        forbid(send, "stopAnswers()");

        // One writer decides whether TalkBack sees the page.
        int writers = count(source, "screen.setImportantForAccessibility(");
        if (writers != 1) throw new AssertionError("Page accessibility writers: " + writers);
        String apply = between(source, "private void applyPageAccessibility()", "\n    }\n");
        require(apply, "screen.setImportantForAccessibility(");
        require(apply, "composeFocus.hidesPage(pairingShowing())");

        // After Close, TalkBack's cursor moves to the ask field; never over a pairing request.
        String finish = between(source, "private void finishComposeFocus()",
                "private void runFocusMotion(");
        require(finish, "composeFocus.announcesAskField(pairingShowing())");
        require(finish, "AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS");
        forbid(finish, "TYPE_VIEW_FOCUSED");

        // One draft: editor edits land in the card field at once, card-field changes show in
        // the open editor, and an acknowledged Send keeps the editor's keyboard up.
        String editorWatch = between(source, "focusEditor.addTextChangedListener(",
                "focusLabel.setLabelFor(");
        require(editorWatch, "copyFocusTextToPrompt()");
        String promptWatch = between(source, "prompt.addTextChangedListener(",
                "makePromptOpenFocus();");
        require(promptWatch, "syncPromptToFocusEditor()");
        String clear = between(source, "private void clearDraftIfUntouched(",
                "private void rememberStarts(");
        require(clear, "if (!composeFocus.editing()) hideKeyboard();");

        // Close / Send always fit: the text area's bounds come from measured chrome.
        String layout = between(source, "private void layoutFocusCard()",
                "private void syncFocusButtons()");
        require(layout, "focusChromePx(cardWidth, false, true), focusChromePx(cardWidth, true, true)");
        // A long error is cut to the lines that fit before the fit is taken, so the row stays.
        require(layout, "ComposeFocusLayout.errorLines(");
        before(layout, "focusError.setMaxLines(keep)", "ComposeFocusLayout.fit(");
        // The budget and the fit read one set of heights, measured once per layout at one
        // width for both cards, so the error can never take the text area's last line.
        before(layout, "focusErrorHeights(focusErrorWidthPx(cardWidth), maxLines)",
                "ComposeFocusLayout.errorLines(");
        require(layout, "candidate -> errorPx[candidate]");
        forbid(layout, "focusError.getLineHeight()");
        String chromePx = between(source, "private int focusChromePx(", "\n    }\n");
        require(chromePx, "focusErrorPx(focusErrorLines)");
        String errorWidth = between(source, "private int focusErrorWidthPx(", "\n    }\n");
        require(errorWidth, "focusInnerPx(cardWidthPx, false)");
        require(errorWidth, "focusInnerPx(cardWidthPx, true)");
        // Measuring never rewrites the view's line cap: the layout sets it once, after.
        String heights = between(source, "private int[] focusErrorHeights(", "\n    }\n");
        require(heights, "StaticLayout.Builder");
        forbid(heights, "setMaxLines(");
        if (count(source, "focusError.setMaxLines(") != 2) { // creation, and the layout's one write
            throw new AssertionError("The error line's cap has one layout-time writer");
        }
        if (count(source, "measuredHeight(focusError,") != 0) {
            throw new AssertionError("The error line is measured in one place (focusErrorHeights)");
        }
        require(layout, "applyFocusFit(fit.tight)");
        require(layout, "setMinHeight(editorMin)");
        // Tight card: the heading hides but its words stay on the card for TalkBack.
        String fit = between(source, "private void applyFocusFit(", "\n    }\n");
        require(fit, "focusLabel.setVisibility(tight ? View.GONE : View.VISIBLE)");
        require(fit, "focusCard.setContentDescription(tight ? getString(R.string.compose_focus_title)");
        forbid(fit, "focusRow.setVisibility(");

        // Posted and animated callbacks are tied to the phase and token they were made for,
        // so a stale expand cannot cancel a collapse a pairing request started.
        String open = between(source, "private void openComposeFocus(", "private void closeComposeFocus(");
        require(open, "int token = composeFocus.token();");
        require(open, "composeFocus.current(token, ComposeFocusState.Phase.EXPANDING)");
        String motion = between(source, "private void runFocusMotion(", "private void applyFocusFraction(");
        require(motion, "!composeFocus.current(token, phase)");

        // (0) Layer order: the editor layer has Z (no outline, so no shadow) and is the only
        // view with Z, so the Summary / Notes dock brought to front later stays below it.
        String views = between(source, "private void ensureFocusViews()", "private void styleFocusViews()");
        before(views, "focusLayer.setOutlineProvider(null);",
                "focusLayer.setTranslationZ(dp(ComposeFocusLayout.LAYER_Z_DP));");
        if (count(source, "setTranslationZ(") != 1 || count(source, "setZ(") != 0) {
            throw new AssertionError("Only the editor layer may set Z");
        }
        forbid(source, "setElevation(dp(");
        // ... and the dock goes out of TalkBack's reach with the page.
        require(apply, "bottomDock.setImportantForAccessibility(mode)");

        // (1) Never opens or restores over a pairing request.
        before(open, "ComposeFocusState.mayOpen(pairingShowing())", "composeFocus.open()");
        before(open, "ComposeFocusState.mayOpen(pairingShowing())", "composeFocus.restoreFocused()");
        String close = between(source, "private void closeComposeFocus(", "private void endCollapse()");
        require(close, "ComposeFocusState.collapsesInstantly(readReducedMotion(), pairingShowing())");

        // (2) and (4) Resize: decided by resizeAction(); the keyboard is asked for again, and a
        // close in flight ends through endCollapse() -> finishComposeFocus(), as the animation does.
        String settle = between(source, "private void settleComposeFocus()", "private boolean pairingShowing()");
        before(settle, "composeFocus.resizeAction()", "composeFocus.settle()");
        before(settle, "composeFocus.reissuesImeAfterResize(focusImeVisible)", "composeFocus.settle()");
        require(settle, "if (reissueIme) showFocusKeyboard();");
        require(settle, "finishCollapseNow();");
        forbid(settle, "focusLayer.setVisibility(View.GONE)");
        String end = between(source, "private void endCollapse()", "private void finishComposeFocus()");
        require(end, "finishComposeFocus();");
        require(motion, "endCollapse();");
        forbid(motion, "else finishComposeFocus();");
        require(close, "finishCollapseNow();");
        String now = between(source, "private void finishCollapseNow()", "private void endCollapse()");
        before(now, "focusMotion.cancel()", "endCollapse();");

        // A pairing request ends a collapse already in flight, not only an
        // open editor (closeComposeFocus() returns early while COLLAPSING).
        String away = between(source, "private void putFocusAwayForPairing()",
                "private void finishCollapseNow()");
        require(away, "composeFocus.pairingAction()");
        require(away, "case FINISH_COLLAPSE:");
        require(away, "finishCollapseNow();");
        require(away, "closeComposeFocus(false);");
        require(source, "if (showModal) putFocusAwayForPairing();");
        forbid(source, "if (becamePending) closeComposeFocus(false);");

        // The error line may hide entirely; then a Toast says why (it takes
        // no room from Close / Send), decided by errorNotice().
        require(layout, "lines > 0 ? View.VISIBLE : View.GONE");
        before(layout, "focusErrorLines = lines;", "lines > 0 ? View.VISIBLE : View.GONE");
        require(send, "ComposeFocusLayout.errorNotice(focusErrorLines) == ComposeFocusLayout.ErrorNotice.TOAST");
        require(send, "Toast.makeText(this, message, Toast.LENGTH_LONG).show();");
        before(send, "layoutFocusCard();", "ComposeFocusLayout.errorNotice(focusErrorLines)");
        before(send, "ComposeFocusLayout.errorNotice(", "Toast.makeText(");

        // A keyboard the reader put away is not brought back on a resize; the state hears the
        // keyboard's visibility from the editor layer's insets (API 30+) ...
        require(source, "composeFocus.imeVisibility(imeVisible);");
        // ... and only from observed visibility: the request itself carries no result.
        String showIme = between(source, "private void showFocusKeyboard()", "private void closeComposeFocus(");
        forbid(source, "ResultReceiver");
        forbid(source, "imeRequestResult(");
        // Android 10 records nothing in the layout callback (a mid-resize reading can say
        // "hidden" for a keyboard that is up); it only posts one reading per pass ...
        require(source, "addOnGlobalLayoutListener(this::onFocusLayoutApi29)");
        String layoutIme = between(source, "private void onFocusLayoutApi29()", "private void scheduleFocusImeRead()");
        require(layoutIme, "scheduleFocusImeRead();");
        forbid(layoutIme, "focusImeVisible =");
        forbid(layoutIme, "imeVisibility(");
        forbid(layoutIme, "readFocusImeApi29()");
        String schedule = between(source, "private void scheduleFocusImeRead()", "\n    }\n");
        require(schedule, "!focusImeSettle.schedule()");
        require(schedule, "focusLayer.post(this::readFocusImeSettled)");
        // ... and the posted reading, from the root insets and the visible display frame, is
        // decided by Api29ImeSettle (ordering tested in Api29ImeSettleTest).
        String frameIme = between(source, "private void readFocusImeSettled()", "private void styleFocusViews()");
        require(frameIme, "getWindowVisibleDisplayFrame(focusVisibleFrame)");
        require(frameIme, "getSystemWindowInsetBottom()");
        require(frameIme, "ComposeFocusState.imeVisibleOnApi29(");
        require(frameIme, "dp(ComposeFocusState.IME_MIN_DP)");
        require(frameIme, "focusImeSettle.settled(focusImeVisible, readFocusImeApi29())");
        require(frameIme, "focusImeSettle.dropped();");
        String settledUp = between(frameIme, "case UP:", "break;");
        require(settledUp, "focusImeVisible = true;");
        require(settledUp, "composeFocus.imeVisibility(true);");
        require(between(frameIme, "case HIDDEN:", "break;"), "focusImeVisible = false;");
        require(between(frameIme, "case RECHECK:", "break;"), "scheduleFocusImeRead();");
        // imeVisibility(false) changes nothing, so nothing calls it.
        forbid(source, "composeFocus.imeVisibility(false)");
        // A resize marks the next Android 10 reading unsettled, after the reissue is decided
        // and only on the path that rests the editor open.
        String resize = between(source, "private void settleComposeFocus()", "private boolean pairingShowing()");
        require(resize, "if (Build.VERSION.SDK_INT < 30) focusImeSettle.resized();");
        before(resize, "composeFocus.reissuesImeAfterResize(focusImeVisible)", "focusImeSettle.resized();");
        before(resize, "finishCollapseNow();", "focusImeSettle.resized();");
        // The reissue is decided in one place, from the policy, never re-derived here.
        if (count(source, "reissuesImeAfterResize(") != 1) {
            throw new AssertionError("Keyboard reissue has one caller (settleComposeFocus)");
        }
        if (count(source, "showSoftInput(") != 1) {
            throw new AssertionError("The editor's keyboard request has one writer");
        }
        require(showIme, "showSoftInput(");

        // Notes handle over typed words: one writer of the dock's
        // visibility, deciding by NotesSheet.dockHidden; it is called when the editor
        // opens and finishes, when the page keyboard changes, and when the ask field's focus
        // changes. A stepped-aside dock keeps its reserve (INVISIBLE, not GONE).
        String dock = between(source, "private void applyDockVisibility()", "\n    }\n");
        require(dock, "NotesSheet.dockHidden(pairingShowing(), composeFocus.visible(),");
        require(dock, "View.INVISIBLE");
        forbid(dock, "coverMode"); // (b) one rule for the inner and cover screens
        if (count(source, "bottomDock.setVisibility(") != 1) {
            throw new AssertionError("The dock's visibility has one writer");
        }
        require(open, "applyDockVisibility();");
        require(finish, "applyDockVisibility();");
        require(source, "prompt.setOnFocusChangeListener((view, focused) -> applyDockVisibility());");
        String insets = between(source, "private void applyInsets()", "private void applyScreenSize()");
        before(insets, "pageImeVisible = imeVisible;", "applyDockVisibility();");
        require(source, "bottomDock.getVisibility() == View.GONE) return 0;");

        // The dock (Notes handle and Summary strip) is in front of the pairing
        // prompt in the same root, so it is hidden, not only TalkBack-hidden, while the prompt
        // shows, and re-decided wherever the prompt's visibility changes.
        forbid(dock, "dockStepsAside(");
        if (count(source, "pairing.setVisibility(") != 2) {
            throw new AssertionError("Pairing prompt visibility writers changed");
        }
        String render = between(source, "private void renderPairing(JSONObject link)",
                "private void ");
        before(render, "pairing.setVisibility(showModal ? View.VISIBLE : View.GONE);",
                "applyDockVisibility();");
        // The request flag is set before the dock rule runs, and
        // pairingShowing() reads that flag (not the view's visibility), so the dock never
        // covers Allow / Not now on the first request.
        before(render, "pairingPending = pending != null;", "applyDockVisibility();");
        String showing = between(source, "private boolean pairingShowing()", "\n    }\n");
        require(showing, "PairingPrompt.showModal(pairingPending)");
        forbid(showing, "getVisibility()");
        String hideFlag = between(source, "private void hidePairingUi()", "\n    }\n");
        before(hideFlag, "pairingPending = false;", "applyDockVisibility();");
        // A hardware keyboard attached or detached re-runs the dock rule. Every bit the
        // keyboard-only branch accepts is declared in configChanges, so the activity is not
        // rebuilt first (navigationHidden is reported as keyboardHidden).
        String manifest = Files.readString(Path.of("app/src/main/AndroidManifest.xml"));
        String changes = between(manifest, "android:configChanges=\"", "\"");
        for (String flag : new String[] {"keyboard", "keyboardHidden", "navigation"}) {
            if (!java.util.Arrays.asList(changes.split("\\|")).contains(flag)) {
                throw new AssertionError("configChanges lacks " + flag);
            }
        }
        String config = between(source, "public void onConfigurationChanged(", "private void applyCoverChrome()");
        require(config, "ActivityInfo.CONFIG_KEYBOARD | ActivityInfo.CONFIG_KEYBOARD_HIDDEN | ActivityInfo.CONFIG_NAVIGATION");
        before(config, "applyDockVisibility(); return;", "CoverScreenPolicy.needsRecreate(");
        before(config, "settleComposeFocus();", "applyDockVisibility(); }");
        // Hidden before the editor is put away, so its finish restores nothing over the prompt.
        before(render, "applyDockVisibility();", "if (showModal) putFocusAwayForPairing();");
        String hidePairing = between(source, "private void hidePairingUi()", "\n    }\n");
        before(hidePairing, "pairing.setVisibility(View.GONE);", "applyDockVisibility();");
        require(finish, "applyDockVisibility();");
        // The handle and the strip live only inside the dock, so the dock's rule covers them.
        String pin = between(source, "private void pinSummaryBar()", "private void setupNotesDock()");
        if (count(source, "addView(summaryCard") != 1) {
            throw new AssertionError("Summary strip has one parent");
        }
        require(pin, "bottomDock.addView(summaryCard, params);");
        if (count(source, "addView(notesDock") != 1) {
            throw new AssertionError("Notes handle has one parent");
        }
        require(source, "bottomDock.addView(notesDock,");
        if (count(source, ".addView(notesTab,") != 2) {
            throw new AssertionError("Notes handle parents changed");
        }
        require(source, "notesTabRow.addView(notesTab,");
        require(source, "summaryRow.addView(notesTab,");
        System.out.println("ComposeFocusWiringTest: OK");
    }

    /** Runs of whitespace compare as one space, so reformatting never fails a check. */
    private static String squash(String text) {
        return text.replaceAll("\\s+", " ");
    }

    private static int count(String source, String needle) {
        String text = squash(source), find = squash(needle);
        int n = 0;
        for (int at = text.indexOf(find); at >= 0; at = text.indexOf(find, at + 1)) n++;
        return n;
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void before(String source, String first, String second) {
        String text = squash(source);
        int a = text.indexOf(squash(first)), b = text.indexOf(squash(second));
        if (a < 0 || b < 0 || a > b) throw new AssertionError("Expected " + first + " before " + second);
    }

    private static void require(String text, String needle) {
        if (!squash(text).contains(squash(needle))) throw new AssertionError("Missing: " + needle);
    }

    private static void forbid(String text, String needle) {
        if (squash(text).contains(squash(needle))) throw new AssertionError("Unexpected: " + needle);
    }
}
