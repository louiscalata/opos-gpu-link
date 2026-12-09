package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class SearchPresenterTest {
    public static void main(String[] args) throws IOException {
        debouncedSearchEmptyAndStale();
        highlightsAndMultibyteSnippets();
        historyRowsAndOlderTurnDetails();
        noteRowsAndNotebookMatching();
        visibleNoteDocumentsSinglePass();
        Path root = Files.createTempDirectory("search-presenter-test");
        try {
            turnMemoryInteractiveSearchAndNoteHooks(root);
        } finally {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("SearchPresenterTest: OK");
    }

    private static void debouncedSearchEmptyAndStale() {
        List<Long> delays = new ArrayList<>();
        List<Runnable> scheduled = new ArrayList<>();
        List<Runnable> cancelled = new ArrayList<>();
        Deque<Runnable> workerQueue = new ArrayDeque<>();
        Deque<Runnable> mainQueue = new ArrayDeque<>();
        DebouncedSearch<List<String>> search = new DebouncedSearch<>(new DebouncedSearch.Scheduler() {
            @Override public void schedule(Runnable task, long delayMs) {
                delays.add(delayMs);
                scheduled.add(task);
            }
            @Override public void cancel(Runnable task) {
                cancelled.add(task);
            }
        }, workerQueue::add, mainQueue::add);

        List<String> existing = List.of("newest", "older");
        List<List<String>> shown = new ArrayList<>();
        for (String blank : List.of("", "  \t", "\" \" ,,,")) {
            search.submit(blank, () -> shown.add(existing),
                    query -> { throw new AssertionError("Empty query must not search"); },
                    (query, result) -> { throw new AssertionError("Empty query must not deliver"); });
        }
        equal(3, shown.size());
        check(shown.get(0) == existing && shown.get(1) == existing && shown.get(2) == existing);
        check(scheduled.isEmpty() && workerQueue.isEmpty() && mainQueue.isEmpty());

        List<String> delivered = new ArrayList<>();
        search.submit("alpha", () -> { throw new AssertionError(); },
                query -> List.of(query.text()), (query, result) -> delivered.addAll(result));
        search.submit("beta", () -> { throw new AssertionError(); },
                query -> List.of(query.text()), (query, result) -> delivered.addAll(result));
        equal(List.of(150L, 150L), delays);
        equal(1, cancelled.size());
        check(cancelled.get(0) == scheduled.get(0));

        // Even if the cancelled timer fires late, its stale request must be dropped.
        scheduled.get(0).run();
        check(workerQueue.isEmpty());

        scheduled.get(1).run();
        equal(1, workerQueue.size());
        workerQueue.removeFirst().run();
        equal(1, mainQueue.size());
        // Supersede before the main thread delivers beta.
        search.submit("gamma", () -> { throw new AssertionError(); },
                query -> List.of(query.text()), (query, result) -> delivered.addAll(result));
        mainQueue.removeFirst().run();
        equal(List.of(), delivered);

        // Deliver gamma normally.
        scheduled.get(2).run();
        workerQueue.removeFirst().run();
        mainQueue.removeFirst().run();
        equal(List.of("gamma"), delivered);

        // Clearing to empty invalidates an in-flight background search.
        search.submit("delta", () -> { throw new AssertionError(); },
                query -> List.of(query.text()), (query, result) -> delivered.addAll(result));
        scheduled.get(3).run();
        int[] emptyCalls = {0};
        search.submit(" ", () -> emptyCalls[0]++,
                query -> { throw new AssertionError(); },
                (query, result) -> delivered.addAll(result));
        workerQueue.removeFirst().run();
        check(mainQueue.isEmpty());
        equal(1, emptyCalls[0]);
        equal(List.of("gamma"), delivered);

        // Cancel (dialog dismiss) drops queued UI delivery.
        search.submit("epsilon", () -> { throw new AssertionError(); },
                query -> List.of(query.text()), (query, result) -> delivered.addAll(result));
        scheduled.get(4).run();
        workerQueue.removeFirst().run();
        equal(1, mainQueue.size());
        search.cancel();
        mainQueue.removeFirst().run();
        equal(List.of("gamma"), delivered);
    }

    private static void highlightsAndMultibyteSnippets() {
        SearchQuery query = SearchQuery.parse("\"café noir\" \"東京\" 👩🏽‍💻");
        String sample = "😀 Cafe\u0301 noir 東京 👩🏽‍💻!";
        SearchPresenter.HighlightedText highlighted = SearchPresenter.highlight(query, sample);
        equal(List.of("Cafe\u0301 noir", "東京", "👩🏽‍💻"), slices(highlighted));

        StringBuilder longBody = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            longBody.append("Introductory sentence ").append(i).append(" with 😀 padding. ");
        }
        longBody.append("Near the middle sits 𠮷野 Cafe\u0301 noir and 👩🏽‍💻 coding in 東京 clearly. ");
        for (int i = 0; i < 20; i++) {
            longBody.append("Trailing notes ").append(i).append(" continue here. ");
        }
        SearchQuery deep = SearchQuery.parse("\"café noir\" 𠮷 👩🏽‍💻");
        SearchPresenter.HighlightedText excerpt = SearchPresenter.snippet(deep, longBody.toString(), 80);
        check(excerpt.text().startsWith("…") && excerpt.text().endsWith("…"));
        check(StandardCharsets.UTF_8.newEncoder().canEncode(excerpt.text()));
        equal(List.of("𠮷", "Cafe\u0301 noir", "👩🏽‍💻"), slices(excerpt));

        // Slicing a string packed with ZWJ emoji and combining marks must stay valid UTF-8.
        String packed = "Cafe\u0301 👩🏽‍💻 ".repeat(25);
        SearchPresenter.HighlightedText compact = SearchPresenter.snippet(
                SearchQuery.parse("👩🏽‍💻"), packed, 15);
        check(StandardCharsets.UTF_8.newEncoder().canEncode(compact.text()));
        check(!compact.highlights().isEmpty());
        for (String match : slices(compact)) equal("👩🏽‍💻", match);
    }

    private static void historyRowsAndOlderTurnDetails() {
        Map<String, TurnStore.Lane> lanes = new LinkedHashMap<>();
        lanes.put("phone", new TurnStore.Lane("done", "Unrelated first lane answer."));
        lanes.put("gpu", new TurnStore.Lane("done", "Saturn rings contain water ice particles."));
        TurnStore.Turn recentTurn = new TurnStore.Turn("101", "req-1", 101L,
                "Stored turn question", "1", "", lanes);
        HistoryStore.Issue issue = new HistoryStore.Issue("101", 101L,
                "What are Saturn rings made of?", "", "1.2 s",
                List.of(new HistoryStore.Lane("phone", "Phone Model", "", "on this phone",
                                "Done · 1.0 s", "Unrelated first lane answer.", 1000),
                        new HistoryStore.Lane("gpu", "GPU Model", "", "on the MacBook",
                                "Done · 1.2 s", "Saturn rings contain water ice particles.", 1200)));

        TurnSearch index = new TurnSearch();
        TurnStore.Turn olderTurn = new TurnStore.Turn("50", "req-0", 50L,
                "How thick are ice sheets?", "1", "",
                Map.of("phone", new TurnStore.Lane("done", "  Polar ice sheets reach kilometers.")));
        index.rebuild(List.of(recentTurn, olderTurn));

        SearchQuery iceQuery = SearchQuery.parse("ice");
        List<TurnSearch.Match> matches = index.search(iceQuery, TurnSearch.Scope.HISTORY, 10);
        List<SearchPresenter.HistoryRow> rows = SearchPresenter.historyRows(matches,
                id -> "101".equals(id) ? issue : null, iceQuery);
        equal(2, rows.size());

        SearchPresenter.HistoryRow recentRow = rows.stream()
                .filter(row -> row.turn().id.equals("101")).findFirst().orElseThrow();
        check(recentRow.issue() == issue);
        equal("What are Saturn rings made of?", recentRow.question().text());
        check(recentRow.snippet().text().contains("water ice particles"));
        equal(List.of("ice"), slices(recentRow.snippet()));
        equal("Phone Model, GPU Model", recentRow.answeredBy());

        SearchPresenter.HistoryRow olderRow = rows.stream()
                .filter(row -> row.turn().id.equals("50")).findFirst().orElseThrow();
        check(olderRow.issue() == null);
        equal("How thick are ice sheets?", olderRow.question().text());
        equal(List.of("ice"), slices(olderRow.question()));
        equal(List.of("ice"), slices(olderRow.snippet()));
        equal("Phone model", olderRow.answeredBy());

        List<SearchPresenter.TurnLaneDetail> detail = SearchPresenter.turnLanes(olderTurn);
        equal(1, detail.size());
        equal("phone", detail.get(0).pane());
        equal("Phone model", detail.get(0).label());
        equal("done", detail.get(0).state());
        equal("Polar ice sheets reach kilometers.", detail.get(0).text());
    }

    private static void noteRowsAndNotebookMatching() {
        NotebookStore.Notebook science = new NotebookStore.Notebook("10", 10L, "Scïence board");
        NotebookStore.Notebook general = new NotebookStore.Notebook("1", 1L, "General");
        NotebookStore.Note tagged = new NotebookStore.Note("2", science.id, 20L,
                "Observatory", "Clear skies above the ridge.", List.of("pulsar", "nebula"), List.of());
        NotebookStore.Note untitled = new NotebookStore.Note("3", general.id, 30L,
                "", "", List.of(), List.of());

        TurnSearch index = new TurnSearch();
        index.upsertNote(science, tagged);
        SearchQuery tagQuery = SearchQuery.parse("nebula");
        TurnSearch.Match hit = index.search(tagQuery, TurnSearch.Scope.NOTEBOOKS, 5).get(0);
        SearchPresenter.NoteRow row = SearchPresenter.noteRow(hit, tagQuery, "Empty note");
        equal("Scïence board", row.notebookTitle().text());
        equal("Observatory", row.noteTitle().text());
        equal("pulsar · nebula", row.snippet().text());
        equal(List.of("nebula"), slices(row.snippet()));
        equal("Empty note", SearchPresenter.noteDisplayTitle(untitled, "Empty note"));

        List<NotebookStore.Notebook> books = List.of(general, science);
        check(SearchPresenter.matchingNotebooks(SearchQuery.parse(" "), books) == books);
        equal(List.of("1"), SearchPresenter.matchingNotebooks(SearchQuery.parse("gen"), books)
                .stream().map(book -> book.id).toList());
        equal(List.of("10"), SearchPresenter.matchingNotebooks(SearchQuery.parse("science"), books)
                .stream().map(book -> book.id).toList());
        equal(List.of("10"), SearchPresenter.matchingNotebooks(SearchQuery.parse("\"science board\""), books)
                .stream().map(book -> book.id).toList());
        equal(List.of(), SearchPresenter.matchingNotebooks(SearchQuery.parse("\"board science\""), books));
    }

    private static void visibleNoteDocumentsSinglePass() {
        equal(List.of(), SearchPresenter.visibleNoteDocuments(null, ""));
        Map<String, String> values = new HashMap<>();
        Map<String, Integer> noteReads = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) {
                if (key.startsWith("note_v1_")) noteReads.merge(key, 1, Integer::sum);
                return values.get(key);
            }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookStore notebooks = new NotebookStore(store);
        equal(List.of(), SearchPresenter.visibleNoteDocuments(notebooks, ""));
        notebooks.upsert(new NotebookStore.Notebook("1", 10L, "First"));
        notebooks.upsert(new NotebookStore.Notebook("2", 20L, "Second"));
        notebooks.upsert(new NotebookStore.Notebook("3", 30L, "Third"));
        notebooks.upsert(new NotebookStore.Note("101", "1", 100L, "One", "alpha", List.of(), List.of()));
        notebooks.upsert(new NotebookStore.Note("202", "2", 200L, "Two", "beta", List.of(), List.of()));
        notebooks.upsert(new NotebookStore.Note("303", "3", 300L, "Three", "gamma", List.of(), List.of()));
        // Corrupt notebook 3 so its note becomes orphaned and must be omitted.
        values.put("notebook_v1_3", "corrupt");
        noteReads.clear();

        List<TurnSearch.NoteDocument> documents = SearchPresenter.visibleNoteDocuments(notebooks, "101");
        equal(1, documents.size());
        equal("2", documents.get(0).notebook().id);
        equal("202", documents.get(0).note().id);
        equal(0, noteReads.getOrDefault("note_v1_101", 0));
        equal(1, noteReads.getOrDefault("note_v1_202", 0));
        equal(1, noteReads.getOrDefault("note_v1_303", 0));
    }

    private static void turnMemoryInteractiveSearchAndNoteHooks(Path directory) throws IOException {
        TurnStore store = new TurnStore(directory.toFile());
        TurnMemory memory = new TurnMemory(store, List.of(), fixture(1));
        memory.accepted(1, "r1", "café", "1", "", List.of("phone"));
        memory.completed(1, Map.of("phone", new TurnStore.Lane("done", "tea")));
        memory.accepted(2, "r2", "coffee beans", "1", "", List.of("phone"));
        memory.completed(2, Map.of("phone", new TurnStore.Lane("done", "roast")));

        // Keyword match ranks ahead of semantic-only match.
        List<TurnSearch.Match> historyHits = memory.search(
                SearchQuery.parse("cafe"), TurnSearch.Scope.HISTORY, 10);
        equal(List.of("1", "2"), historyHits.stream().map(match -> match.turn.id).toList());
        check(historyHits.get(0).keywordMatch && !historyHits.get(1).keywordMatch);

        // Rebuild, upsert, move, rename, delete note, delete notebook.
        NotebookStore.Notebook recipes = new NotebookStore.Notebook("10", 10L, "Recipes");
        NotebookStore.Notebook travel = new NotebookStore.Notebook("11", 11L, "Travel");
        NotebookStore.Note brew = new NotebookStore.Note("100", recipes.id, 100L,
                "Morning", "coffee grind", List.of("espresso"), List.of());
        memory.rebuildNotes(List.of(new TurnSearch.NoteDocument(recipes, brew)));
        // Semantic-only hit in notebooks when BM25 finds nothing.
        List<TurnSearch.Match> semanticNote = memory.search(
                SearchQuery.parse("cafe"), TurnSearch.Scope.NOTEBOOKS, 5);
        equal(1, semanticNote.size());
        equal("100", semanticNote.get(0).note.note().id);
        check(!semanticNote.get(0).keywordMatch);

        // Move note to Travel notebook and update text.
        NotebookStore.Note moved = new NotebookStore.Note("100", travel.id, 100L,
                "Morning", "saturn view", List.of("stargazing"), List.of());
        memory.upsertNote(travel, moved);
        equal(List.of(), memory.search(SearchQuery.parse("recipes"), TurnSearch.Scope.NOTEBOOKS, 5));
        equal("11", memory.search(SearchQuery.parse("stargazing"), TurnSearch.Scope.NOTEBOOKS, 5)
                .get(0).note.notebook().id);

        // Clearing History keeps notes intact.
        memory.clear();
        equal(List.of(), memory.search(SearchQuery.parse("cafe"), TurnSearch.Scope.HISTORY, 5));
        equal("100", memory.search(SearchQuery.parse("stargazing"), TurnSearch.Scope.NOTEBOOKS, 5)
                .get(0).note.note().id);

        // Notebook delete removes its notes; removeNote removes a single note.
        memory.removeNotebook(travel.id);
        equal(List.of(), memory.search(SearchQuery.parse("stargazing"), TurnSearch.Scope.NOTEBOOKS, 5));
        memory.upsertNote(recipes, brew);
        memory.removeNote(brew.id);
        equal(List.of(), memory.search(SearchQuery.parse("espresso"), TurnSearch.Scope.NOTEBOOKS, 5));
    }

    private static List<String> slices(SearchPresenter.HighlightedText highlighted) {
        List<String> result = new ArrayList<>();
        for (SearchPresenter.HighlightRange range : highlighted.highlights()) {
            result.add(highlighted.text().substring(range.start(), range.end()));
        }
        return result;
    }

    private static StaticEmbedder fixture(int coffeeDirection) {
        byte[] vocab = "[UNK]\ncafe\ncoffee\ntea\nsaturn\n".getBytes(StandardCharsets.UTF_8);
        ByteBuffer model = ByteBuffer.allocate(38).order(ByteOrder.LITTLE_ENDIAN).putInt(5).putInt(2);
        for (int i = 0; i < 5; i++) model.putFloat(1);
        model.put(new byte[] {0, 0, 1, 0, (byte) coffeeDirection, 0, -1, 0, 0, 1});
        StaticEmbedder embedder = StaticEmbedder.load(name -> new ByteArrayInputStream(
                name.equals(StaticEmbedder.VOCAB_ASSET) ? vocab : model.array()), 5, 2);
        if (embedder == null) throw new AssertionError("Fixture did not load");
        return embedder;
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
