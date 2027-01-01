package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
        require(source, "lastSubmittedQuestion, latestFollowUp, historyTiming");
        String archive = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/HistoryRefresh.java"));
        require(archive, "String question = contextual == null ? acceptedQuestion : contextual.typed();");
        require(source, "!lastSubmittedQuestion.equals(answer.optString(\"question\"))");
        require(source, "sendQuestion(followUp == null ? typed : followUp.wire(), true, false, followUp)");
        int ask = source.indexOf("private boolean askModels(boolean compact)");
        int retry = source.indexOf("private void retryFailed()", ask);
        if (ask < 0 || retry < 0) throw new AssertionError("Missing askModels");
        String askBody = source.substring(ask, retry);
        if (!askBody.contains("NotebookTabs.readOrUnknown(historyStore::list)")
                || askBody.contains("historyStore.list()")) {
            throw new AssertionError("A follow-up must guard a damaged history index");
        }
        HistoryStore history = new HistoryStore(new HistoryStore.Store() {
            @Override public String get(String key) {
                if ("history_index_v1".equals(key)) throw new ClassCastException("history_index_v1");
                return null;
            }
            @Override public void update(Map<String, String> values, List<String> removals) {}
        });
        List<HistoryStore.Issue> issues = NotebookTabs.readOrUnknown(history::list);
        check(issues == null);
        if (issues == null) issues = List.of();
        HistoryStore.Issue damagedAnchor = new HistoryStore.Issue("7", 1, "Initial", "", "", List.of());
        String guarded = FollowUpContext.pack("Why?", FollowUpContext.Source.HISTORY,
                damagedAnchor, "", issues, "1", List.of());
        check(guarded.contains("Why?"));
        check(!FollowUpContext.askedEarlier("Why?", damagedAnchor, issues));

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
