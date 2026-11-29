package os.opos.launcher;

/** Keeps on-phone Retry available while an independent computer lane has lost its cable. */
final class RetryControls {
    private RetryControls() {}

    static boolean laneEnabled(String pane, Boolean cableConnected, boolean laneReady,
                               boolean reachable, boolean acting, boolean quitting) {
        return reachable && !acting && !quitting && laneReady
                && (!PaneKeys.pc(pane) || !Boolean.FALSE.equals(cableConnected));
    }

    /** Names Retry only while a selected lane with no answer ID keeps the page-level Retry shown. */
    static int missingAnswerMessage(boolean selectedLaneMissing) {
        return selectedLaneMissing ? R.string.answer_id_missing : R.string.answer_id_missing_no_retry;
    }
}
