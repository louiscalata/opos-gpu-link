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
        rememberNotSent(draft);
        return Decision.SAVE_FAILED;
    }

    void rememberNotSent(String draft) { notSentDraft = draft; }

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

    static boolean confirmedNotStarted(int status, int version, boolean notStarted,
                                       String returnedId, String expectedId,
                                       String returnedEpoch, String expectedEpoch) {
        return status >= 400 && status < 500 && version == 2 && notStarted
                && expectedId != null && expectedId.matches("[0-9a-f]{32}")
                && expectedId.equals(returnedId)
                && expectedEpoch != null && expectedEpoch.matches("[0-9a-f]{32}")
                && expectedEpoch.equals(returnedEpoch);
    }

    static boolean mayClearDraft(long ownerToken, long resultToken, long revision,
                                 long submittedRevision, String draft, String current) {
        return ownerToken != 0 && ownerToken == resultToken && draft != null
                && submittedRevision == revision && draft.equals(current);
    }
}
