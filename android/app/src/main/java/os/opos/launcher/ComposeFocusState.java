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

    /** After the activity is rebuilt with the editor open, reopen it without motion. */
    boolean restoreFocused() {
        if (phase != Phase.CARD) return false;
        phase = Phase.FOCUSED;
        exit = Exit.NONE;
        generation++;
        return true;
    }
}
