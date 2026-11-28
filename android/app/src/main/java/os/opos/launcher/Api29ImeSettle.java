package os.opos.launcher;

/**
 * Android 10's keyboard visibility for the open editor. The insets there carry no IME
 * visibility, so MainActivity takes a reading of the root insets and the visible display frame
 * ({@link ComposeFocusState#imeVisibleOnApi29}) in a callback posted from the global-layout
 * listener, after the layout pass is over. This class holds the bookkeeping around those
 * posted readings and has no Android types, so the order of layouts, resizes and readings is
 * host-tested.
 *
 * <p>A keyboard coming up is recorded from the first posted reading that sees it. A dismissal
 * is recorded only from a settled reading: a posted reading where both the inset and the frame
 * signals put the keyboard below the floor, with no window resize since the previous reading.
 * During a fold, rotation or window resize a reading can briefly say "hidden"; that reading
 * keeps the last "up" and asks for one more posted reading, so a real dismissal is still
 * recorded once the resize is over and never leaves a stale "up" behind.
 */
final class Api29ImeSettle {
    /** What the caller does with a posted reading. */
    enum Settled {
        /** The keyboard is up: record it (and tell ComposeFocusState it was seen up). */
        UP,
        /** Settled and hidden: record the keyboard as away. */
        HIDDEN,
        /** Hidden, but a resize ran since the previous reading: keep "up", post one more reading. */
        RECHECK
    }

    /** A reading is posted and has not run yet. */
    private boolean posted;
    /** A window resize ran since the last reading; the next hidden reading is not settled. */
    private boolean resizedSinceReading;

    /**
     * The decision for one posted reading.
     *
     * @param visibleBefore the last recorded visibility
     * @param reading this reading ({@link ComposeFocusState#imeVisibleOnApi29}): false only
     *     when both the inset and the frame signals are below the floor
     * @param resizedSinceReading a window resize ran since the previous reading
     */
    static Settled decide(boolean visibleBefore, boolean reading, boolean resizedSinceReading) {
        if (reading) return Settled.UP;
        if (visibleBefore && resizedSinceReading) return Settled.RECHECK;
        return Settled.HIDDEN;
    }

    /** A global layout, or a recheck: true when the caller must post a reading (one at a time). */
    boolean schedule() {
        if (posted) return false;
        posted = true;
        return true;
    }

    /** A window resize ran (settleComposeFocus), before or after a reading was posted. */
    void resized() {
        resizedSinceReading = true;
    }

    /** The posted reading ran. */
    Settled settled(boolean visibleBefore, boolean reading) {
        boolean resized = resizedSinceReading;
        posted = false;
        resizedSinceReading = false;
        return decide(visibleBefore, reading, resized);
    }

    /** The posted reading ran with no editor to read for: nothing is recorded. */
    void dropped() {
        posted = false;
        resizedSinceReading = false;
    }
}
