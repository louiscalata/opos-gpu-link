package os.opos.launcher;

public final class ComposeFocusStateTest {
    public static void main(String[] args) {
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

        // Codex #177: a pairing request during an in-flight Close / Send collapse ends that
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

        // The request's own result (showSoftInput's ResultReceiver) is an acknowledgment only:
        // it is kept, but never stands for "seen up", so it never stops a reissue by itself.
        ComposeFocusState api29 = new ComposeFocusState();
        check(api29.open());
        int request = api29.token();
        check(!api29.imeRequestAcknowledged());
        check(api29.reissuesImeAfterResize(false)); // the request has not answered yet
        api29.imeRequestResult(request, false); // refused / hidden: still wanted
        check(!api29.imeRequestAcknowledged());
        check(api29.reissuesImeAfterResize(false));
        api29.imeRequestResult(request, true); // shown (or already up)
        check(api29.imeRequestAcknowledged());
        check(api29.expanded());
        // Review #180 follow-up: RESULT_SHOWN landed, but the observed visibility has not
        // caught up (no report yet, or the last one still says hidden). A resize in that gap
        // must reissue: the keyboard is not visibly open, and was never seen put away.
        check(api29.reissuesImeAfterResize(false));
        api29.imeVisibility(false); // a report from before the keyboard appeared
        check(api29.reissuesImeAfterResize(false));
        equal(ComposeFocusState.Phase.FOCUSED, api29.settle());
        check(api29.reissuesImeAfterResize(false)); // and on a later resize, still unseen
        // The observed state catches up: seen up, then the reader puts it away. Only now is a
        // "not up" deliberate, and a resize leaves it away.
        api29.imeVisibility(true);
        check(api29.reissuesImeAfterResize(true));
        api29.imeVisibility(false);
        check(!api29.reissuesImeAfterResize(false));
        check(!api29.reissuesImeAfterResize(false)); // and on every later resize
        // A further "shown" answer does not undo the reader's dismissal either.
        api29.imeRequestResult(api29.token(), true);
        check(!api29.reissuesImeAfterResize(false));
        // A result for an earlier request (stale token) or after the editor closed is ignored.
        check(api29.cancel());
        check(api29.collapsed());
        api29.imeRequestResult(request, true);
        check(!api29.imeRequestAcknowledged());
        check(api29.open());
        check(!api29.imeRequestAcknowledged()); // a new open starts unacknowledged
        api29.imeRequestResult(request, true); // from the previous open
        check(!api29.imeRequestAcknowledged());
        check(api29.reissuesImeAfterResize(false));
        int second = api29.token();
        check(api29.cancel());
        api29.imeRequestResult(second, true); // arrives while collapsing
        check(!api29.imeRequestAcknowledged());
        check(api29.collapsed());
        check(api29.restoreFocused());
        check(api29.reissuesImeAfterResize(false)); // the restore's own request is pending
        api29.imeRequestResult(api29.token(), true);
        check(api29.imeRequestAcknowledged());
        check(api29.reissuesImeAfterResize(false)); // acknowledged, but not yet seen up
        api29.imeVisibility(true);
        api29.imeVisibility(false);
        check(!api29.reissuesImeAfterResize(false)); // seen up, then put away
        check(api29.cancel());
        check(api29.collapsed());

        // The same race when the observed report arrives first and says "up": the ack after
        // it changes nothing, and a dismissal is still honoured.
        ComposeFocusState order = new ComposeFocusState();
        check(order.open());
        order.imeVisibility(true);
        order.imeRequestResult(order.token(), true);
        check(order.reissuesImeAfterResize(true));
        order.imeVisibility(false);
        check(!order.reissuesImeAfterResize(false));
        check(order.cancel());
        check(order.collapsed());

        // Review #180: on Android 10 the request's result alone used to stand for "came up",
        // and imeVisibleBefore was always false there, so an open keyboard dropped by a resize
        // was never asked for again. The frame reading now reports visibility on API 29 too;
        // all four cases after a successful request, same as API 30+:
        ComposeFocusState combos = new ComposeFocusState();
        check(combos.open());
        // 1. Request pending (no result, never seen), keyboard not up: reissue.
        check(combos.reissuesImeAfterResize(false));
        // 2. Request pending, keyboard already reported up: reissue (the system may drop it).
        check(combos.reissuesImeAfterResize(true));
        combos.imeRequestResult(combos.token(), true);
        check(combos.expanded());
        // Acknowledged but not yet seen up, not up at the resize: reissue (not a dismissal).
        check(combos.reissuesImeAfterResize(false));
        // 3. Came up and still up when the resize arrives: reissue.
        combos.imeVisibility(true);
        check(combos.reissuesImeAfterResize(true));
        // 4. Came up, then the reader put it away: stay away.
        combos.imeVisibility(false);
        check(!combos.reissuesImeAfterResize(false));
        // A successful request no longer hides an open keyboard: up again, reissue again.
        combos.imeVisibility(true);
        check(combos.reissuesImeAfterResize(true));
        check(combos.cancel());
        check(combos.collapsed());

        // The Android 10 frame reading (screen px). A 2000 px window at the screen's top with
        // a 126 px navigation bar: the bar alone is not a keyboard; an 800 px keyboard is.
        check(!ComposeFocusState.imeVisibleFromFrame(2000, 2000, 2000 - 126, 126));
        check(ComposeFocusState.imeVisibleFromFrame(2000, 2000, 2000 - 126 - 800, 126));
        // Exactly at the 15% line is not enough; one pixel past it is.
        check(!ComposeFocusState.imeVisibleFromFrame(2000, 2000, 2000 - 126 - 300, 126));
        check(ComposeFocusState.imeVisibleFromFrame(2000, 2000, 2000 - 126 - 301, 126));
        // A short cover screen whose bar is over 15% of its height: still not a keyboard.
        check(!ComposeFocusState.imeVisibleFromFrame(600, 600, 600 - 120, 120));
        check(ComposeFocusState.imeVisibleFromFrame(600, 600, 600 - 120 - 250, 120));
        // A split-screen window lower on the screen: measured from its own bottom edge.
        check(!ComposeFocusState.imeVisibleFromFrame(2000, 1000, 2000, 0));
        check(ComposeFocusState.imeVisibleFromFrame(2000, 1000, 2000 - 400, 0));
        // Not laid out yet: no reading.
        check(!ComposeFocusState.imeVisibleFromFrame(0, 0, 0, 0));
        System.out.println("ComposeFocusStateTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
