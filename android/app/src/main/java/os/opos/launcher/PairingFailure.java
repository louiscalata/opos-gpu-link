package os.opos.launcher;

final class PairingFailure {
    private enum LostDecision { NONE, ALLOW, DENY }

    private String text = "";
    private LostDecision lostDecision = LostDecision.NONE;
    private String requestCode = "";

    void responseLost(boolean allowing, String code) {
        lostDecision = allowing ? LostDecision.ALLOW : LostDecision.DENY;
        requestCode = PairingPrompt.formatCode(code);
    }

    void observe(String code, int seconds, long sinceReportedMs, boolean pending,
                 boolean paired, String actionProblem, String expiry) {
        String formattedCode = PairingPrompt.formatCode(code);
        if (pending && !formattedCode.isEmpty() && !requestCode.isEmpty()
                && !requestCode.equals(formattedCode)) {
            clear();
        }
        if (pending && requestCode.isEmpty()) requestCode = formattedCode;
        if (!pending && lostDecision == LostDecision.ALLOW && paired
                || !pending && lostDecision == LostDecision.DENY && !paired) {
            clear();
            return;
        }
        if (!pending && lostDecision != LostDecision.NONE && !text.isEmpty()) return;
        String problem = pending ? actionProblem
                : PairingPrompt.lapsed(seconds, sinceReportedMs) ? expiry : actionProblem;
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
        requestCode = "";
    }
}
