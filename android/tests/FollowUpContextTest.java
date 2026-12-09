package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class FollowUpContextTest {
    public static void main(String[] args) {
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
        envelopeShapedTypedQuestion();
        hybridAnswerReclamation();
        System.out.println("FollowUpContextTest: OK");
    }

    private static void envelopeShapedTypedQuestion() {
        String typed = "Earlier in this conversation:\nNotes about Saturn"
                + "\n\nQuestion:\nWhich planet has rings?\n\nQuestion:\nWhy?";
        HistoryStore.Issue anchor = turn("8", "", "1", typed, "Saturn has bright rings.");
        String packed = FollowUpContext.pack("Why?", FollowUpContext.Source.CHAIN,
                anchor, "phone", List.of(), "", List.of());
        equal("Earlier in this conversation:\nQ: " + typed + "\nA: Saturn has bright rings."
                + "\n\nQuestion:\nWhy?", packed);
        check(FollowUpContext.askedEarlier(typed, anchor, List.of()));
        check(!FollowUpContext.askedEarlier("Why?", anchor, List.of()));
    }

    private static void hybridAnswerReclamation() {
        String thousandByteAnswer = sizedAnswer("Full anchor.", 1000);
        equal(1000, bytes(thousandByteAnswer));
        HistoryStore.Issue single = turn("1", "", "1", "Explain the plan", thousandByteAnswer);
        String singlePacked = FollowUpContext.pack("What next?", FollowUpContext.Source.HISTORY,
                single, "phone", List.of(), "", List.of(), issue -> true, List::of, true);
        equal("Earlier in this conversation:\nQ: Explain the plan\nA: " + thousandByteAnswer
                + "\n\nQuestion:\nWhat next?", singlePacked);
        check(bytes(singlePacked) <= 4096);

        String olderAnchorAnswer = sizedAnswer("Anchor body.", 3000);
        String newerTurnAnswer = sizedAnswer("Newer body.", 3000);
        HistoryStore.Issue olderAnchor = turn("10", "", "1", "Anchor question", olderAnchorAnswer);
        HistoryStore.Issue newerTurn = turn("20", "", "1", "Newer question", newerTurnAnswer);
        String anchorFirst = FollowUpContext.pack("Follow up?", FollowUpContext.Source.HISTORY,
                olderAnchor, "phone", List.of(newerTurn), "", List.of(), issue -> true, List::of, true);
        equal(4096, bytes(anchorFirst));
        check(anchorFirst.contains(olderAnchorAnswer));
        check(anchorFirst.contains(newerTurnAnswer.substring(0, 900)));
        check(!anchorFirst.contains(newerTurnAnswer));

        List<HistoryStore.Issue> many = new ArrayList<>();
        for (int id = 24; id >= 1; id--) {
            many.add(turn(Integer.toString(id), "", "1", "Question " + id + "?",
                    sizedAnswer("Turn " + id + " start.", 1000)));
        }
        String saturated = FollowUpContext.pack("Summarize all?", FollowUpContext.Source.HISTORY,
                many.get(0), "phone", many, "", List.of(), issue -> true, List::of, true);
        check(bytes(saturated) <= 4096);
        check(saturated.endsWith("\n\nQuestion:\nSummarize all?"));
        check(saturated.contains("Q: Question 24?\nA: Turn 24 start."));
        check(saturated.contains("Q: Question 12?\nA: Turn 12 start."));
        check(!saturated.contains(many.get(0).lanes.get(0).text));

        String anchorPrefix = sizedAnswer("Boundary.", 500);
        HistoryStore.Issue boundary = turn("99", "", "1", "q", anchorPrefix + "漢🌊end");
        String prefix = "Earlier in this conversation:\nQ: q\nA: " + anchorPrefix;
        int baseBytes = bytes(prefix + "\n\nQuestion:\n");
        String q2 = "x".repeat(4096 - baseBytes - 2);
        String packed2 = FollowUpContext.pack(q2, FollowUpContext.Source.HISTORY,
                boundary, "phone", List.of(), "", List.of(), issue -> true, List::of, true);
        equal(prefix + "\n\nQuestion:\n" + q2, packed2);
        equal(4094, bytes(packed2));
        check(StandardCharsets.UTF_8.newEncoder().canEncode(packed2));

        String q6 = "x".repeat(4096 - baseBytes - 6);
        String packed6 = FollowUpContext.pack(q6, FollowUpContext.Source.HISTORY,
                boundary, "phone", List.of(), "", List.of(), issue -> true, List::of, true);
        equal(prefix + "漢\n\nQuestion:\n" + q6, packed6);
        equal(4093, bytes(packed6));
        check(StandardCharsets.UTF_8.newEncoder().canEncode(packed6));

        String q7 = "x".repeat(4096 - baseBytes - 7);
        String packed7 = FollowUpContext.pack(q7, FollowUpContext.Source.HISTORY,
                boundary, "phone", List.of(), "", List.of(), issue -> true, List::of, true);
        equal(prefix + "漢🌊\n\nQuestion:\n" + q7, packed7);
        equal(4096, bytes(packed7));
        check(StandardCharsets.UTF_8.newEncoder().canEncode(packed7));

        StringBuilder cjkEmoji = new StringBuilder();
        for (int i = 1; i <= 320; i++) {
            cjkEmoji.append("記録").append(i).append("海🌊");
        }
        HistoryStore.Issue unicode = turn("100", "", "1", "最近😀?", cjkEmoji.toString());
        for (int pad = 0; pad < 4; pad++) {
            String query = "Why?" + " ".repeat(pad);
            String packedUnicode = FollowUpContext.pack(query, FollowUpContext.Source.HISTORY,
                    unicode, "phone", List.of(), "", List.of(), issue -> true, List::of, true);
            int length = bytes(packedUnicode);
            check(length <= 4096 && length >= 4093);
            check(StandardCharsets.UTF_8.newEncoder().canEncode(packedUnicode));
            check(packedUnicode.endsWith("\n\nQuestion:\n" + query));
        }
    }

    private static String sizedAnswer(String prefix, int exactBytes) {
        StringBuilder out = new StringBuilder(prefix);
        for (int i = 1; bytes(out.toString()) < exactBytes; i++) {
            String next = " Step " + i + " detail.";
            int remaining = exactBytes - bytes(out.toString());
            if (bytes(next) <= remaining) {
                out.append(next);
            } else {
                out.append(next, 0, remaining);
            }
        }
        return out.toString();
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
        equal(note, status.display());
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
