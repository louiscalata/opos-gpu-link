package os.opos.launcher;

final class RequestReplacement {
    private RequestReplacement() {}

    static boolean allNewer(double oldestReplacementSeconds, long submittedAtMs,
                            boolean sameIdentifiedRequest) {
        if (submittedAtMs <= 0 || oldestReplacementSeconds <= 0
                || !Double.isFinite(oldestReplacementSeconds)) return false;
        long submittedSeconds = submittedAtMs / 1000;
        // All IDs changed and a single request owns the replacements, even within one clock tick.
        if (sameIdentifiedRequest) return oldestReplacementSeconds >= submittedSeconds;
        return oldestReplacementSeconds > submittedSeconds + 1;
    }
}
