package os.opos.launcher;

final class AnswerRenderState {
    final String raw;
    final boolean provisional;

    AnswerRenderState(String raw, boolean provisional) {
        this.raw = raw;
        this.provisional = provisional;
    }

    static boolean provisional(String state, String finish) {
        switch (state) {
            case "answering":
            case "paused":
            case "cancelled":
            case "failed":
                return true;
            case "done":
                return "length".equals(finish);
            default:
                return false;
        }
    }

    static boolean needsRender(Object previous, String raw, boolean provisional) {
        if (!(previous instanceof AnswerRenderState)) return true;
        AnswerRenderState cached = (AnswerRenderState) previous;
        return cached.provisional != provisional || !cached.raw.equals(raw);
    }
}
