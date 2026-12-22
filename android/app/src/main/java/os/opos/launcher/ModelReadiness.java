package os.opos.launcher;

/** Whether a model row may say it is ready to ask. */
final class ModelReadiness {
    private ModelReadiness() {}

    /**
     * A computer model also needs a cable that is not unplugged, and no replug snapshot
     * still pending. The phone does not.
     */
    static boolean askReady(boolean reachable, boolean offline, boolean computerPane,
                            Boolean cableConnected, boolean awaitingReplug, boolean modelReady) {
        boolean cableReady = !computerPane
                || (!Boolean.FALSE.equals(cableConnected) && !awaitingReplug);
        return reachable && !offline && cableReady && modelReady;
    }
}
