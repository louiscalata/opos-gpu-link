package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class FollowUpContext {
    private static final int MAX_BYTES = 4096;
    private static final String HEADER = "Earlier in this conversation:\n";
    private static final String QUESTION = "\n\nQuestion:\n";

    enum Source { CHAIN, HISTORY, NOTEBOOK }

    record LaneStatus(String archived, String note) {
        String display() {
            return note.isEmpty() ? archived : note;
        }
    }

    private record Entry(long time, String question, String text) {}

    private FollowUpContext() {}

    static String pack(String question, Source source, HistoryStore.Issue anchor, String pane,
                       List<HistoryStore.Issue> issues, String notebookId,
                       List<NotebookStore.Note> notes) {
        int budget = MAX_BYTES - bytes(question);
        if (budget < 0) throw new IllegalArgumentException("Question exceeds byte limit");
        budget -= bytes(HEADER) + bytes(QUESTION);
        if (budget <= 0) return question;

        List<Entry> entries = new ArrayList<>();
        Map<String, HistoryStore.Issue> byId = index(anchor, issues);
        List<HistoryStore.Issue> chain = LoopGuard.dedupeTurns(anchor, byId);
        Set<String> repeated = new HashSet<>();
        for (HistoryStore.Issue turn : chain) {
            if (LoopGuard.sameQuestion(question, turn.question)) repeated.add(turn.id);
        }
        if (source == Source.CHAIN) {
            for (HistoryStore.Issue turn : chain) {
                if (!repeated.contains(turn.id)) addTurn(entries, turn, pane);
            }
        } else {
            for (HistoryStore.Issue issue : byId.values()) {
                if (!repeated.contains(issue.id)
                        && (source == Source.HISTORY || issue.notebookId.equals(notebookId))) {
                    addTurn(entries, issue, pane);
                }
            }
            if (source == Source.NOTEBOOK) {
                Set<String> visited = new HashSet<>();
                for (NotebookStore.Note note : notes) {
                    if (note.notebookId.equals(notebookId) && visited.add(note.id)
                            && !note.text.trim().isEmpty()) {
                        entries.add(new Entry(note.createdAtMs, null, note.text));
                    }
                }
            }
            entries.sort(Comparator.comparingLong(Entry::time).reversed()
                    .thenComparing(Entry::question, Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Entry::text));
        }

        StringBuilder context = new StringBuilder();
        for (Entry entry : entries) {
            String separator = context.length() == 0 ? "" : "\n\n";
            String label = entry.question() == null ? "Note: " : "Q: ";
            String answerLabel = entry.question() == null ? "" : "\nA: ";
            int room = budget - bytes(separator + label + answerLabel);
            if (room <= 0) break;
            String earlier = entry.question() == null ? "" : entry.question();
            int firstAnswerBytes = bytes(entry.text().substring(0,
                    Character.charCount(entry.text().codePointAt(0))));
            int questionRoom = room - firstAnswerBytes;
            if (questionRoom < 0) break;
            if (bytes(earlier) > questionRoom) questionRoom = Math.min(questionRoom, room / 2);
            int questionEnd = prefixEnd(earlier, questionRoom);
            String earlierExcerpt = earlier.substring(0, questionEnd);
            room -= bytes(earlierExcerpt);
            int answerEnd = prefixEnd(entry.text(), room);
            String excerpt = entry.text().substring(0, answerEnd);
            context.append(separator).append(label).append(earlierExcerpt)
                    .append(answerLabel).append(excerpt);
            budget = room - bytes(excerpt);
            if (answerEnd < entry.text().length()) break;
        }
        return context.length() == 0 ? question : HEADER + context + QUESTION + question;
    }

    static boolean askedEarlier(String question, HistoryStore.Issue anchor, List<HistoryStore.Issue> issues) {
        for (HistoryStore.Issue turn : LoopGuard.dedupeTurns(anchor, index(anchor, issues))) {
            if (LoopGuard.sameQuestion(question, turn.question)) return true;
        }
        return false;
    }

    private static Map<String, HistoryStore.Issue> index(HistoryStore.Issue anchor,
                                                        List<HistoryStore.Issue> issues) {
        Map<String, HistoryStore.Issue> byId = new HashMap<>();
        for (HistoryStore.Issue issue : issues) byId.putIfAbsent(issue.id, issue);
        byId.put(anchor.id, anchor);
        return byId;
    }

    static boolean repeatsParentAnswer(FollowUpSubmission followUp, HistoryStore.Issue parent,
                                       String pane, String answer) {
        if (parent == null) return false;
        for (HistoryStore.Lane lane : parent.lanes) {
            if (lane.pane.equals(pane) && done(lane)) {
                return LoopGuard.sameAnswer(followUp.typed(), parent.question, answer, lane.text);
            }
        }
        return false;
    }

    private static void addTurn(List<Entry> entries, HistoryStore.Issue issue, String pane) {
        HistoryStore.Lane selected = null;
        for (HistoryStore.Lane lane : issue.lanes) {
            if (lane.pane.equals(pane)) {
                selected = lane;
                break;
            }
            if (selected == null && done(lane)) selected = lane;
        }
        if (selected != null && done(selected) && !selected.text.trim().isEmpty()
                && AnswerGuard.reason(selected.text) == null) {
            entries.add(new Entry(issue.askedAtMs, issue.question, selected.text));
        }
    }

    private static boolean done(HistoryStore.Lane lane) {
        return lane.state.equalsIgnoreCase("done") || lane.state.startsWith("Done ·");
    }

    private static int bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static int prefixEnd(String text, int budget) {
        int end = 0;
        while (end < text.length()) {
            int point = text.codePointAt(end);
            int count = point < 0x80 || point >= 0xd800 && point <= 0xdfff ? 1
                    : point < 0x800 ? 2 : point < 0x10000 ? 3 : 4;
            if (count > budget) break;
            budget -= count;
            end += Character.charCount(point);
        }
        return end;
    }
}
