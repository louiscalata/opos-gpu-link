package os.opos.launcher;

/**
 * Why the last pairing request failed. It stays on the error line until the user acts or the
 * pairing state changes: a new request, a reset of the pairing UI, or a forgotten computer.
 */
final class PairingFailure {
    private String text = "";

    String text() {
        return text;
    }

    /** A request ended. An empty problem keeps the failure already shown. */
    void ended(String problem) {
        if (!problem.isEmpty()) text = problem;
    }

    void clear() {
        text = "";
    }

    /** Only a tapped Retry is a user action; an automatic retry keeps the failure. */
    void retried(boolean automatic) {
        if (!automatic) clear();
    }

    /** An answer that needs attention comes first; the pairing failure returns once it clears. */
    String errorLine(String answerProblem) {
        return answerProblem.isEmpty() ? text : answerProblem;
    }
}
