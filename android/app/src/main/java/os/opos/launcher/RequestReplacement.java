package os.opos.launcher;

final class RequestReplacement {
    private RequestReplacement() {}

    static boolean allNewer(double oldestReplacementSeconds, long submittedAtMs) {
        // The service reports integer wall-clock seconds, so allow a wall-clock second of overlap.
        return submittedAtMs > 0 && Double.isFinite(oldestReplacementSeconds)
                && oldestReplacementSeconds > submittedAtMs / 1000 + 1;
    }
}
