package os.opos.launcher;

/**
 * Admits a Send only once its unresolved-ask marker is saved, and remembers the draft a failed
 * save refused so its notice lasts until that draft is edited or sent.
 */
final class SendState {
    enum Decision { ADMITTED, ALREADY_UNRESOLVED, SAVE_FAILED }

    static final class MarkerOwner {
        private long version;

        long admitted() { return ++version; }

        void reset() { version++; }

        boolean owns(long attempt) { return attempt == version; }
    }

    interface Marker {
        boolean unresolved();
        boolean commitUnresolved();
        void clearUnresolved();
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
