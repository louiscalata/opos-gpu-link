package os.opos.launcher;

/**
 * Pure helper that decides which {@link ExpandedReaderPosition} should be written into
 * the saved instance state.
 *
 * <p>Android calls {@code onStop()} <em>before</em> {@code onSaveInstanceState()} on
 * activity relaunch (rotation / fold). Our {@code onStop()} clears the newspaper
 * content, which blanks every {@code PaneViews.renderedAnswerId} and empties the
 * expanded reader. If {@code onSaveInstanceState()} then reads the live UI it would
 * store an empty answerId, and the restore would drop the reader because
 * {@code ExpandedReaderPosition.matches("")} is false.
 *
 * <p>The gate therefore remembers the position captured at the very start of
 * {@code onStop()} and falls back to it whenever the live position is blanked.
 * No Android imports: this class is unit-testable on the JVM.
 */
final class ExpandedReaderSaveGate {

    private ExpandedReaderPosition remembered;

    /**
     * Remembers the live position captured at the very start of {@code onStop()}.
     * A null position, or one without a usable answerId, is ignored (stored as null).
     */
    void stopped(ExpandedReaderPosition live) {
        remembered = usable(live);
    }

    /** Forgets the remembered position (called from {@code onStart()}). */
    void started() {
        remembered = null;
    }

    /**
     * Returns the first candidate with a non-empty answerId, in the order
     * live, remembered (captured at stop), pending; otherwise null.
     */
    ExpandedReaderPosition forSave(ExpandedReaderPosition live, ExpandedReaderPosition pending) {
        ExpandedReaderPosition candidate = usable(live);
        if (candidate == null) candidate = usable(remembered);
        if (candidate == null) candidate = usable(pending);
        return candidate;
    }

    private static ExpandedReaderPosition usable(ExpandedReaderPosition position) {
        if (position == null) return null;
        String answerId = position.answerId();
        if (answerId == null || answerId.isEmpty()) return null;
        return position;
    }
}
