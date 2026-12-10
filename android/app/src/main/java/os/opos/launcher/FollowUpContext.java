package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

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

    record Packs(String recentWire, String context, List<String> earlier) {}

    private record Entry(String id, long time, String question, String text) {}

    private record Exchange(String question, String answer) {
        Exchange(Entry entry) {
            this(LoopGuard.normalize(entry.question()), LoopGuard.normalize(entry.text()));
        }
    }

    private FollowUpContext() {}

    static String pack(String question, Source source, HistoryStore.Issue anchor, String pane,
                       List<HistoryStore.Issue> issues, String notebookId,
                       List<NotebookStore.Note> notes) {
        return pack(question, source, anchor, pane, issues, notebookId, notes,
                issue -> issue.notebookId.equals(notebookId), Collections::emptyList);
    }

    static String pack(String question, Source source, HistoryStore.Issue anchor, String pane,
                       List<HistoryStore.Issue> issues, String notebookId, List<NotebookStore.Note> notes,
                       Predicate<HistoryStore.Issue> inNotebook, Supplier<List<TurnSearch.Match>> older) {
        return withContext(question, prepare(question, source, anchor, pane, issues, notebookId,
                notes, inNotebook, older).context());
    }

    static Packs prepare(String question, Source source, HistoryStore.Issue anchor, String pane,
                         List<HistoryStore.Issue> issues, String notebookId, List<NotebookStore.Note> notes,
                         Predicate<HistoryStore.Issue> inNotebook, Supplier<List<TurnSearch.Match>> older) {
        int budget = MAX_BYTES - bytes(question);
        if (budget < 0) throw new IllegalArgumentException("Question exceeds byte limit");
        budget -= bytes(HEADER) + bytes(QUESTION);

        List<Entry> entries = new ArrayList<>();
        Map<String, HistoryStore.Issue> byId = index(anchor, issues);
        List<HistoryStore.Issue> chain = LoopGuard.dedupeTurns(anchor, byId);
        Set<String> earlier = new LinkedHashSet<>();
        for (HistoryStore.Issue turn : chain) earlier.add(turn.question);
        if (budget <= 0) return new Packs(question, "", new ArrayList<>(earlier));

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
                        && (source == Source.HISTORY || inNotebook.test(issue))) {
                    addTurn(entries, issue, pane);
                }
            }
            if (source == Source.NOTEBOOK) {
                Set<String> visited = new HashSet<>();
                for (NotebookStore.Note note : notes) {
                    if (note.notebookId.equals(notebookId) && visited.add(note.id)
                            && !note.text.trim().isEmpty()) {
                        entries.add(new Entry(note.id, note.createdAtMs, null, note.text));
                    }
                }
            }
            entries.sort(Comparator.comparingLong(Entry::time).reversed()
                    .thenComparing(Entry::question, Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(Entry::text));
        }

        StringBuilder context = new StringBuilder();
        Set<String> included = new HashSet<>();
        Set<Exchange> exchanges = new HashSet<>();
        for (Entry entry : entries) {
            int length = context.length();
            budget = append(context, entry, budget);
            if (entry.question() != null && context.length() > length) earlier.add(entry.question());
            if (budget <= 0) break;
            if (entry.question() != null) {
                included.add(entry.id());
                exchanges.add(new Exchange(entry));
            }
        }
        String recentWire = withContext(question, context.toString());
        if (budget > 0) {
            for (TurnSearch.Match match : older.get()) {
                TurnStore.Turn turn = match.turn;
                if (included.contains(turn.id) || repeated.contains(turn.id)) continue;
                if (LoopGuard.sameQuestion(question, turn.question)) continue;
                Entry entry = olderEntry(turn, pane);
                if (entry == null || !exchanges.add(new Exchange(entry))) continue;
                included.add(turn.id);
                int length = context.length();
                budget = append(context, entry, budget);
                if (context.length() > length) earlier.add(entry.question());
                if (budget <= 0) break;
            }
        }
        return new Packs(recentWire, context.toString(), new ArrayList<>(earlier));
    }

    static String withContext(String question, String context) {
        return context.isEmpty() ? question : HEADER + context + QUESTION + question;
    }

    private static int append(StringBuilder context, Entry entry, int budget) {
        String separator = context.length() == 0 ? "" : "\n\n";
        String label = entry.question() == null ? "Note: " : "Q: ";
        String answerLabel = entry.question() == null ? "" : "\nA: ";
        int room = budget - bytes(separator + label + answerLabel);
        if (room <= 0) return 0;
        String earlier = entry.question() == null ? "" : entry.question();
        int firstAnswerBytes = bytes(entry.text().substring(0,
                Character.charCount(entry.text().codePointAt(0))));
        int questionRoom = room - firstAnswerBytes;
        if (questionRoom < 0) return 0;
        if (bytes(earlier) > questionRoom) questionRoom = Math.min(questionRoom, room / 2);
        String earlierExcerpt = earlier.substring(0, prefixEnd(earlier, questionRoom));
        room -= bytes(earlierExcerpt);
        int answerEnd = prefixEnd(entry.text(), room);
        String excerpt = entry.text().substring(0, answerEnd);
        context.append(separator).append(label).append(earlierExcerpt)
                .append(answerLabel).append(excerpt);
        return answerEnd < entry.text().length() ? 0 : room - bytes(excerpt);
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
        if (selected != null && done(selected) && usable(selected.text)) {
            entries.add(new Entry(issue.id, issue.askedAtMs, issue.question, selected.text));
        }
    }

    private static Entry olderEntry(TurnStore.Turn turn, String pane) {
        TurnStore.Lane selected = turn.lanes.get(pane);
        if (selected == null) {
            for (Map.Entry<String, TurnStore.Lane> lane : turn.lanes.entrySet()) {
                if (done(lane.getValue().state)) {
                    pane = lane.getKey();
                    selected = lane.getValue();
                    break;
                }
            }
        }
        if (selected == null || !done(selected.state)) return null;
        String text = AnswerDisplay.text(pane, selected.text);
        return usable(text) ? new Entry(turn.id, turn.askedAtMs, turn.question, text) : null;
    }

    private static boolean usable(String answer) {
        return !answer.trim().isEmpty() && AnswerGuard.reason(answer) == null;
    }

    private static boolean done(HistoryStore.Lane lane) {
        return done(lane.state);
    }

    private static boolean done(String state) {
        return state.equalsIgnoreCase("done") || state.startsWith("Done ·");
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
