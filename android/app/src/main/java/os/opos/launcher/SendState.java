package os.opos.launcher;

/**
 * Admits a Send only once its unresolved-ask marker is saved, and keeps the outcome attached
 * to the draft until that draft is edited or sent.
 */
final class SendState {
    enum Decision { ADMITTED, ALREADY_UNRESOLVED, SAVE_FAILED }
    enum Notice { NOT_SENT, UNCONFIRMED }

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

    private String noticeDraft;
    private Notice notice;
    private boolean unconfirmedAnnounced;

    Decision admit(Marker marker, String draft) {
        restore(null, null);
        if (marker.unresolved()) return Decision.ALREADY_UNRESOLVED;
        if (marker.commitUnresolved()) return Decision.ADMITTED;
        marker.clearUnresolved();
        rememberNotSent(draft);
        return Decision.SAVE_FAILED;
    }

    void rememberNotSent(String draft) { restore(draft, Notice.NOT_SENT); }

    boolean rememberUnconfirmed(long ownerToken, long resultToken,
                                long revision, long submittedRevision, String draft, String current) {
        if (!mayClearDraft(ownerToken, resultToken, revision, submittedRevision, draft, current)) {
            return false;
        }
        restore(draft, Notice.UNCONFIRMED);
        return true;
    }

    Notice notice() { return notice; }

    boolean unconfirmedAnnounced() { return unconfirmedAnnounced; }

    boolean takeUnconfirmedAnnouncement() {
        if (notice != Notice.UNCONFIRMED || unconfirmedAnnounced) return false;
        unconfirmedAnnounced = true;
        return true;
    }

    String noticeDraft() { return noticeDraft; }

    /** True when this edit ends the notice. */
    boolean draftChanged(String draft) {
        if (noticeDraft == null || noticeDraft.equals(draft)) return false;
        restore(null, null);
        return true;
    }

    void restore(String saved, Notice savedNotice) {
        unconfirmedAnnounced = false;
        noticeDraft = saved;
        notice = saved == null ? null : savedNotice;
    }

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
