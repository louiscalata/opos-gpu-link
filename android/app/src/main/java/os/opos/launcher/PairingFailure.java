package os.opos.launcher;

/**
 * Why the last pairing request failed. It stays on the error line until the user acts or the
 * pairing state changes: a new request, or a reset of the pairing UI.
 */
final class PairingFailure {
    private String text = "";

    /** A request ended. An empty problem keeps the failure already shown. */
    void ended(String problem) {
        if (!problem.isEmpty()) text = problem;
    }

    void clear() {
        text = "";
    }

    /** An answer that needs attention comes first; the pairing failure returns once it clears. */
    String errorLine(String answerProblem) {
        return answerProblem.isEmpty() ? text : answerProblem;
    }
}
