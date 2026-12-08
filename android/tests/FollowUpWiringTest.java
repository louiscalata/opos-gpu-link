package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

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
        require(source, "body.put(\"question\", text)");
        require(source, "? latestFollowUp.wire() : typed, true");

        FollowUpSubmission submission = new FollowUpSubmission(
                "Earlier in this conversation:\nQ: Initial\nA: Answer\n\nQuestion:\nWhy?",
                "Why?", "1");
        check("Why?".equals(submission.display(submission.wire())));
        check("Unrelated".equals(submission.display("Unrelated")));
        check("plain".equals(FollowUpPolicy.resolve("plain", submission.typed())));
        System.out.println("FollowUpWiringTest: OK");
    }

    private static void require(String source, String code) {
        if (!source.contains(code)) throw new AssertionError("Missing wiring: " + code);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
