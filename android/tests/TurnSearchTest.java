package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class TurnSearchTest {
    public static void main(String[] args) {
        envelopeShapedTypedQuestion();
        TurnSearch index = new TurnSearch();
        TurnStore.Turn best = turn(1, "orchard apple", "apple mango");
        TurnStore.Turn second = turn(2, "orchard apple", "water soil");
        TurnStore.Turn unrelated = turn(3, "東京の天気", "한글 café");
        index.rebuild(List.of(best, second, unrelated));

        equal(List.of("1", "2"), ids(index.search("APPLE mango", turn -> true, 5)));
        equal(List.of("2"), ids(index.search("apple", turn -> turn.id.equals("2"), 1)));
        equal(List.of("1"), ids(index.search("apple", turn -> true, 1)));
        equal(List.of("3"), ids(index.search("京都", turn -> true, 5)));
        equal(List.of("3"), ids(index.search("글 CAFÉ", turn -> true, 5)));
        equal(List.of(), ids(index.search(",,,", turn -> true, 5)));
        equal(List.of(), ids(index.search("apple", turn -> true, 0)));

        TurnStore.Turn revised = turn(1, "orchard pear", "pear");
        index.upsert(revised);
        equal(List.of("2"), ids(index.search("apple", turn -> true, 5)));
        equal(List.of(), ids(index.search("mango", turn -> true, 5)));
        index.remove("3");
        index.remove("3");
        equal(List.of(), ids(index.search("天気", turn -> true, 5)));

        TurnSearch rebuilt = new TurnSearch();
        rebuilt.rebuild(List.of(second, revised));
        List<TurnSearch.Match> fresh = rebuilt.search("orchard pear", turn -> true, 10);
        List<TurnSearch.Match> incremental = index.search("orchard pear", turn -> true, 10);
        equal(ids(fresh), ids(incremental));
        for (int i = 0; i < fresh.size(); i++) equal(fresh.get(i).score, incremental.get(i).score);

        index.clear();
        equal(List.of(), ids(index.search("pear", turn -> true, 10)));
        measureBuild();
    }

    private static void envelopeShapedTypedQuestion() {
        String typed = "Earlier in this conversation:\nNotes about Saturn"
                + "\n\nQuestion:\nWhich planet has rings?\n\nQuestion:\nWhy?";
        TurnSearch search = new TurnSearch();
        search.rebuild(List.of(new TurnStore.Turn("77", "", 77, typed, "", "",
                Map.of("phone", new TurnStore.Lane("done", "See the diagram.")))));
        equal(List.of("77"), ids(search.search("Saturn", turn -> true, 5)));
        equal(List.of("77"), ids(search.search("rings", turn -> true, 5)));
    }

    private static void measureBuild() {
        List<TurnStore.Turn> turns = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) {
            turns.add(turn(i, "How do I repot specimen " + i + " in 東京?",
                    "Water the roots and use soil suitable for cultivar" + i + "."));
        }
        TurnSearch search = new TurnSearch();
        long baseline = usedHeapAfterGc();
        long start = System.nanoTime();
        search.rebuild(turns);
        long duration = System.nanoTime() - start;
        long retained = usedHeapAfterGc() - baseline;
        equal(5_000, search.search("repot", turn -> true, 5_000).size());
        System.out.printf(java.util.Locale.ROOT,
                "TurnSearch 5000 turns: %.2f ms build, %d bytes approximate retained heap delta%n",
                duration / 1_000_000.0, retained);
    }

    private static long usedHeapAfterGc() {
        Runtime runtime = Runtime.getRuntime();
        runtime.gc();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static TurnStore.Turn turn(int id, String question, String answer) {
        return new TurnStore.Turn(Integer.toString(id), "", id, question, "", "",
                Map.of("model", new TurnStore.Lane("done", answer)));
    }

    private static List<String> ids(List<TurnSearch.Match> matches) {
        List<String> ids = new ArrayList<>();
        for (TurnSearch.Match match : matches) ids.add(match.turn.id);
        return ids;
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
