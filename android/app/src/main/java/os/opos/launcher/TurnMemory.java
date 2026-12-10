package os.opos.launcher;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Owns the on-device turn log and its index on a single worker. */
final class TurnMemory {
    record Answer(String id, String question, TurnStore.Lane lane) {}

    interface Write {
        void apply(TurnMemory memory) throws IOException;
    }

    private final TurnStore store;
    private final TurnSearch search;
    private final TurnVectorIndex vectors;

    TurnMemory(File directory, List<HistoryStore.Issue> history) throws IOException {
        this(directory, history, null);
    }

    TurnMemory(File directory, List<HistoryStore.Issue> history, StaticEmbedder embedder) throws IOException {
        this(new TurnStore(directory), history, embedder);
    }

    TurnMemory(TurnStore store, List<HistoryStore.Issue> history) throws IOException {
        this(store, history, null);
    }

    TurnMemory(TurnStore store, List<HistoryStore.Issue> history, StaticEmbedder embedder) throws IOException {
        this.store = store;
        store.importHistory(history);
        vectors = new TurnVectorIndex(store.directory(), embedder);
        List<TurnStore.Turn> turns = store.list();
        try {
            vectors.retain(turns);
        } catch (IOException ignored) {
            // An unavailable sidecar directory must not prevent opening the turn log.
        }
        search = new TurnSearch(vectors);
        search.rebuild(turns);
    }

    void accepted(long askedAtMs, String requestId, String typedQuestion, String notebookId,
                  String parentId, List<String> panes) throws IOException {
        accepted(askedAtMs, requestId, typedQuestion, notebookId, parentId, panes, "", Collections.emptyMap());
    }

    void accepted(long askedAtMs, String requestId, String typedQuestion, String notebookId,
                  String parentId, List<String> panes, String wireQuestion,
                  Map<String, String> answerIds) throws IOException {
        Map<String, TurnStore.Lane> lanes = new LinkedHashMap<>();
        for (String pane : panes) {
            String answerId = answerIds.getOrDefault(pane, "");
            lanes.put(pane, new TurnStore.Lane("pending", "", answerId, !answerId.isEmpty()));
        }
        String id = Long.toString(askedAtMs);
        try {
            if (store.get(id) == null) {
                store.recordAccepted(new TurnStore.Turn(id, requestId, askedAtMs, typedQuestion,
                        notebookId, parentId, lanes, answerIds.isEmpty() ? "" : wireQuestion));
            } else {
                store.bindAnswers(id, wireQuestion, answerIds);
            }
        } finally {
            search.sync(store);
        }
    }

    void bindAnswers(long askedAtMs, String wireQuestion, Map<String, String> answerIds) throws IOException {
        String id = Long.toString(askedAtMs);
        TurnStore.Turn before = store.get(id);
        try {
            store.bindAnswers(id, wireQuestion, answerIds);
        } finally {
            if (store.get(id) != before) search.sync(store);
        }
    }

    void recordCompletions(Map<String, Answer> answers) throws IOException {
        for (Map.Entry<String, Answer> entry : answers.entrySet()) {
            String pane = entry.getKey();
            Answer answer = entry.getValue();
            TurnStore.Turn turn = store.awaitingAnswer(pane, answer.id());
            if (turn == null || !turn.wireQuestion.equals(answer.question()) || answer.lane() == null) continue;
            completed(turn.askedAtMs, Collections.singletonMap(pane, answer.lane()));
        }
    }

    void completed(long askedAtMs, Map<String, TurnStore.Lane> lanes) throws IOException {
        String id = Long.toString(askedAtMs);
        TurnStore.Turn before = store.get(id);
        if (before == null) return;
        try {
            for (Map.Entry<String, TurnStore.Lane> entry : lanes.entrySet()) {
                if (before.lanes.containsKey(entry.getKey())) {
                    store.updateLane(id, entry.getKey(), entry.getValue());
                }
            }
        } finally {
            if (store.get(id) != before) search.sync(store);
        }
    }

    static TurnStore.Lane terminalLane(String state, String text, boolean garbled) {
        return switch (state) {
            case "done" -> new TurnStore.Lane(garbled ? "failed" : state, text);
            case "failed", "cancelled" -> new TurnStore.Lane(state, text);
            default -> null;
        };
    }

    void detachNotebook(String notebookId) throws IOException {
        try {
            store.detachNotebook(notebookId);
        } finally {
            search.sync(store);
        }
    }

    void clear() throws IOException {
        try {
            store.clear();
        } finally {
            search.sync(store);
        }
        vectors.retain(Collections.emptyList());
    }

    List<TurnSearch.Match> search(SearchQuery query, TurnSearch.Scope scope, int limit) {
        return search.search(query, scope, limit);
    }

    void rebuildNotes(Iterable<TurnSearch.NoteDocument> documents) {
        search.rebuildNotes(documents);
    }

    void upsertNote(NotebookStore.Notebook notebook, NotebookStore.Note note) {
        search.upsertNote(notebook, note);
    }

    void removeNote(String id) {
        search.removeNote(id);
    }

    void removeNotebook(String notebookId) {
        search.removeNotebook(notebookId);
    }

    boolean hasEmbeddings() {
        return vectors.available();
    }

    List<TopicGroupsCache.Entry> historyTopicEntries(List<HistoryStore.Issue> issues) {
        if (!vectors.available() || issues == null || issues.isEmpty()) return Collections.emptyList();
        List<TopicGroupsCache.Entry> entries = new ArrayList<>(issues.size());
        for (HistoryStore.Issue issue : issues) {
            if (issue == null) continue;
            String text = TopicEntries.issueText(issue);
            float[] vector = search.historyVector(issue.id);
            if (vector == null) {
                TurnStore.Turn turn = store.get(issue.id);
                vector = turn != null ? vectors.vector(turn) : vectors.query(text);
            }
            entries.add(new TopicGroupsCache.Entry(issue.id, text, vector));
        }
        return entries;
    }

    List<TopicGroupsCache.Entry> noteTopicEntries(NotebookStore.Notebook notebook,
                                                  List<NotebookStore.Note> notes) {
        if (!vectors.available() || notes == null || notes.isEmpty()) return Collections.emptyList();
        List<TopicGroupsCache.Entry> entries = new ArrayList<>(notes.size());
        for (NotebookStore.Note note : notes) {
            if (note == null) continue;
            String text = TopicEntries.noteText(note);
            float[] vector = search.noteVector(note.id);
            if (vector == null) {
                vector = vectors.query(TopicEntries.noteEmbedText(notebook, note));
            }
            entries.add(new TopicGroupsCache.Entry(note.id, text, vector));
        }
        return entries;
    }

    String pack(String question, FollowUpContext.Source source, HistoryStore.Issue anchor,
                String pane, List<HistoryStore.Issue> issues, String notebookId,
                List<NotebookStore.Note> notes) {
        Predicate<TurnStore.Turn> scope = switch (source) {
            case CHAIN -> {
                Set<String> ids = ancestors(anchor, issues);
                yield turn -> ids.contains(turn.id);
            }
            case HISTORY -> turn -> true;
            case NOTEBOOK -> turn -> !notebookId.isEmpty() && notebookId.equals(turn.notebookId);
        };
        return FollowUpContext.pack(question, source, anchor, pane, issues, notebookId, notes,
                issue -> {
                    TurnStore.Turn turn = store.get(issue.id);
                    return turn == null ? notebookId.equals(issue.notebookId) : scope.test(turn);
                },
                () -> search.search(question, scope, TurnStore.MAX_TURNS), vectors.available());
    }

    private Set<String> ancestors(HistoryStore.Issue anchor, List<HistoryStore.Issue> issues) {
        Map<String, String> parents = new HashMap<>();
        for (HistoryStore.Issue issue : issues) parents.putIfAbsent(issue.id, issue.parentId);
        parents.put(anchor.id, anchor.parentId);
        Set<String> ids = new HashSet<>();
        String id = anchor.id;
        while (!id.isEmpty() && ids.add(id)) {
            TurnStore.Turn turn = store.get(id);
            id = parents.getOrDefault(id, turn == null ? "" : turn.parentId);
        }
        return ids;
    }
}
