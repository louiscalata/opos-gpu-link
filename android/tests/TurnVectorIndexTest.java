package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class TurnVectorIndexTest {
    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("turn-vectors-test");
        try {
            hybridRanking(root.resolve("scores"));
            keywordFirstSearch(root.resolve("search"));
            scopedHybridNormalization(root.resolve("scoped"));
            fractionalBm25Hybrid(root.resolve("fractional"));
            cacheLifecycle(root.resolve("lifecycle"));
            contextRetrieval(root.resolve("context"));
            hybridByteBudget(root.resolve("budget"));
            hybridTypedQuestionLimit(root.resolve("typed-limit"));
        } finally {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("TurnVectorIndexTest: OK");
    }

    private static void keywordFirstSearch(Path directory) {
        TurnSearch search = new TurnSearch(new TurnVectorIndex(directory, fixture(1)));
        search.rebuild(List.of(turn(1, "café", "tea tea"), turn(2, "coffee", "coffee"),
                turn(3, "tea", "tea")));
        NotebookStore.Notebook notebook = new NotebookStore.Notebook("10", 10, "recipes");
        search.upsertNote(notebook, new NotebookStore.Note("2", notebook.id, 2, "brew", "coffee",
                List.of(), List.of()));
        SearchQuery cafe = SearchQuery.parse("CAFE");
        List<TurnSearch.Match> matches = search.search(cafe, TurnSearch.Scope.ALL, 10);
        equal(3, matches.size());
        equal("1", matches.get(0).turn.id);
        check(matches.get(0).keywordMatch && !matches.get(1).keywordMatch && !matches.get(2).keywordMatch);
        close(0, matches.get(0).score);
        close(0.5, matches.get(1).score);
        close(0.5, matches.get(2).score);
        equal("2", search.search(cafe, TurnSearch.Scope.NOTEBOOKS, 1).get(0).note.note().id);
        equal("2", search.search(SearchQuery.parse("coffee"), TurnSearch.Scope.HISTORY, 1).get(0).turn.id);
        equal(List.of(), search.search(SearchQuery.parse("unrecognized"), TurnSearch.Scope.ALL, 10));
        equal(List.of(), search.search(SearchQuery.parse(" "), TurnSearch.Scope.ALL, 10));
        equal(1, search.search(SearchQuery.parse("\"cafe\""), TurnSearch.Scope.ALL, 10).size());
        search.upsert(turn(4, "café", "coffee coffee"));
        matches = search.search(cafe, TurnSearch.Scope.HISTORY, 10);
        equal(List.of("4", "1", "2"), matches.stream().map(match -> match.turn.id).toList());
        close(1, matches.get(0).score);
        close(0, matches.get(1).score);
        search.removeNote("2");
        equal(List.of(), search.search(cafe, TurnSearch.Scope.NOTEBOOKS, 10));
    }

    private static void hybridRanking(Path directory) {
        TurnStore.Turn lexical = turn(1, "café tea", "tea");
        TurnStore.Turn semantic = turn(2, "Coffee", "Coffee");
        TurnStore.Turn opposite = turn(3, "Tea", "Tea");
        TurnSearch search = new TurnSearch(new TurnVectorIndex(directory, fixture(1)));
        search.rebuild(List.of(lexical, semantic, opposite));
        List<TurnSearch.Match> matches = search.search("café", turn -> true, 5);
        equal(List.of("2", "1", "3"), matches.stream().map(match -> match.turn.id).toList());
        close(0.5, matches.get(0).score);
        close(0, matches.get(1).score);
        close(-0.5, matches.get(2).score);
        equal(List.of("1"), search.search("café", turn -> turn == lexical, 5)
                .stream().map(match -> match.turn.id).toList());
        equal(List.of("3", "2", "1"), search.search("unrecognized", turn -> true, 5)
                .stream().map(match -> match.turn.id).toList());
    }

    private static void scopedHybridNormalization(Path directory) {
        TurnStore.Turn outOfScope = turn(1, "café café", "café café", "2");
        TurnStore.Turn strongInScope = turn(2, "café café", "tea tea", "1");
        TurnStore.Turn weakInScope = turn(3, "café tea", "plum plum", "1");
        TurnStore.Turn semanticInScope = turn(4, "coffee coffee", "saturn plum", "1");
        TurnSearch search = new TurnSearch(new TurnVectorIndex(directory, fixture(1)));
        search.rebuild(List.of(outOfScope, strongInScope, weakInScope, semanticInScope));

        List<TurnSearch.Match> scoped = search.search("café", turn -> turn.notebookId.equals("1"), 5);
        equal(List.of("2", "4", "3"), scoped.stream().map(match -> match.turn.id).toList());
        close(0.5, scoped.get(0).score);
        close(1.0 / Math.sqrt(5.0), scoped.get(1).score);
        close(0.5 * (8.0 / 11.0), scoped.get(2).score);
    }

    private static void fractionalBm25Hybrid(Path directory) {
        TurnStore.Turn topLexical = turn(1, "café café", "café plum");
        TurnStore.Turn midLexical = turn(2, "café café", "tea tea");
        TurnStore.Turn lowLexicalSemantic = turn(3, "café coffee", "plum plum");
        TurnStore.Turn lowLexicalNeutral = turn(4, "café tea", "plum plum");
        TurnSearch search = new TurnSearch(new TurnVectorIndex(directory, fixture(1)));
        search.rebuild(List.of(topLexical, midLexical, lowLexicalSemantic, lowLexicalNeutral));

        List<TurnSearch.Match> matches = search.search("café", turn -> true, 5);
        equal(List.of("1", "3", "2", "4"), matches.stream().map(match -> match.turn.id).toList());
        close(1.0, matches.get(0).score);
        close(0.5 * (7.0 / 11.0) + 0.5, matches.get(1).score);
        close(0.5 * (7.0 / 8.0), matches.get(2).score);
        close(0.5 * (7.0 / 11.0), matches.get(3).score);
    }

    private static void cacheLifecycle(Path directory) throws IOException {
        TurnStore store = new TurnStore(directory.toFile(), 1, TurnStore.MAX_BYTES);
        TurnMemory memory = new TurnMemory(store, List.of(), fixture(1));
        memory.accepted(1, "ask", "Saturn", "notebook", "", List.of("phone"));
        Path file = vectors(directory).get(0);
        byte[] pending = Files.readAllBytes(file);
        memory.completed(1, Map.of("phone", new TurnStore.Lane("done", "Coffee")));
        byte[] completed = Files.readAllBytes(file);
        check(!Arrays.equals(pending, completed));

        FileTime preserved = FileTime.fromMillis(100_000);
        Files.setLastModifiedTime(file, preserved);
        memory.detachNotebook("notebook");
        equal(preserved, Files.getLastModifiedTime(file));
        store = new TurnStore(directory.toFile(), 1, TurnStore.MAX_BYTES);
        new TurnMemory(store, List.of(), fixture(1));
        equal(preserved, Files.getLastModifiedTime(file));

        byte[] damaged = completed.clone();
        damaged[damaged.length - 5] ^= 1;
        Files.write(file, damaged);
        new TurnMemory(store, List.of(), fixture(1));
        check(Arrays.equals(completed, Files.readAllBytes(file)));

        store.updateLane("1", "phone", new TurnStore.Lane("done", "Tea"));
        new TurnMemory(store, List.of(), fixture(1));
        check(!Arrays.equals(completed, Files.readAllBytes(file)));

        byte[] beforeUpgrade = Files.readAllBytes(file);
        new TurnMemory(store, List.of(), fixture(-1));
        check(!Arrays.equals(beforeUpgrade, Files.readAllBytes(file)));

        memory = new TurnMemory(store, List.of(), null);
        memory.accepted(2, "next", "Tea", "", "", List.of("phone"));
        check(vectors(directory).isEmpty());
        memory = new TurnMemory(store, List.of(), fixture(1));
        Path remaining = vectors(directory).get(0);
        memory = new TurnMemory(store, List.of(), null);
        Files.copy(remaining, remaining.resolveSibling("vector-write-interrupted.tmp"));
        memory.clear();
        try (Stream<Path> files = Files.list(remaining.getParent())) {
            equal(0L, files.count());
        }
        new TurnMemory(store, List.of(), fixture(1));
        check(vectors(directory).isEmpty());
    }

    private static void contextRetrieval(Path directory) throws IOException {
        TurnStore store = new TurnStore(directory.toFile());
        store.recordAccepted(turn(1, "Coffee", "A useful older answer."));
        store.recordAccepted(turn(2, "Coffee", "An out-of-scope answer.", "2"));
        store.recordAccepted(turn(3, "Saturn", "An unrelated answer."));
        StringBuilder longAnswer = new StringBuilder("First recent answer. ");
        for (int i = 0; i < 300; i++) {
            longAnswer.append("Trail marker ").append(i).append(" is on the route.\n");
        }
        HistoryStore.Issue anchor = issue(30, "Recent anchor", longAnswer.toString());
        HistoryStore.Issue recent = issue(29, "Recent predecessor", "Second recent answer.");
        HistoryStore.Issue third = issue(28, "Third recent", "Third recent answer.");
        List<HistoryStore.Issue> history = List.of(recent, third);
        TurnMemory memory = new TurnMemory(store, List.of(), fixture(1));
        String query = "Any café recommendations?";
        String packed = memory.pack(query, FollowUpContext.Source.NOTEBOOK, anchor, "phone",
                history, "1", List.of());
        int second = packed.indexOf("Second recent answer.");
        int older = packed.indexOf("A useful older answer.");
        int first = packed.indexOf("First recent answer.");
        if (first < 0 || second <= first || older <= second) throw new AssertionError(packed);
        check(packed.indexOf("Third recent answer.") > older);
        check(packed.indexOf("An unrelated answer.") > older);
        check(!packed.contains("An out-of-scope answer."));
        check(packed.endsWith(query));

        String global = new TurnMemory(store, List.of(), fixture(1)).pack(query,
                FollowUpContext.Source.HISTORY, anchor, "phone", history, "", List.of());
        check(global.contains("An out-of-scope answer."));
        TurnMemory keywords = new TurnMemory(store, List.of(), null);
        String fallback = keywords.pack(query,
                FollowUpContext.Source.HISTORY, anchor, "phone", history, "", List.of());
        equal(4096, fallback.getBytes(StandardCharsets.UTF_8).length);
        check(!fallback.contains("A useful older answer."));
        String lexical = keywords.pack("Any coffee suggestions?", FollowUpContext.Source.HISTORY,
                recent, "phone", List.of(), "", List.of());
        check(lexical.contains("A useful older answer."));
        check(!lexical.contains("An unrelated answer."));

        String upgraded = new TurnMemory(store, List.of(), fixture(-1)).pack(query,
                FollowUpContext.Source.HISTORY, anchor, "phone", history, "", List.of());
        int unrelated = upgraded.indexOf("An unrelated answer.");
        check(unrelated >= 0 && unrelated < upgraded.indexOf("A useful older answer."));
    }

    private static void hybridByteBudget(Path directory) throws IOException {
        StringBuilder answer = new StringBuilder("資料🙂。");
        for (int page = 1; page <= 20; page++) {
            answer.append(" 第").append(page).append("章の記録を読みました📚。");
        }
        String text = answer.toString();
        HistoryStore.Issue anchor = issue(100, "最近😀?", text);
        List<HistoryStore.Issue> history = new ArrayList<>();
        history.add(issue(99, "前回📚?", text));
        for (int i = 1; i <= 24; i++) {
            history.add(issue(99 - i, "History " + i + " 記録📚?", text));
        }
        String typed = "café 海🌊?";
        TurnStore store = new TurnStore(directory.toFile());
        for (int rankedCount : List.of(4, 24)) {
            for (int i = 1; i <= rankedCount; i++) {
                store.recordAccepted(turn(i, "Coffee " + i + " 珈琲☕?", text));
            }
            TurnMemory memory = new TurnMemory(store, List.of(), fixture(1));
            String packed = memory.pack(typed, FollowUpContext.Source.HISTORY, anchor, "phone",
                    history, "", List.of());
            checkPacked(packed, typed);
            check(utf8Length(packed) >= 4093);
            check(packed.contains("Q: 最近😀?\nA: 資料🙂。"));
            int recent = packed.indexOf("Q: 前回📚?\nA: 資料🙂。");
            int ranked = packed.indexOf("Q: Coffee " + rankedCount + " 珈琲☕?\nA: 資料🙂。");
            check(recent >= 0 && ranked > recent);
            if (rankedCount == 4) {
                check(packed.indexOf("Q: History 1 記録📚?\nA: 資料🙂。") > ranked);
                check(!packed.contains("History 24"));
            } else {
                check(!packed.contains("Coffee 1 珈琲"));
                check(!packed.contains("History 1"));
            }
        }
    }

    private static void hybridTypedQuestionLimit(Path directory) throws IOException {
        TurnMemory memory = new TurnMemory(directory.toFile(), List.of(), fixture(1));
        HistoryStore.Issue anchor = issue(1, "最近😀?", "資料🙂。");
        String framing = "Earlier in this conversation:\nQ: 最近😀?\nA: 資料\n\nQuestion:\n";
        String typedPrefix = "café " + "海🌊".repeat(570);
        // Leave three bytes past 資料, so the four-byte emoji cannot fit.
        String almostFull = typedPrefix + " ".repeat(4093 - utf8Length(framing + typedPrefix));
        String packed = memory.pack(almostFull, FollowUpContext.Source.HISTORY, anchor, "phone",
                List.of(), "", List.of());
        equal(framing + almostFull, packed);
        checkPacked(packed, almostFull);

        String atLimit = almostFull + " ".repeat(4096 - utf8Length(almostFull));
        equal(atLimit, memory.pack(atLimit, FollowUpContext.Source.HISTORY, anchor, "phone",
                List.of(), "", List.of()));
        try {
            memory.pack(atLimit + "?", FollowUpContext.Source.HISTORY, anchor, "phone",
                    List.of(), "", List.of());
            throw new AssertionError("Accepted a 4,097-byte typed question");
        } catch (IllegalArgumentException expected) {
            // The typed question alone exceeds the budget.
        }
    }

    private static void checkPacked(String packed, String typed) {
        check(StandardCharsets.UTF_8.newEncoder().canEncode(packed));
        check(utf8Length(packed) <= 4096);
        check(packed.endsWith("\n\nQuestion:\n" + typed));
    }

    private static int utf8Length(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static HistoryStore.Issue issue(long id, String question, String text) {
        return new HistoryStore.Issue(Long.toString(id), id, question, "", "",
                List.of(new HistoryStore.Lane("phone", "", "", "", "done", text, 0)),
                false, "", "1", "");
    }

    private static TurnStore.Turn turn(long id, String question, String answer) {
        return turn(id, question, answer, "1");
    }

    private static TurnStore.Turn turn(long id, String question, String answer, String notebook) {
        return new TurnStore.Turn(Long.toString(id), "", id, question, notebook, "",
                Map.of("phone", new TurnStore.Lane("done", answer)));
    }

    private static List<Path> vectors(Path directory) throws IOException {
        try (Stream<Path> paths = Files.walk(directory)) {
            return paths.filter(path -> path.toString().endsWith(".vec")).toList();
        }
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

    private static void close(double expected, double actual) {
        if (!(Math.abs(expected - actual) < 1e-6)) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
