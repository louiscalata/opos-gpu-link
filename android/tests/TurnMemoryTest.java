package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class TurnMemoryTest {
    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("turn-memory-test");
        try {
            acceptAndComplete(root.resolve("accept"));
            overlappingTurns(root.resolve("overlap"));
            scopesAndBudget(root.resolve("scopes"));
            clearAndEvict(root.resolve("evict"));
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("TurnMemoryTest: OK");
    }

    private static void acceptAndComplete(Path directory) throws IOException {
        HistoryStore.Issue imported = issue(1, "", "3", "orbits", "An old archive answer.");
        TurnStore store = new TurnStore(directory.toFile());
        TurnMemory memory = new TurnMemory(store, List.of(imported));
        equal("", store.get("1").requestId);
        equal("An old archive answer.", store.get("1").lanes.get("phone").text);

        memory.accepted(2, "ask-2", "How do satellites move?", "3", "1", List.of("phone", "gpu"));
        TurnStore.Turn accepted = new TurnStore(directory.toFile()).get("2");
        equal("ask-2", accepted.requestId);
        equal(2L, accepted.askedAtMs);
        equal("How do satellites move?", accepted.question);
        equal("3", accepted.notebookId);
        equal("1", accepted.parentId);
        equal("pending", accepted.lanes.get("phone").state);
        equal("pending", accepted.lanes.get("gpu").state);
        equal(null, TurnMemory.terminalLane("answering", "partial", false));

        HistoryStore.Issue anchor = issue(3, "2", "3", "New question", "The latest answer.");
        String query = "What are polar orbits?";
        String withoutFinal = pack(memory, query, FollowUpContext.Source.CHAIN, anchor, "", "3", List.of(anchor));
        contains(withoutFinal, "An old archive answer.");
        excludes(withoutFinal, accepted.question);

        TurnStore.Lane done = TurnMemory.terminalLane("done", "Satellites can use polar orbits.", false);
        memory.completed(2, Map.of("phone", done, "m1", done));
        TurnStore.Turn firstCompletion = store.get("2");
        equal("done", firstCompletion.lanes.get("phone").state);
        equal("pending", firstCompletion.lanes.get("gpu").state);
        equal(null, firstCompletion.lanes.get("m1"));
        memory.completed(2, Map.of("phone", done));
        equal(firstCompletion, store.get("2"));
        contains(pack(memory, query, FollowUpContext.Source.CHAIN, anchor, "phone", "3", List.of(anchor)),
                done.text);
        excludes(pack(memory, query, FollowUpContext.Source.CHAIN, anchor, "gpu", "3", List.of(anchor)),
                done.text);
        memory.completed(2, Map.of("gpu", TurnMemory.terminalLane("done", "broken", true)));
        equal("failed", store.get("2").lanes.get("gpu").state);
        memory.completed(2, Map.of("gpu", TurnMemory.terminalLane("cancelled", "partial", false)));
        equal("cancelled", store.get("2").lanes.get("gpu").state);

        memory.accepted(2, "other", "Duplicate acceptance", "9", "", List.of("phone"));
        equal("ask-2", store.get("2").requestId);
        TurnStore reopened = new TurnStore(directory.toFile());
        TurnMemory restarted = new TurnMemory(reopened,
                List.of(issue(4, "", "3", "Late import", "Past the migration marker.")));
        equal(null, reopened.get("4"));
        contains(pack(restarted, query, FollowUpContext.Source.CHAIN, anchor, "phone", "3", List.of(anchor)),
                done.text);
    }

    private static void overlappingTurns(Path directory) throws IOException {
        TurnStore store = new TurnStore(directory.toFile());
        TurnMemory memory = new TurnMemory(store, List.of());
        TurnCompletions completions = new TurnCompletions();
        String first = "How do satellites move?";
        String second = "How do I draw an orbit?";
        List<String> panes = List.of("phone", "gpu");
        LaneSelection selection = new LaneSelection(new LaneSelection.Store() {
            public boolean contains(String key) { return false; }
            public boolean get(String key, boolean fallback) { return fallback; }
            public void put(String key, boolean value) { throw new AssertionError("Selection changed"); }
        });
        Map<String, Boolean> ready = Map.of("phone", true, "gpu", true);
        equal(panes, selection.planSend(panes, ready, true, false, pane -> true).panes());
        memory.accepted(1, "first", first, "", "", panes);
        completions.bind(1, first, Map.of("phone", "phone-1", "gpu", "gpu-1"));
        completions.record(memory, Map.of("phone", done("phone-1", first, "They orbit Earth."),
                "gpu", new TurnCompletions.Answer("gpu-1", first, null)));
        equal("They orbit Earth.", store.get("1").lanes.get("phone").text);
        equal("pending", store.get("1").lanes.get("gpu").state);

        Map<String, Boolean> open = Map.of("gpu", true);
        equal(false, selection.composerStop(List.of("phone"), panes, ready, open, true));
        List<String> next = selection.planSend(panes, ready, true, false,
                pane -> !open.containsKey(pane)).panes();
        equal(List.of("phone"), next);
        memory.accepted(2, "second", second, "", "", next);
        completions.bind(2, second, Map.of("phone", "phone-2"));
        completions.record(memory, Map.of("gpu", done("wrong-id", first, "Unrelated answer.")));
        completions.record(memory, Map.of("gpu", done("gpu-1", second, "Wrong question.")));
        equal("pending", store.get("1").lanes.get("gpu").state);

        completions.record(memory, Map.of("gpu", done("gpu-1", first, "A polar orbit crosses the poles.")));
        equal("done", store.get("1").lanes.get("gpu").state);
        equal("pending", store.get("2").lanes.get("phone").state);
        completions.record(memory, Map.of("phone", done("phone-2", second, "Draw an ellipse.")));
        completions.record(memory, Map.of("gpu", done("gpu-1", first, "Duplicate terminal snapshot.")));
        TurnStore reopened = new TurnStore(directory.toFile());
        equal("A polar orbit crosses the poles.", reopened.get("1").lanes.get("gpu").text);
        equal("Draw an ellipse.", reopened.get("2").lanes.get("phone").text);
        equal(null, reopened.get("2").lanes.get("gpu"));
    }

    private static TurnCompletions.Answer done(String id, String question, String answer) {
        return new TurnCompletions.Answer(id, question, TurnMemory.terminalLane("done", answer, false));
    }

    private static void scopesAndBudget(Path directory) throws IOException {
        String typedTemplate = "Earlier in this conversation:\nCedar trail notes"
                + "\n\nQuestion:\nWhere are the cedar trees?\n\nQuestion:\nWhy?";
        HistoryStore.Issue old = issue(10, "", "3", typedTemplate, "Look along the trail.");
        HistoryStore.Issue linked = issue(11, "10", "3", "Trail plan", "Take the accessible path.");
        HistoryStore.Issue anchor = issue(14, "11", "3", "Cedar routes", "Start at the trailhead.");
        HistoryStore.Issue other = issue(12, "", "4", "Cedar parking", "Use the north lot.");
        HistoryStore.Issue duplicate = issue(13, "", "3", "CEDAR ROUTES", "Start at the trailhead.");
        TurnMemory memory = new TurnMemory(directory.toFile(), List.of(old, linked, anchor, other, duplicate));
        String question = "Any cedar pointers?";
        String chain = pack(memory, question, FollowUpContext.Source.CHAIN, anchor, "", "3", List.of(anchor));
        contains(chain, "Q: " + typedTemplate + "\nA: Look along the trail.");
        excludes(chain, "Use the north lot.");
        check(chain.indexOf("Start at the trailhead.") < chain.indexOf(old.lanes.get(0).text));

        String history = pack(memory, question, FollowUpContext.Source.HISTORY, anchor, "", "3", List.of(anchor));
        contains(history, "Use the north lot.");
        equal(history.indexOf("Start at the trailhead."), history.lastIndexOf("Start at the trailhead."));
        String notebook = pack(memory, question, FollowUpContext.Source.NOTEBOOK, anchor, "", "3", List.of(anchor));
        contains(notebook, old.lanes.get(0).text);
        excludes(notebook, "Use the north lot.");

        HistoryStore.Issue full = issue(15, "10", "3", "Recent notes", trailGuide(""));
        String bounded = pack(memory, question, FollowUpContext.Source.CHAIN, full, "", "3", List.of(full));
        equal(4096, bounded.getBytes(StandardCharsets.UTF_8).length);
        contains(bounded, "Trail marker 1");
        excludes(bounded, old.lanes.get(0).text);
        check(bounded.endsWith(question));

        memory.accepted(16, "", "Cedar trail maps?", "3", "10", List.of("phone"));
        String unicode = "A map points to the cedar trail.\n" + trailGuide("🌲");
        memory.completed(16, Map.of("phone", new TurnStore.Lane("done", unicode)));
        String unicodePacked = pack(memory, "Explain cedar trail maps", FollowUpContext.Source.HISTORY,
                anchor, "", "3", List.of(anchor));
        check(unicodePacked.getBytes(StandardCharsets.UTF_8).length <= 4096);
        check(unicodePacked.contains("🌲"));
        check(StandardCharsets.UTF_8.newEncoder().canEncode(unicodePacked));

        memory.detachNotebook("3");
        equal(question, pack(memory, question, FollowUpContext.Source.NOTEBOOK, anchor, "", "3",
                List.of(anchor, old)));
        contains(pack(memory, question, FollowUpContext.Source.HISTORY, anchor, "", "3", List.of(anchor)),
                old.lanes.get(0).text);
    }

    private static void clearAndEvict(Path directory) throws IOException {
        HistoryStore.Issue archived = issue(1, "", "3", "Amethyst", "The old mineral record.");
        HistoryStore.Issue anchor = issue(9, "", "3", "A new mineral", "A present example.");
        TurnStore store = new TurnStore(directory.toFile(), 2, TurnStore.MAX_BYTES);
        TurnMemory memory = new TurnMemory(store, List.of(archived));
        String question = "What about amethyst?";
        contains(pack(memory, question, FollowUpContext.Source.HISTORY, anchor, "", "", List.of()),
                "The old mineral record.");
        memory.accepted(2, "", "Citrine", "", "", List.of("phone"));
        memory.accepted(3, "", "Quartz", "", "", List.of("phone"));
        excludes(pack(memory, question, FollowUpContext.Source.HISTORY, anchor, "", "", List.of()),
                "The old mineral record.");
        memory.completed(3, Map.of("phone", new TurnStore.Lane("done", "Quartz can include amethyst.")));
        contains(pack(memory, question, FollowUpContext.Source.HISTORY, anchor, "", "", List.of()),
                "Quartz can include amethyst.");
        memory.clear();
        memory.completed(3, Map.of("phone", new TurnStore.Lane("done", "Late amethyst answer.")));
        check(store.list().isEmpty());
        String expected = FollowUpContext.pack(question, FollowUpContext.Source.HISTORY, anchor, "", List.of(),
                "", List.of());
        equal(expected, pack(memory, question, FollowUpContext.Source.HISTORY, anchor, "", "", List.of()));
        TurnMemory restarted = new TurnMemory(directory.toFile(), List.of(archived));
        equal(expected, pack(restarted, question, FollowUpContext.Source.HISTORY, anchor, "", "", List.of()));
    }

    private static String pack(TurnMemory memory, String question, FollowUpContext.Source source,
                               HistoryStore.Issue anchor, String pane, String notebook,
                               List<HistoryStore.Issue> recent) {
        return memory.pack(question, source, anchor, pane, recent, notebook, List.of());
    }

    private static HistoryStore.Issue issue(long id, String parent, String notebook, String question, String answer) {
        return new HistoryStore.Issue(Long.toString(id), id, question, "", "",
                List.of(new HistoryStore.Lane("phone", "", "", "", "Done · 1 s", answer, 1000)),
                false, "", notebook, parent);
    }

    private static String trailGuide(String symbol) {
        StringBuilder guide = new StringBuilder();
        for (int step = 1; step <= 240; step++) {
            guide.append("Trail marker ").append(step).append(' ').append(symbol).append('\n');
        }
        return guide.toString();
    }

    private static void contains(String packed, String example) {
        if (!packed.contains(example)) throw new AssertionError("Missing " + example);
    }

    private static void excludes(String packed, String example) {
        if (packed.contains(example)) throw new AssertionError("Unexpected " + example);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(expected + " != " + actual);
        }
    }
}
