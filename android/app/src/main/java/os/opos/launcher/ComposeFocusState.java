package os.opos.launcher;

/**
 * The focused editor's life: CARD -> EXPANDING -> FOCUSED -> COLLAPSING (sent or cancelled)
 * -> CARD. Every transition is a guarded call that returns false when it does not apply,
 * so double taps, a second Send, or a late animation end cannot run twice.
 */
final class ComposeFocusState {
    enum Phase { CARD, EXPANDING, FOCUSED, COLLAPSING }

    enum Exit { NONE, SENT, CANCELLED }

    private Phase phase = Phase.CARD;
    private Exit exit = Exit.NONE;
    /** Bumped by every open, Send, cancel, collapse, settle and restore (not by expanded()). */
    private int generation;
    /**
     * A visibility report (insets on API 30+, the visible display frame on Android 10) has seen
     * the keyboard up since this open. Only this decides whether a later "not up" was the
     * reader putting it away.
     */
    private boolean imeSeenUp;
    /**
     * The opening request answered "shown" (showSoftInput's result) since this open. Kept apart
     * from {@link #imeSeenUp}: the answer can arrive before the view's visibility catches up,
     * so it never stands for "seen up" and never stops a reissue on its own.
     */
    private boolean imeRequestAcked;

    Phase phase() {
        return phase;
    }

    /** Why the last collapse started; NONE until the first one. */
    Exit exit() {
        return exit;
    }

    /**
     * A token for posted or animated callbacks. Take it when the callback is scheduled and
     * pass it to {@link #current} when it runs: a later open, Send, cancel or settle makes it stale.
     */
    int token() {
        return generation;
    }

    /** True only if nothing has changed course since {@code token} and the phase still matches. */
    boolean current(int token, Phase expected) {
        return token == generation && phase == expected;
    }

    /** The editor is on screen and takes typing (expanding counts: typing may start early). */
    boolean editing() {
        return phase == Phase.EXPANDING || phase == Phase.FOCUSED;
    }

    /** Anything other than the plain card: the scrim and editor layer are shown. */
    boolean visible() {
        return phase != Phase.CARD;
    }

    /** Tap on the ask field. Ignored unless the card is at rest (double tap, mid-collapse). */
    boolean open() {
        if (phase != Phase.CARD) return false;
        phase = Phase.EXPANDING;
        exit = Exit.NONE;
        imeSeenUp = false;
        imeRequestAcked = false;
        generation++;
        return true;
    }

    /** The expand animation ended (or was skipped). */
    boolean expanded() {
        if (phase != Phase.EXPANDING) return false;
        phase = Phase.FOCUSED;
        return true;
    }

    /** Send from the editor; allowed while it is still expanding. A second Send is ignored. */
    boolean send() {
        if (!editing()) return false;
        phase = Phase.COLLAPSING;
        exit = Exit.SENT;
        generation++;
        return true;
    }

    /** Back, a tap on the scrim, Close, or the keyboard hidden over an empty question. */
    boolean cancel() {
        if (!editing()) return false;
        phase = Phase.COLLAPSING;
        exit = Exit.CANCELLED;
        generation++;
        return true;
    }

    /**
     * The keyboard went away. Only an empty, fully open editor closes; with words in it the
     * reader may just be looking at the page. While expanding the keyboard is not up yet.
     */
    boolean closesOnImeHidden(boolean textEmpty) {
        return phase == Phase.FOCUSED && textEmpty;
    }

    /** The collapse animation ended (or was skipped). */
    boolean collapsed() {
        if (phase != Phase.COLLAPSING) return false;
        phase = Phase.CARD;
        generation++;
        return true;
    }

    /** Only a cancelled editor hands its words back; a sent one leaves the draft to the ask. */
    boolean returnsText() {
        return exit == Exit.CANCELLED;
    }

    /**
     * The one rule for the page behind: TalkBack skips it while a pairing request shows or
     * while the editor is open (expanding or focused); a collapsing editor gives it back.
     */
    boolean hidesPage(boolean pairingShowing) {
        return pairingShowing || editing();
    }

    /**
     * After a cancelled editor has collapsed, TalkBack goes back to the ask field, unless a
     * pairing request is showing: its prompt keeps the focus.
     */
    boolean announcesAskField(boolean pairingShowing) {
        return returnsText() && !pairingShowing;
    }

    /**
     * Rotation, fold, window resize or a cover-screen switch: any motion in flight jumps to
     * its end so the layout is rebuilt from a resting state. Returns the resting phase.
     */
    Phase settle() {
        if (phase == Phase.EXPANDING || phase == Phase.COLLAPSING) generation++;
        if (phase == Phase.EXPANDING) phase = Phase.FOCUSED;
        else if (phase == Phase.COLLAPSING) phase = Phase.CARD;
        return phase;
    }

    /**
     * A pairing request needs its Allow / Not now on screen: the editor never opens, and is never
     * restored after a rebuild, while one is showing.
     */
    static boolean mayOpen(boolean pairingShowing) {
        return !pairingShowing;
    }

    /**
     * A collapse with no motion: reduced motion, or a pairing request is showing (the editor
     * layer sits above everything, so it must be gone at once, not after a 200 ms shrink).
     */
    static boolean collapsesInstantly(boolean reducedMotion, boolean pairingShowing) {
        return reducedMotion || pairingShowing;
    }

    /** What a pairing request arriving now does with the editor. */
    enum PairingAction {
        /** The plain card: nothing to put away. */
        NONE,
        /** Open (expanding or focused): close it, with no motion (see collapsesInstantly). */
        CLOSE,
        /**
         * A Close or Send is already shrinking the layer: end it now (cancel the motion, hide
         * the layer, same cleanup as the animation's end), so it never covers Allow / Not now.
         */
        FINISH_COLLAPSE
    }

    PairingAction pairingAction() {
        switch (phase) {
            case EXPANDING:
            case FOCUSED:
                return PairingAction.CLOSE;
            case COLLAPSING:
                return PairingAction.FINISH_COLLAPSE;
            default:
                return PairingAction.NONE;
        }
    }

    /** What a window resize does with the editor, decided before {@link #settle()} runs. */
    enum Resize {
        /** The plain card: nothing to do. */
        NONE,
        /** Expanding or focused: rest open, re-lay out, and ask for the keyboard again. */
        REST_FOCUSED,
        /** Collapsing: end through the same cleanup as the collapse animation's end. */
        FINISH_COLLAPSE
    }

    Resize resizeAction() {
        switch (phase) {
            case EXPANDING:
            case FOCUSED:
                return Resize.REST_FOCUSED;
            case COLLAPSING:
                return Resize.FINISH_COLLAPSE;
            default:
                return Resize.NONE;
        }
    }

    /**
     * The keyboard's visibility while the editor is open: from the editor layer's insets on
     * API 30 and up, and from the visible display frame on Android 10
     * ({@link #imeVisibleFromFrame}).
     */
    void imeVisibility(boolean visible) {
        if (visible && editing()) imeSeenUp = true;
    }

    /**
     * Android 10 has no IME visibility in the insets: the keyboard is up when it covers more
     * than {@link #FRAME_IME_FRACTION} of the window's height, counting only what the visible
     * display frame loses below the stable navigation bar (so a bar alone, even on a short
     * cover screen, never reads as a keyboard). All values are screen pixels.
     *
     * @param rootBottomPx the window's bottom edge on screen
     * @param rootHeightPx the window's height
     * @param visibleBottomPx the visible display frame's bottom (getWindowVisibleDisplayFrame)
     * @param stableBottomInsetPx the stable bottom inset (the navigation bar)
     */
    static boolean imeVisibleFromFrame(int rootBottomPx, int rootHeightPx, int visibleBottomPx,
            int stableBottomInsetPx) {
        if (rootHeightPx <= 0) return false;
        int covered = rootBottomPx - visibleBottomPx - Math.max(0, stableBottomInsetPx);
        return covered > rootHeightPx * FRAME_IME_FRACTION;
    }

    /** The share of the window a keyboard covers at least (every soft keyboard is far taller). */
    static final float FRAME_IME_FRACTION = 0.15f;

    /**
     * The answer to our own keyboard request (showSoftInput's result), on every API level.
     * {@code shown}: the system says the keyboard is up (shown, or already up). It is recorded
     * as an acknowledgment only: it can arrive before the view's observed visibility updates,
     * and a resize in that gap must still reissue, so it does not count as "seen up".
     * Ignored when the editor changed course since {@code token} was taken for the request.
     */
    void imeRequestResult(int token, boolean shown) {
        if (shown && token == generation && editing()) imeRequestAcked = true;
    }

    /**
     * The editor is open and its opening request has answered "shown" since this open (see
     * {@link #imeRequestResult}). False once the editor closes.
     */
    boolean imeRequestAcknowledged() {
        return imeRequestAcked && editing();
    }

    /**
     * After a resize, ask for the keyboard again only for an open editor where it is still
     * wanted: no visibility report has seen it up yet (a resize while expanding makes the
     * posted request stale), or it was up just before the resize (the system may drop it). A
     * reader who put the keyboard away after it was seen up does not get it back on a resize.
     * "Seen up" comes only from the visibility reports (insets on API 30+, the visible display
     * frame on Android 10). The request's own "shown" answer does not count: it can land
     * before the observed visibility updates, and a resize in that gap would otherwise skip
     * the reissue with the keyboard not visibly open. The four cases: not seen and hidden,
     * reissue; not seen and up, reissue; seen and still up, reissue (the system may drop it);
     * seen and put away, leave it away.
     *
     * @param imeVisibleBefore the keyboard was up when the resize arrived (every API level)
     */
    boolean reissuesImeAfterResize(boolean imeVisibleBefore) {
        if (resizeAction() != Resize.REST_FOCUSED) return false;
        return imeVisibleBefore || !imeSeenUp;
    }

    /** After the activity is rebuilt with the editor open, reopen it without motion. */
    boolean restoreFocused() {
        if (phase != Phase.CARD) return false;
        phase = Phase.FOCUSED;
        exit = Exit.NONE;
        imeSeenUp = false;
        imeRequestAcked = false;
        generation++;
        return true;
    }
}
