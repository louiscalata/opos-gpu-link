package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ComposeFocusStateTest {
    public static void main(String[] args) throws Exception {
        ComposeFocusState state = new ComposeFocusState();
        equal(ComposeFocusState.Phase.CARD, state.phase());
        check(!state.visible() && !state.editing());
        check(!state.send());
        check(!state.cancel());
        check(!state.expanded());
        check(!state.collapsed());

        // Tap, then a double tap while it lifts: one open only.
        check(state.open());
        equal(ComposeFocusState.Phase.EXPANDING, state.phase());
        check(!state.open());
        check(state.editing() && state.visible());
        // The keyboard is not up yet while expanding; a hide report cannot close it.
        check(!state.closesOnImeHidden(true));
        check(state.expanded());
        check(!state.expanded());
        equal(ComposeFocusState.Phase.FOCUSED, state.phase());

        // Keyboard hidden: words keep the editor open, an empty question closes it.
        check(!state.closesOnImeHidden(false));
        check(state.closesOnImeHidden(true));

        // Send once; a second Send and a late cancel are ignored.
        check(state.send());
        check(!state.send());
        check(!state.cancel());
        check(!state.open());
        equal(ComposeFocusState.Exit.SENT, state.exit());
        check(!state.returnsText());
        check(!state.editing() && state.visible());
        check(!state.closesOnImeHidden(true));
        check(state.collapsed());
        check(!state.collapsed());
        equal(ComposeFocusState.Phase.CARD, state.phase());

        // Send during expand is allowed and wins.
        check(state.open());
        check(state.send());
        check(!state.expanded());
        equal(ComposeFocusState.Phase.COLLAPSING, state.phase());
        check(state.collapsed());

        // Back or scrim tap cancels and hands the words back.
        check(state.open());
        check(state.expanded());
        check(state.cancel());
        equal(ComposeFocusState.Exit.CANCELLED, state.exit());
        check(state.returnsText());
        check(state.collapsed());
        // A new open clears the old exit.
        check(state.open());
        equal(ComposeFocusState.Exit.NONE, state.exit());

        // Rotation or fold while expanding: jump to focused.
        equal(ComposeFocusState.Phase.FOCUSED, state.settle());
        equal(ComposeFocusState.Phase.FOCUSED, state.settle());
        // ... while collapsing: jump to the card.
        check(state.cancel());
        equal(ComposeFocusState.Phase.CARD, state.settle());
        check(!state.collapsed());
        equal(ComposeFocusState.Phase.CARD, state.settle());

        // Rebuilt activity (cover <-> inner screen) reopens without motion, once.
        check(state.restoreFocused());
        check(!state.restoreFocused());
        equal(ComposeFocusState.Phase.FOCUSED, state.phase());
        check(!state.open());
        check(state.send());
        check(state.collapsed());

        // TalkBack: one rule hides the page for a pairing request or an open editor.
        ComposeFocusState page = new ComposeFocusState();
        check(!page.hidesPage(false));
        check(page.hidesPage(true));
        check(page.open());
        check(page.hidesPage(false));
        check(page.expanded());
        check(page.hidesPage(false));
        check(page.cancel());
        // Collapsing gives the page back, unless a pairing request is showing.
        check(!page.hidesPage(false));
        check(page.hidesPage(true));
        check(page.collapsed());
        check(!page.hidesPage(false));
        check(page.hidesPage(true));
        // Ask-field focus after Close, never over a pairing request, never after Send.
        check(page.announcesAskField(false));
        check(!page.announcesAskField(true));
        check(page.open());
        check(page.send());
        check(page.collapsed());
        check(!page.announcesAskField(false));
        // Posted expand vs. a pairing request: open, then the collapse starts before the
        // posted expand callback runs. The stale callback must not start the expand (which
        // would cancel the collapse and leave the editor stuck in COLLAPSING, Close dead).
        ComposeFocusState race = new ComposeFocusState();
        check(race.open());
        int expand = race.token();
        check(race.current(expand, ComposeFocusState.Phase.EXPANDING));
        check(race.cancel()); // pairing request arrives
        check(!race.current(expand, ComposeFocusState.Phase.EXPANDING)); // posted expand: skip
        int collapse = race.token();
        check(race.current(collapse, ComposeFocusState.Phase.COLLAPSING)); // collapse end runs
        check(race.collapsed());
        equal(ComposeFocusState.Phase.CARD, race.phase());
        check(!race.visible());
        check(!race.current(collapse, ComposeFocusState.Phase.COLLAPSING));
        // A stale callback stays stale after a reopen, even though the phase matches again.
        check(race.open());
        check(!race.current(expand, ComposeFocusState.Phase.EXPANDING));
        int again = race.token();
        check(race.current(again, ComposeFocusState.Phase.EXPANDING));
        // Reaching FOCUSED keeps the token (the keyboard post may still run), settle bumps it.
        check(race.expanded());
        equal(again, race.token());
        check(race.current(again, ComposeFocusState.Phase.FOCUSED));
        equal(ComposeFocusState.Phase.FOCUSED, race.settle());
        equal(again, race.token()); // already at rest: nothing in flight changed course
        check(race.send());
        int sent = race.token();
        equal(ComposeFocusState.Phase.CARD, race.settle());
        check(!race.current(sent, ComposeFocusState.Phase.COLLAPSING)); // late collapse end

        // A pairing request on screen: no open, no restore, and a close has no motion.
        check(ComposeFocusState.mayOpen(false));
        check(!ComposeFocusState.mayOpen(true));
        check(ComposeFocusState.collapsesInstantly(false, true));
        check(ComposeFocusState.collapsesInstantly(true, false));
        check(!ComposeFocusState.collapsesInstantly(false, false));

        // A pairing request during an in-flight Close / Send collapse ends that
        // collapse at once (no 200 ms shrink over Allow / Not now); an open editor closes; the
        // plain card has nothing to do.
        ComposeFocusState pair = new ComposeFocusState();
        equal(ComposeFocusState.PairingAction.NONE, pair.pairingAction());
        check(pair.open());
        equal(ComposeFocusState.PairingAction.CLOSE, pair.pairingAction());
        check(pair.expanded());
        equal(ComposeFocusState.PairingAction.CLOSE, pair.pairingAction());
        check(pair.cancel()); // Close tapped: the shrink is running
        check(!pair.cancel()); // so closeComposeFocus() alone would return early here
        equal(ComposeFocusState.PairingAction.FINISH_COLLAPSE, pair.pairingAction());
        check(pair.collapsed()); // finishCollapseNow() -> endCollapse() -> finishComposeFocus()
        check(!pair.visible());
        check(!pair.announcesAskField(true)); // the pairing prompt keeps TalkBack's focus
        equal(ComposeFocusState.PairingAction.NONE, pair.pairingAction());
        check(pair.open());
        check(pair.send()); // Send collapsing
        equal(ComposeFocusState.PairingAction.FINISH_COLLAPSE, pair.pairingAction());
        check(pair.collapsed());

        // Resize decisions, taken before settle(): open editors rest focused and ask for the
        // keyboard again (the posted request went stale); a closing one ends through the
        // collapse's own cleanup, never settle()'s silent jump to CARD.
        ComposeFocusState resize = new ComposeFocusState();
        equal(ComposeFocusState.Resize.NONE, resize.resizeAction());
        check(!resize.reissuesImeAfterResize(false));
        check(!resize.reissuesImeAfterResize(true));
        check(resize.open());
        int firstIme = resize.token();
        equal(ComposeFocusState.Resize.REST_FOCUSED, resize.resizeAction());
        // The opening request has not brought the keyboard up yet: it is pending, reissue.
        check(resize.reissuesImeAfterResize(false));
        equal(ComposeFocusState.Phase.FOCUSED, resize.settle());
        check(!resize.current(firstIme, ComposeFocusState.Phase.FOCUSED)); // why it is reissued
        equal(ComposeFocusState.Resize.REST_FOCUSED, resize.resizeAction());
        check(resize.reissuesImeAfterResize(false)); // still never seen up
        // The keyboard came up; while it is up a resize asks again (the system may drop it).
        resize.imeVisibility(true);
        check(resize.reissuesImeAfterResize(true));
        // The reader put the keyboard away: a same-layout resize leaves it away.
        resize.imeVisibility(false);
        check(!resize.reissuesImeAfterResize(false));
        check(!resize.reissuesImeAfterResize(false)); // and on every later resize
        check(resize.reissuesImeAfterResize(true)); // they brought it back up themselves
        check(resize.cancel());
        equal(ComposeFocusState.Resize.FINISH_COLLAPSE, resize.resizeAction());
        check(!resize.reissuesImeAfterResize(false));
        check(!resize.reissuesImeAfterResize(true));
        // The cleanup path (finishComposeFocus) still sees COLLAPSING, so collapsed() runs and
        // TalkBack is sent back to the ask field.
        check(resize.collapsed());
        check(resize.announcesAskField(false));
        equal(ComposeFocusState.Resize.NONE, resize.resizeAction());
        // A new open starts a new opening request: pending again until the keyboard is seen.
        check(resize.open());
        check(resize.reissuesImeAfterResize(false));
        resize.imeVisibility(true);
        check(!resize.reissuesImeAfterResize(false));
        check(resize.cancel());
        check(resize.collapsed());
        // So does a restore after a rebuild.
        check(resize.restoreFocused());
        check(resize.reissuesImeAfterResize(false));
        check(resize.cancel());
        check(resize.collapsed());

        // A visibility report from before the keyboard appeared is not a dismissal: until a
        // report has seen it up, every resize asks again; once seen up and put away, it stays.
        ComposeFocusState early = new ComposeFocusState();
        check(early.open());
        early.imeVisibility(false);
        check(early.reissuesImeAfterResize(false));
        check(early.expanded());
        equal(ComposeFocusState.Phase.FOCUSED, early.settle());
        check(early.reissuesImeAfterResize(false));
        early.imeVisibility(true);
        check(early.reissuesImeAfterResize(true));
        early.imeVisibility(false);
        check(!early.reissuesImeAfterResize(false));
        check(early.reissuesImeAfterResize(true)); // brought back up by the reader
        check(early.cancel());
        early.imeVisibility(true); // a report while collapsing does not count for the next open
        check(early.collapsed());
        check(early.open());
        check(early.reissuesImeAfterResize(false));
        check(early.cancel());
        check(early.collapsed());

        // The Android 10 ordering (layouts, resizes, posted readings) is in Api29ImeSettleTest.

        // The Android 10 reading (screen px): system and stable bottom insets, the window's
        // bottom edge, the visible frame's bottom, and the floor. A 2000 px window with a
        // 126 px navigation bar and an 84 px floor (32 dp at 2.625x).
        int floor = 84;
        // The bar alone is not a keyboard, by either reading.
        check(!ComposeFocusState.imeVisibleOnApi29(126, 126, 2000, 2000 - 126, floor));
        // A full keyboard, by both readings.
        check(ComposeFocusState.imeVisibleOnApi29(126 + 800, 126, 2000, 2000 - 126 - 800, floor));
        // A short keyboard (well under 15% of a tall window) still counts.
        check(ComposeFocusState.imeVisibleOnApi29(126 + 150, 126, 2000, 2000 - 126 - 150, floor));
        // Either reading alone is enough: the insets ahead of the frame, or the other way.
        check(ComposeFocusState.imeVisibleOnApi29(126 + 150, 126, 2000, 2000 - 126, floor));
        check(ComposeFocusState.imeVisibleOnApi29(126, 126, 2000, 2000 - 126 - 150, floor));
        // At the floor counts; one pixel under does not.
        check(ComposeFocusState.imeVisibleOnApi29(126 + 84, 126, 2000, 2000 - 126, floor));
        check(!ComposeFocusState.imeVisibleOnApi29(126 + 83, 126, 2000, 2000 - 126 - 83, floor));
        // A short cover screen whose bar is a large share of it: still not a keyboard.
        check(!ComposeFocusState.imeVisibleOnApi29(120, 120, 600, 600 - 120, floor));
        check(ComposeFocusState.imeVisibleOnApi29(120 + 250, 120, 600, 600 - 120 - 250, floor));
        // A split-screen window lower on the screen: the frame is measured from its own edge.
        check(!ComposeFocusState.imeVisibleOnApi29(0, 0, 2000, 2000, floor));
        check(ComposeFocusState.imeVisibleOnApi29(0, 0, 2000, 2000 - 400, floor));
        // Nothing laid out yet, or no floor: no reading.
        check(!ComposeFocusState.imeVisibleOnApi29(0, 0, 0, 0, floor));
        check(!ComposeFocusState.imeVisibleOnApi29(900, 0, 2000, 1000, 0));
        editorClosesBeforeNotes();
        System.out.println("ComposeFocusStateTest: OK");
    }

    private static void editorClosesBeforeNotes() throws Exception {
        StringBuilder ran = new StringBuilder();
        check(ComposeFocusState.takeBack(true, true,
                () -> ran.append("editor"), () -> ran.append("notes")));
        equal("editor", ran.toString());
        ran.setLength(0);
        check(ComposeFocusState.takeBack(false, true,
                () -> ran.append("editor"), () -> ran.append("notes")));
        equal("notes", ran.toString());
        ran.setLength(0);
        check(!ComposeFocusState.takeBack(false, false,
                () -> ran.append("editor"), () -> ran.append("notes")));
        equal("", ran.toString());
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String callback = between(source, "private void registerFocusBack()",
                "private void unregisterFocusBack()");
        String pressed = between(source, "public void onBackPressed()",
                "private LinearLayout pageRoot()");
        for (String site : new String[]{callback, pressed}) {
            String args = callArgs(site, "ComposeFocusState.takeBack");
            int close = args.indexOf("closeComposeFocus(false)");
            int notes = args.indexOf("dismissNotesLayer()");
            if (close < 0 || notes < close) {
                throw new AssertionError("Back must close the focused editor, not the notes page");
            }
        }
    }

    private static String callArgs(String site, String name) {
        int call = site.indexOf(name + "(");
        if (call < 0) throw new AssertionError("Missing " + name);
        int start = call + name.length() + 1;
        int depth = 1;
        for (int i = start; i < site.length(); i++) {
            char c = site.charAt(i);
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return site.substring(start, i);
        }
        throw new AssertionError("Unclosed " + name);
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Missing " + start);
        return source.substring(from, to);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
