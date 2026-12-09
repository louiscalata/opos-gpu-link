package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class AskRequestBodyTest {
    private static final UUID UUID_FIXTURE = UUID.fromString("12345678-1234-1234-abcd-123456789abc");
    private static final String EPOCH = "0123456789abcdef0123456789abcdef";

    public static void main(String[] args) {
        String question = "Explain \"a/b\"\n café 😀";
        List<String> panes = List.of("second", "first");
        // Complete ordered payloads from e7b1fdb with a fixed UUID.
        var action = Map.entry("action", "ask");
        var plainQuestion = Map.entry("question", question);
        var paneArray = Map.entry("panes", List.of("second", "first"));
        var id = Map.entry("request_id", "1234567812341234abcd123456789abc");
        var epoch = Map.entry("request_id_epoch", "0123456789abcdef0123456789abcdef");

        check(List.of(action, plainQuestion, paneArray),
                AskRequestBody.build(FollowUpPolicy.resolve(" " + question + " ", "Previous"),
                        null, panes, 0, "", () -> { throw new AssertionError("Unexpected UUID"); }));
        String repeated = FollowUpPolicy.resolve("Again!", question);
        check(List.of(action, plainQuestion, paneArray, id),
                AskRequestBody.build(repeated, null, panes, 1, EPOCH, () -> UUID_FIXTURE));
        check(List.of(action, plainQuestion, paneArray, id, epoch),
                AskRequestBody.build(question, null, panes, 2, EPOCH, () -> UUID_FIXTURE));
        check(List.of(action, plainQuestion, paneArray, id),
                AskRequestBody.build(question, null, panes, 2, "invalid", () -> UUID_FIXTURE));

        String submitted = "Context\r\nQuestion:\n" + question;
        FollowUpSubmission followUp = new FollowUpSubmission(submitted, question, "parent")
                .withAcceptedWire(submitted.replace("\r", ""));
        check(List.of(action, Map.entry("question", submitted), paneArray, id, epoch),
                AskRequestBody.build(question, followUp, panes, 2, EPOCH, () -> UUID_FIXTURE));
        System.out.println("AskRequestBodyTest: OK");
    }

    private static void check(List<? extends Map.Entry<String, ?>> baseline, Map<String, Object> body) {
        if (!baseline.equals(new ArrayList<>(body.entrySet()))) {
            throw new AssertionError("Expected " + baseline + " but got " + body);
        }
    }
}
