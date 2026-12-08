package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class FollowUpWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        require(source, "expandedFollowUp = outlineButton(getString(R.string.follow_up))");
        require(source, "beginFollowUp(anchor, pane, dialog)");
        require(source, "followUpActions(expandedSaveToNotes, expandedFollowUp), touchParams()");
        require(source, "followUp.setOnClickListener(view -> beginFollowUp(saved, \"\", dialog))");
        require(source, "followUpActions(refresh, followUp)");
        require(source, "question, getString(R.string.you_asked, typedQuestion(latestQuestion))");
        require(source, "typedQuestion(lastSubmittedQuestion), historyTiming");
        require(source, "!lastSubmittedQuestion.equals(answer.optString(\"question\"))");
        require(source, "body.put(\"question\", followUp == null ? text : followUp.submittedWire())");
        require(source, "sendQuestion(followUp == null ? typed : followUp.wire(), true, false, followUp)");

        FollowUpSubmission submission = new FollowUpSubmission(
                "Earlier in this conversation:\nQ: Initial\nA: Answer\n\nQuestion:\nWhy?",
                "Why?", "1");
        check("Why?".equals(submission.display(submission.wire())));
        check("Unrelated".equals(submission.display("Unrelated")));
        check("plain".equals(FollowUpPolicy.resolve("plain", submission.typed())));
        NotebookStore.Note note = new NotebookStore.Note("9", "1", 1, "First\r\nSecond",
                List.of(), List.of());
        HistoryStore.Issue anchor = new HistoryStore.Issue("1", 1, "Initial", "", "", List.of());
        String packed = FollowUpContext.pack("Why?", FollowUpContext.Source.NOTEBOOK,
                anchor, "", List.of(), "1", List.of(note));
        check(packed.contains("First\r\nSecond"));
        String serviceQuestion = packed.replace("\r", "");
        FollowUpSubmission accepted = new FollowUpSubmission(packed, "Why?", "1")
                .withAcceptedWire(serviceQuestion);
        check(accepted.matches(serviceQuestion));
        check("Why?".equals(accepted.display(serviceQuestion)));
        check("1".equals(accepted.parentId()));
        check(packed.equals(accepted.submittedWire()));
        System.out.println("FollowUpWiringTest: OK");
    }

    private static void require(String source, String code) {
        if (!source.contains(code)) throw new AssertionError("Missing wiring: " + code);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
