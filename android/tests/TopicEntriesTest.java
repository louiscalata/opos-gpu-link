package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

public final class TopicEntriesTest {
    private static final byte[] VOCAB =
            "[UNK]\norchard\napple\ncomet\norbit\n".getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args) throws IOException {
        scopeKeys();
        entryTextFormatting();
        chipPredicatesAndLabels();
        filterItemsPreservesOrderAndCombinesQuery();
        replaceByIdPreservesOrderAndDoesNotMutate();
        Path root = Files.createTempDirectory("topic-entries-test");
        try {
            missingEmbeddingsHidesChips(root.resolve("no-embed"));
            historyAndNotebookEntriesWithEmbeddings(root.resolve("with-embed"));
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
        System.out.println("TopicEntriesTest: OK");
    }

    private static void scopeKeys() {
        String scope = TopicEntries.notebookScope("1");
        check(!TopicGroupsCache.SCOPE_HISTORY.equals(scope), "Notebook scope must not collide with history");
        equal("notebook:42", TopicEntries.notebookScope("42"));
        boolean threw = false;
        try {
            TopicEntries.notebookScope(null);
        } catch (NullPointerException expected) {
            threw = true;
        }
        check(threw, "Expected NPE for null notebook ID");
    }

    private static void entryTextFormatting() {
        equal("", TopicEntries.issueText(null));
        HistoryStore.Issue issue = new HistoryStore.Issue("1", 100L, "What is an orbit?",
                "", "", List.of(
                new HistoryStore.Lane("phone", "Phone", "", "", "Done", "A curved path.", 100),
                new HistoryStore.Lane("gpu", "GPU", "", "", "Done", "", 0),
                new HistoryStore.Lane("m1", "M1", "", "", "Done", "Gravity keeps it bound.", 200)));
        equal("What is an orbit?\nA curved path.\nGravity keeps it bound.", TopicEntries.issueText(issue));

        equal("", TopicEntries.noteText(null));
        equal("", TopicEntries.noteEmbedText(null, null));
        NotebookStore.Notebook book = new NotebookStore.Notebook("7", 1L, "Field Notes");
        NotebookStore.Note note = new NotebookStore.Note("10", "7", 2L,
                "Apple pruning", "Trim orchard branches", List.of("fruit", "spring"), List.of());
        equal("Apple pruning\nTrim orchard branches\nfruit\nspring", TopicEntries.noteText(note));
        equal("Field Notes\nApple pruning\nTrim orchard branches\nfruit\nspring",
                TopicEntries.noteEmbedText(book, note));
        equal("Apple pruning\nTrim orchard branches\nfruit\nspring",
                TopicEntries.noteEmbedText(null, note));
    }

    private static void chipPredicatesAndLabels() {
        equal(false, TopicEntries.canCompute(0));
        equal(false, TopicEntries.canCompute(5));
        equal(true, TopicEntries.canCompute(6));

        equal(false, TopicEntries.shouldShowChips(null));
        equal(false, TopicEntries.shouldShowChips(Collections.emptyList()));
        equal(false, TopicEntries.shouldShowChips(List.of(new TopicFilter.Chip(TopicFilter.ALL, "All"))));
        equal(true, TopicEntries.shouldShowChips(List.of(
                new TopicFilter.Chip(TopicFilter.ALL, "All"),
                new TopicFilter.Chip(0, "orchard apple"))));

        TopicFilter.Chip allChip = new TopicFilter.Chip(TopicFilter.ALL, "All");
        TopicFilter.Chip clusterChip = new TopicFilter.Chip(0, "orchard apple");
        equal("All entries", TopicEntries.chipLabel(allChip, "All entries"));
        equal("orchard apple", TopicEntries.chipLabel(clusterChip, "All entries"));
    }

    private static void filterItemsPreservesOrderAndCombinesQuery() {
        List<TopicGroupsCache.Entry> entries = List.of(
                new TopicGroupsCache.Entry("1", "orchard apple", new float[]{1f, 0f}),
                new TopicGroupsCache.Entry("2", "orchard apple", new float[]{0.99f, 0.1f}),
                new TopicGroupsCache.Entry("3", "orchard apple", new float[]{0.99f, -0.1f}),
                new TopicGroupsCache.Entry("4", "comet orbit", new float[]{-1f, 0f}),
                new TopicGroupsCache.Entry("5", "comet orbit", new float[]{-0.99f, 0.1f}),
                new TopicGroupsCache.Entry("6", "comet orbit", new float[]{-0.99f, -0.1f}));
        TopicChipRow row = new TopicChipRow();
        List<TopicClusters.Cluster> groups = TopicGroupsCache.compute(entries);
        check(row.applyResult(row.startRequest(TopicGroupsCache.SCOPE_HISTORY, entries), groups),
                "Expected applyResult to commit");

        List<String> items = Arrays.asList("6", "1", "5", "2", "4", "3");
        equal(items, TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, items, id -> id, id -> true));
        equal(Collections.emptyList(), TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, Collections.<String>emptyList(), id -> id, id -> true));
        equal(Collections.emptyList(), TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, (List<String>) null, id -> id, id -> true));

        List<TopicFilter.Chip> chips = row.chips(TopicGroupsCache.SCOPE_HISTORY);
        check(TopicEntries.shouldShowChips(chips), "Expected chips for 6 clusterable entries");
        check(TopicEntries.isChipSelected(row, TopicGroupsCache.SCOPE_HISTORY, chips.get(0)),
                "Expected All chip selected initially");

        int orchardChipIndex = findChipIndex(chips, "orchard");
        check(orchardChipIndex > 0, "Expected orchard chip");
        row.select(TopicGroupsCache.SCOPE_HISTORY, orchardChipIndex);
        check(TopicEntries.isChipSelected(row, TopicGroupsCache.SCOPE_HISTORY, chips.get(orchardChipIndex)),
                "Expected orchard chip selected");

        equal(List.of("1", "2", "3"), TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, items, id -> id, id -> true));
        equal(List.of("2"), TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, items, id -> id, id -> id.equals("2") || id.equals("5")));

        row.resetSelection(TopicGroupsCache.SCOPE_HISTORY);
        equal(items, TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, items, id -> id, id -> true));
    }

    private static void replaceByIdPreservesOrderAndDoesNotMutate() {
        NotebookStore.Note first = note("101", "1", 10L, "First", "original one");
        NotebookStore.Note second = note("102", "1", 20L, "Second", "original two");
        NotebookStore.Note third = note("103", "1", 30L, "Third", "original three");
        List<NotebookStore.Note> immutable = List.of(first, second, third);

        String equalNotSameId = new StringBuilder("10").append('2').toString();
        check(equalNotSameId != second.id, "Test setup requires distinct String instance");
        NotebookStore.Note updated = note(equalNotSameId, "1", 20L, "Second", "edited two");

        List<NotebookStore.Note> replaced = TopicEntries.replaceById(immutable, updated, item -> item.id);
        check(replaced != immutable, "replaceById must return a new list");
        equal(3, replaced.size());
        equal("original one", replaced.get(0).text);
        equal("edited two", replaced.get(1).text);
        equal("original three", replaced.get(2).text);
        equal("original two", immutable.get(1).text);

        NotebookStore.Note missing = note("999", "1", 40L, "Other", "other");
        List<NotebookStore.Note> unchanged = TopicEntries.replaceById(immutable, missing, item -> item.id);
        check(unchanged != immutable, "replaceById must return a new copy when id is absent");
        equal(immutable, unchanged);

        equal(Collections.emptyList(), TopicEntries.replaceById(
                (List<NotebookStore.Note>) null, updated, item -> item.id));
        equal(Collections.emptyList(), TopicEntries.replaceById(
                Collections.<NotebookStore.Note>emptyList(), updated, item -> item.id));
        equal(immutable, TopicEntries.replaceById(immutable, null, item -> item.id));

        List<NotebookStore.Note> withNull = Arrays.asList(first, null, second);
        List<NotebookStore.Note> replacedWithNull = TopicEntries.replaceById(withNull, updated, item -> item.id);
        equal(3, replacedWithNull.size());
        equal(first, replacedWithNull.get(0));
        equal(null, replacedWithNull.get(1));
        equal(updated, replacedWithNull.get(2));

        List<String> nullKeyItems = Arrays.asList("a", "b");
        equal(nullKeyItems, TopicEntries.replaceById(nullKeyItems, "c", value -> null));

        boolean threw = false;
        try {
            TopicEntries.replaceById(immutable, updated, null);
        } catch (NullPointerException expected) {
            threw = true;
        }
        check(threw, "Expected NPE for null idOf extractor");
    }

    private static void missingEmbeddingsHidesChips(Path directory) throws IOException {
        List<HistoryStore.Issue> issues = sixIssues();
        TurnMemory memory = new TurnMemory(directory.toFile(), issues, null);
        equal(false, memory.hasEmbeddings());
        equal(Collections.emptyList(), memory.historyTopicEntries(issues));

        NotebookStore.Notebook book = new NotebookStore.Notebook("1", 1L, "Notes");
        List<NotebookStore.Note> notes = sixNotes("1");
        for (NotebookStore.Note note : notes) memory.upsertNote(book, note);
        equal(Collections.emptyList(), memory.noteTopicEntries(book, notes));

        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> empty = memory.historyTopicEntries(issues);
        row.applyResult(row.startRequest(TopicGroupsCache.SCOPE_HISTORY, empty),
                TopicGroupsCache.compute(empty));
        equal(false, TopicEntries.shouldShowChips(row.chips(TopicGroupsCache.SCOPE_HISTORY)));
    }

    private static void historyAndNotebookEntriesWithEmbeddings(Path directory) throws IOException {
        StaticEmbedder embedder = syntheticEmbedder();
        List<HistoryStore.Issue> issues = sixIssues();
        TurnMemory memory = new TurnMemory(directory.toFile(), issues.subList(0, 5), embedder);
        equal(true, memory.hasEmbeddings());

        // 5 indexed in TurnStore + 1 fallback issue only in HistoryStore: all 6 get vectors.
        List<TopicGroupsCache.Entry> historyEntries = memory.historyTopicEntries(issues);
        equal(6, historyEntries.size());
        for (TopicGroupsCache.Entry entry : historyEntries) {
            check(entry.vector() != null && entry.vector().length == 2,
                    "Expected 2-dim vector for history issue " + entry.id());
        }

        TopicGroupsCache cache = new TopicGroupsCache();
        TopicChipRow row = new TopicChipRow();
        TopicGroupsCache.Request historyReq = row.startRequest(TopicGroupsCache.SCOPE_HISTORY, historyEntries);
        List<TopicClusters.Cluster> historyGroups =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, historyEntries);
        equal(2, historyGroups.size());
        check(row.applyResult(historyReq, historyGroups), "Expected history clusters to apply");

        int cometChip = findChipIndex(row.chips(TopicGroupsCache.SCOPE_HISTORY), "comet");
        check(cometChip > 0, "Expected comet topic chip in history");
        row.select(TopicGroupsCache.SCOPE_HISTORY, cometChip);
        List<HistoryStore.Issue> filteredHistory = TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, issues, issue -> issue.id, id -> true);
        equal(List.of("4", "5", "6"), filteredHistory.stream().map(issue -> issue.id).toList());

        // Notebook entries: 5 indexed in TurnSearch + 1 unindexed fallback note.
        NotebookStore.Notebook book = new NotebookStore.Notebook("1", 1L, "Journal");
        List<NotebookStore.Note> notes = sixNotes("1");
        for (int i = 0; i < 5; i++) memory.upsertNote(book, notes.get(i));
        List<TopicGroupsCache.Entry> noteEntries = memory.noteTopicEntries(book, notes);
        equal(6, noteEntries.size());
        for (TopicGroupsCache.Entry entry : noteEntries) {
            check(entry.vector() != null && entry.vector().length == 2,
                    "Expected 2-dim vector for note " + entry.id());
        }

        String notebookScope = TopicEntries.notebookScope(book.id);
        TopicGroupsCache.Request noteReq = row.startRequest(notebookScope, noteEntries);
        List<TopicClusters.Cluster> noteGroups = cache.getOrCompute(notebookScope, noteEntries);
        equal(2, noteGroups.size());
        check(row.applyResult(noteReq, noteGroups), "Expected notebook clusters to apply");

        int orchardChip = findChipIndex(row.chips(notebookScope), "orchard");
        check(orchardChip > 0, "Expected orchard topic chip in notebook");
        row.select(notebookScope, orchardChip);
        List<NotebookStore.Note> filteredNotes = TopicEntries.filterItems(
                row, notebookScope, notes, note -> note.id, id -> true);
        equal(List.of("101", "102", "103"), filteredNotes.stream().map(note -> note.id).toList());

        // History scope selection remains unaffected by notebook scope selection.
        equal(List.of("4", "5", "6"), TopicEntries.filterItems(
                row, TopicGroupsCache.SCOPE_HISTORY, issues, issue -> issue.id, id -> true)
                .stream().map(issue -> issue.id).toList());

        // Invalidating notebook scope resets its chips & selection without touching history.
        row.invalidate(notebookScope);
        cache.invalidate(notebookScope);
        equal(false, TopicEntries.shouldShowChips(row.chips(notebookScope)));
        equal(TopicFilter.ALL, row.selectedIndex(notebookScope));
        check(TopicEntries.shouldShowChips(row.chips(TopicGroupsCache.SCOPE_HISTORY)),
                "History chips should stay intact after notebook invalidation");
    }

    private static StaticEmbedder syntheticEmbedder() {
        byte[] model = ByteBuffer.allocate(38).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(5).putInt(2)
                .putFloat(1f).putFloat(1f).putFloat(1f).putFloat(1f).putFloat(1f)
                .put(new byte[]{0, 0, 100, 0, 99, 10, -100, 0, -99, -10})
                .array();
        StaticEmbedder embedder = StaticEmbedder.load(name -> {
            byte[] data = name.endsWith("vocab.txt") ? VOCAB : model;
            if (data == null) throw new FileNotFoundException(name);
            return new ByteArrayInputStream(data);
        }, 5, 2);
        if (embedder == null) throw new AssertionError("Synthetic embedder failed to load");
        return embedder;
    }

    private static List<HistoryStore.Issue> sixIssues() {
        return List.of(
                issue("1", 10L, "orchard apple", "apple harvest"),
                issue("2", 20L, "orchard tree", "apple orchard"),
                issue("3", 30L, "apple grove", "orchard apple"),
                issue("4", 40L, "comet orbit", "orbit comet"),
                issue("5", 50L, "comet tail", "comet orbit"),
                issue("6", 60L, "orbit path", "comet orbit"));
    }

    private static HistoryStore.Issue issue(String id, long askedAtMs, String question, String answer) {
        return new HistoryStore.Issue(id, askedAtMs, question, "", "",
                List.of(new HistoryStore.Lane("phone", "Phone", "", "", "Done", answer, 500)));
    }

    private static List<NotebookStore.Note> sixNotes(String notebookId) {
        return List.of(
                note("101", notebookId, 10L, "orchard", "apple orchard"),
                note("102", notebookId, 20L, "apple", "orchard apple"),
                note("103", notebookId, 30L, "orchard", "apple"),
                note("104", notebookId, 40L, "comet", "orbit comet"),
                note("105", notebookId, 50L, "orbit", "comet orbit"),
                note("106", notebookId, 60L, "comet", "orbit"));
    }

    private static NotebookStore.Note note(String id, String notebookId, long createdAtMs,
                                           String title, String text) {
        return new NotebookStore.Note(id, notebookId, createdAtMs, title, text,
                Collections.emptyList(), Collections.emptyList());
    }

    private static int findChipIndex(List<TopicFilter.Chip> chips, String needle) {
        for (int i = 1; i < chips.size(); i++) {
            if (chips.get(i).label().contains(needle)) return i;
        }
        return -1;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected=" + expected + " actual=" + actual);
        }
    }
}
