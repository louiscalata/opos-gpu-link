package os.opos.launcher;

final class PairingFailure {
    private enum LostDecision { NONE, ALLOW, DENY }

    private String text = "";
    private LostDecision lostDecision = LostDecision.NONE;

    void responseLost(boolean allowing) {
        lostDecision = allowing ? LostDecision.ALLOW : LostDecision.DENY;
    }

    void ended(boolean paired, String actionProblem, String expiry) {
        if (lostDecision == LostDecision.ALLOW && paired
                || lostDecision == LostDecision.DENY && !paired) {
            clear();
            return;
        }
        if (lostDecision != LostDecision.NONE) return;
        String problem = actionProblem.isEmpty() ? expiry : actionProblem;
        if (!problem.isEmpty()) text = problem;
    }

    String errorLine(String answerProblem) {
        return errorLine(answerProblem, "");
    }

    String errorLine(String answerProblem, String retryProblem) {
        if (!answerProblem.isEmpty()) return answerProblem;
        return text.isEmpty() ? retryProblem : text;
    }

    void clear() {
        text = "";
        lostDecision = LostDecision.NONE;
    }
}
