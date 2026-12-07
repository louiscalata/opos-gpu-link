package os.opos.launcher;

final class AnswerRenderStateTest {
    public static void main(String[] args) {
        for (String state : new String[] {"queued", "waiting", "loading", "answering", "paused", "cancelled", "failed", "done"}) {
            String finish = state.equals("done") ? "length" : "";
            boolean provisional = AnswerRenderState.provisional(state, finish);
            check(provisional, state);
            checkText("Before\n**bold", "Before\nbold", provisional);
            checkText("Before\n(_ital", "Before\n(ital", provisional);
            checkText("Before\n_ital", "Before\nital", provisional);
            checkText("Before\nUse 2*3 for six", "Before\nUse 2*3 for six", provisional);
            checkText("Before\nsnake_case and a_b", "Before\nsnake_case and a_b", provisional);
            for (String marker : new String[] {"**", "*", "_", "`", "``"}) {
                checkText("Before\nStop " + marker, "Before\nStop ", provisional);
            }
        }
        String raw = "Before\n_config.yaml";
        boolean streaming = AnswerRenderState.provisional("answering", "");
        AnswerRenderState cached = new AnswerRenderState(raw, streaming, true);
        check(AnswerRenderState.needsRender(null, raw, streaming, true), "first snapshot");
        check(!AnswerRenderState.needsRender(cached, raw, streaming, true), "identical snapshot");
        check(AnswerRenderState.needsRender(cached, raw + "!", streaming, true), "added text");
        check(AnswerRenderState.needsRender(cached, raw, streaming, false), "changed answer start");
        for (String finish : new String[] {"stop", ""}) {
            boolean done = AnswerRenderState.provisional("done", finish);
            check(!done, "Done");
            check(AnswerRenderState.needsRender(cached, raw, done, true), "same text when Done");
            checkText(raw, raw, done);
            check(!AnswerRenderState.needsRender(new AnswerRenderState(raw, done, true), raw, done, true),
                    "repeated Done snapshot");
        }
        System.out.println("AnswerRenderStateTest: OK");
    }

    private static void checkText(String raw, String expected, boolean provisional) {
        String actual = AnswerMarkdownParser.parse(raw, true, provisional).text;
        check(expected.equals(actual), "Expected " + expected + " but got " + actual);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
