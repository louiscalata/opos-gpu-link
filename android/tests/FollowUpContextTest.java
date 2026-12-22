package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class FollowUpContextTest {
    public static void main(String[] args) throws Exception {
        HistoryStore.Issue anchor = turn("3", "2", "1", "typed anchor", "anchor answer");
        HistoryStore.Issue parent = turn("2", "3", "1", "typed parent", "parent answer");
        HistoryStore.Issue recent = turn("4", "", "9", "recent question", "recent answer");
        List<HistoryStore.Issue> issues = List.of(anchor, parent, anchor, recent);
        String chain = FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                anchor, "gpu", issues, "", List.of());
        equal("Earlier in this conversation:\nQ: typed anchor\nA: anchor answer"
                + "\n\nQ: typed parent\nA: parent answer\n\nQuestion:\nWhy?", chain);

        String history = FollowUpContext.pack("Why?", FollowUpContext.Source.HISTORY,
                anchor, "", issues, "", List.of());
        check(history.indexOf("recent question") < history.indexOf("typed anchor"));
        equal(history.indexOf("typed anchor"), history.lastIndexOf("typed anchor"));

        check(FollowUpContext.askedEarlier("TYPED   PARENT", anchor, issues));
        check(!FollowUpContext.askedEarlier("typed parent in Java?", anchor, issues));
        for (FollowUpContext.Source source : FollowUpContext.Source.values()) {
            String reask = FollowUpContext.pack("TYPED   PARENT", source,
                    anchor, "", issues, "1", List.of());
            check(reask.endsWith("TYPED   PARENT"));
            check(reask.contains("anchor answer"));
            check(!reask.contains("parent answer"));
        }
        check(chain.lastIndexOf("Earlier in this conversation:") == 0);
        NotebookStore.Note note = new NotebookStore.Note("4", "1", 5, "notebook note",
                List.of(), List.of());
        String notebook = FollowUpContext.pack("Why?", FollowUpContext.Source.NOTEBOOK,
                anchor, "", issues, "1", List.of(note, note));
        check(notebook.indexOf("notebook note") < notebook.indexOf("typed anchor"));
        equal(notebook.indexOf("notebook note"), notebook.lastIndexOf("notebook note"));
        check(!notebook.contains("recent question"));

        String suffix = "é".repeat(2048);
        equal(suffix, FollowUpContext.pack(suffix, FollowUpContext.Source.CHAIN,
                anchor, "", issues, "", List.of()));
        HistoryStore.Issue emoji = turn("1", "", "1", "q", "A normal preface 😀");
        String packed = FollowUpContext.pack("z", FollowUpContext.Source.CHAIN,
                emoji, "", List.of(), "", List.of());
        String almostFull = "z".repeat(4096 - bytes(packed) + 2);
        String bounded = FollowUpContext.pack(almostFull, FollowUpContext.Source.CHAIN,
                emoji, "", List.of(), "", List.of());
        check(bytes(bounded) <= 4096 && bytes(bounded) >= 4093);
        check(bounded.endsWith(almostFull));
        check(!bounded.contains("😀"));

        HistoryStore.Issue longQuestion = turn("5", "", "1", "é".repeat(2048), "answer");
        String shortContext = FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                longQuestion, "", List.of(), "", List.of());
        check(shortContext.contains("\nA: answer\n"));
        check(shortContext.endsWith("Why?"));
        check(bytes(shortContext) <= 4096);

        List<HistoryStore.Issue> deep = new ArrayList<>();
        for (int id = 10; id > 0; id--) {
            deep.add(turn(Integer.toString(id), Integer.toString(id - 1), "1",
                    "turn " + id + "?", "answer"));
        }
        String limited = FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                deep.get(0), "", deep, "", List.of());
        check(limited.contains("turn 3?"));
        check(!limited.contains("turn 2?"));
        String missing = FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                deep.get(0), "", deep.subList(2, deep.size()), "", List.of());
        check(missing.contains("turn 10?"));
        check(!missing.contains("turn 8?"));

        HistoryStore.Issue unfinished = new HistoryStore.Issue("7", 7, "unfinished", "", "",
                List.of(new HistoryStore.Lane("gpu", "", "", "", "Running", "partial", 0),
                        new HistoryStore.Lane("phone", "", "", "", "Done", "finished", 1)));
        equal("Why?", FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                unfinished, "gpu", List.of(), "", List.of()));
        check(FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                unfinished, "", List.of(), "", List.of()).contains("finished"));

        HistoryStore.Issue invalid = turn("6", "", "1", "bad", "x".repeat(96));
        equal("typed only", FollowUpContext.pack("typed only", FollowUpContext.Source.CHAIN,
                invalid, "", List.of(), "", List.of()));
        repeatedAnswerRemainsInHistory();
        repeatedAnswerStaysDoneOnTheScoreboard();
        System.out.println("FollowUpContextTest: OK");
    }

    private static void repeatedAnswerStaysDoneOnTheScoreboard() throws Exception {
        String note = "Same as the previous answer";
        String done = "Done · 1.2 s";
        NewspaperSummary.Lane finished = new NewspaperSummary.Lane("Phone model", "answer",
                new FollowUpContext.LaneStatus(done, note).archived(), 1200L, 1200L, true, 4, false, null,
                false, "phone");
        equal(ScoreboardLedger.State.DONE, ScoreboardLedger.state(finished));
        NewspaperSummary.Lane shownAsQueued = new NewspaperSummary.Lane("Phone model", "answer",
                note, 1200L, 1200L, true, 4, false, null, false, "phone");
        equal(ScoreboardLedger.State.QUEUED, ScoreboardLedger.state(shownAsQueued));
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        if (!source.contains("String text = status.archived();")
                || !source.contains("setIfChanged(expandedState, article.repeatedAnswerNote);")) {
            throw new AssertionError("A repeated answer keeps its Done state, and its note stays visible");
        }
    }

    private static void repeatedAnswerRemainsInHistory() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 100; i++) words.append("term").append(i).append(' ');
        String answer = words.toString().trim();
        HistoryStore.Issue parent = turn("1", "", "", "How does this work?", answer);
        String question = "Can you explain the steps?";
        FollowUpSubmission followUp = new FollowUpSubmission(question, question, parent.id);
        check(FollowUpContext.repeatsParentAnswer(followUp, parent, "phone", answer));

        String note = "Same as the previous answer";
        FollowUpContext.LaneStatus status = new FollowUpContext.LaneStatus("Done · 1 s", note);
        equal(note, status.note());
        Map<String, String> values = new HashMap<>();
        HistoryStore history = new HistoryStore(new HistoryStore.Store() {
            public String get(String key) { return values.get(key); }
            public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        });
        HistoryStore.Lane lane = new HistoryStore.Lane("phone", "", "", "",
                status.archived(), answer, 1000);
        HistoryStore.Issue repeated = new HistoryStore.Issue("2", 2, question, "", "",
                List.of(lane), false, "", "", parent.id);
        check(history.archive(repeated, true, false));
        HistoryStore.Issue saved = history.read(repeated.id);
        String nextQuestion = "What should I try first?";
        check(FollowUpContext.pack(nextQuestion, FollowUpContext.Source.CHAIN, saved,
                "phone", List.of(parent), "", List.of()).contains("Q: " + question + "\nA: " + answer));
        check(FollowUpContext.repeatsParentAnswer(
                new FollowUpSubmission(nextQuestion, nextQuestion, saved.id), saved, "phone", answer));
    }

    private static HistoryStore.Issue turn(String id, String parent, String notebook,
                                            String question, String answer) {
        return new HistoryStore.Issue(id, Long.parseLong(id), question, "", "",
                List.of(new HistoryStore.Lane("phone", "", "", "", "Done · 1 s", answer, 1)),
                false, "", notebook, parent);
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
