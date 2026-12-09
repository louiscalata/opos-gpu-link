package os.opos.launcher;

final class AnswerRenderState {
    final String raw;
    final boolean provisional, answerStart;

    AnswerRenderState(String raw, boolean provisional, boolean answerStart) {
        this.raw = raw;
        this.provisional = provisional;
        this.answerStart = answerStart;
    }

    static boolean provisional(String state, String finish) {
        return PcPausePolicy.openState(state) || "cancelled".equals(state) || "failed".equals(state)
                || ("done".equals(state) && "length".equals(finish));
    }

    static boolean needsRender(Object previous, String raw, boolean provisional, boolean answerStart) {
        if (!(previous instanceof AnswerRenderState)) return true;
        AnswerRenderState cached = (AnswerRenderState) previous;
        return cached.provisional != provisional || cached.answerStart != answerStart || !cached.raw.equals(raw);
    }
}
