package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookMemoryTest {
    public static void main(String[] args) {
        Map<String, String> values = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookMemory memory = new NotebookMemory(store);

        equal("", memory.read("1"));
        String markdown = "- **Name:** Sam\n- Prefers `metric` units\n> Asked about GPUs";
        memory.write("1", markdown);
        equal(markdown, new NotebookMemory(store).read("1"));
        equal("", memory.read("2"));

        AnswerMarkdownParser.Result parsed = AnswerMarkdownParser.parse(memory.read("1"));
        equal(2, parsed.lists.size());
        equal(1, parsed.quotes.size());
        check(hasMark(parsed, AnswerMarkdownParser.BOLD));
        check(hasMark(parsed, AnswerMarkdownParser.CODE));
        check(parsed.text.contains("Name:"));

        memory.write("1", "  \n ");
        check(!values.containsKey("notebook_memory_v1_1"));
        equal("", memory.read("1"));

        StringBuilder facts = new StringBuilder();
        for (int i = 0; i < 400; i++) facts.append("- fact ").append(i).append('\n');
        memory.write("3", facts.toString());
        String kept = memory.read("3");
        check(NotebookMemory.bytes(kept) <= NotebookMemory.MAX_BYTES);
        check(kept.endsWith("- fact 399"));
        check(!kept.contains("- fact 0\n"));
        check(kept.startsWith("- fact "));

        String wide = "é".repeat(3000);
        String cut = NotebookMemory.fit(wide, 11);
        equal("ééééé", cut);
        equal(10, NotebookMemory.bytes(cut));

        equal("", NotebookMemory.contextBlock(null));
        equal("", NotebookMemory.contextBlock(" \n"));
        equal("Notebook memory:\n- Prefers metric", NotebookMemory.contextBlock("- Prefers metric\n"));
        String block = NotebookMemory.contextBlock(facts.toString());
        check(NotebookMemory.bytes(block) <= NotebookMemory.MAX_BYTES);
        check(block.startsWith(NotebookMemory.HEADING));
        check(block.endsWith("- fact 399"));

        refused(() -> memory.read("inbox"));
        refused(() -> memory.write(null, "x"));
        System.out.println("NotebookMemoryTest: OK");
    }

    private static boolean hasMark(AnswerMarkdownParser.Result parsed, int kind) {
        for (AnswerMarkdownParser.Mark mark : parsed.marks) {
            if (mark.kind == kind) return true;
        }
        return false;
    }

    private static void refused(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("expected a refusal");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
