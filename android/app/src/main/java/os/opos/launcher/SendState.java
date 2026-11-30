package os.opos.launcher;

/**
 * Admits a Send only once its unresolved-ask marker is saved, and remembers the draft a failed
 * save refused so its notice lasts until that draft is edited or sent.
 */
final class SendState {
    enum Decision { ADMITTED, ALREADY_UNRESOLVED, SAVE_FAILED }

    static final class MarkerOwner {
        private long version;
        private boolean started;

        synchronized long admitted() {
            started = false;
            return ++version;
        }

        synchronized void reset() {
            started = false;
            version++;
        }

        synchronized boolean owns(long attempt) { return attempt == version; }

        synchronized boolean start(long attempt) {
            if (!owns(attempt) || started) return false;
            started = true;
            return true;
        }

        /** Only clear an owned marker when the executor has not begun its POST. */
        synchronized void cancelQueued(long attempt, Runnable clearMarker) {
            if (attempt == 0 || !owns(attempt) || started) return;
            clearMarker.run();
            reset();
        }
    }

    interface Marker {
        boolean unresolved();
        boolean commitUnresolved();
        void clearUnresolved();
    }

    /** A stopped activity may not silently admit a stale retry after its GET returns. */
    static final class RetryPreflight {
        private boolean pending;

        void begin() { pending = true; }

        boolean complete() {
            boolean active = pending;
            pending = false;
            return active;
        }

        String savedNotice(String currentDraft, String existingNotice) {
            return pending ? currentDraft : existingNotice;
        }
    }

    private String notSentDraft;

    Decision admit(Marker marker, String draft) {
        notSentDraft = null;
        if (marker.unresolved()) return Decision.ALREADY_UNRESOLVED;
        if (marker.commitUnresolved()) return Decision.ADMITTED;
        marker.clearUnresolved();
        notSentDraft = draft;
        return Decision.SAVE_FAILED;
    }

    boolean notSent() { return notSentDraft != null; }

    String refreshError(String snapshotError, String notice) {
        return snapshotError.isEmpty() && notSent() ? notice : snapshotError;
    }

    /** The draft whose Send was refused; null once it is edited or sent. */
    String notSentDraft() { return notSentDraft; }

    /** True when this edit ends the notice. */
    boolean draftChanged(String draft) {
        if (notSentDraft == null || notSentDraft.equals(draft)) return false;
        notSentDraft = null;
        return true;
    }

    void restore(String saved) { notSentDraft = saved; }
}
