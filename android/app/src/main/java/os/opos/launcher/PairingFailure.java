package os.opos.launcher;

/**
 * Why the last pairing request failed. It stays on the error line until the user acts or the
 * pairing state changes: a new request, or a reset of the pairing UI.
 */
final class PairingFailure {
    private String text = "";

    void ended(boolean allowResponseLost, boolean paired, String actionProblem, String expiry) {
        if (allowResponseLost && paired) {
            clear();
            return;
        }
        String problem = actionProblem.isEmpty() ? expiry : actionProblem;
        if (!problem.isEmpty()) text = problem;
    }

    String retryErrorLine(String retryProblem) {
        return text.isEmpty() ? retryProblem : text;
    }

    void clear() {
        text = "";
    }

    /** An answer that needs attention comes first; the pairing failure returns once it clears. */
    String errorLine(String answerProblem) {
        return answerProblem.isEmpty() ? text : answerProblem;
    }
}
