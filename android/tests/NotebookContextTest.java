package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookContextTest {
    public static void main(String[] args) {
        String question = "Where is the office?";
        String memoryMarkdown = "- The office is in Paris\n- The office is open";
        String original = "Notebook memory:\n" + memoryMarkdown + "\n\nQuestion:\n" + question;
        String corrected = "Notebook memory:\n- The office is in Lyon\n- The office is open"
                + "\n\nQuestion:\n" + question;
        equal(question, NotebookContext.forModel("  " + question + "\n", " \n ", null));
        equal("", NotebookContext.forModel(null, null, null));
        equal(original, NotebookContext.forModel(question, memoryMarkdown, null));

        Map<String, String> values = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookMemory memory = new NotebookMemory(store);
        NotebookCorrections corrections = new NotebookCorrections(store);
        memory.write("1", memoryMarkdown);
        corrections.record("1", "Paris", "Lyon", 1);
        equal(original, NotebookContext.forNotebook(memory, corrections, "1", question));
        corrections.record("1", "Paris", "Lyon", 2);
        corrections.record("1", "open", "closed", 3);
        equal(corrected, NotebookContext.forNotebook(memory, corrections, "1", question));
        equal(memoryMarkdown, memory.read("1"));
        equal(question, NotebookContext.forNotebook(memory, corrections, "2", question));
        equal(question, NotebookContext.forNotebook(memory, corrections, "invalid", "  " + question));
        equal("", NotebookContext.forNotebook(memory, corrections, null, null));

        String multiline = "Line1\r\nLine2";
        Map<String, String> contextual = AskPayload.fields(multiline, 1, "", memory, corrections, "1");
        equal(multiline, contextual.get("question"));
        equal("Notebook memory:\n- The office is in Lyon\n- The office is open"
                + "\n\nQuestion:\nLine1\nLine2", contextual.get("notebook_context"));
        Map<String, String> plain = AskPayload.fields(multiline, 1, "", memory, corrections, "2");
        equal(multiline, plain.get("question"));
        equal(false, plain.containsKey("notebook_context"));
        equal("Notebook memory:\nfirst\nsecond\n\nQuestion:\nLine1\nLine2\t🌿",
                NotebookContext.forModel("Line1\rLine\u00002\t🌿", "first\r\nsecond", null));

        String heading = "Notebook memory:\n";
        String separator = "\n\nQuestion:\n";
        int available = NotebookContext.MAX_BYTES - NotebookMemory.bytes(heading + separator);
        String wide = "é".repeat(3000);
        String boundaryQuestion = "q".repeat(available - 64);
        String context = NotebookContext.forModel(boundaryQuestion, wide, null);
        equal(heading + "é".repeat(32) + separator + boundaryQuestion, context);
        equal(NotebookContext.MAX_BYTES, NotebookMemory.bytes(context));

        String narrowQuestion = boundaryQuestion + "q";
        equal(narrowQuestion, NotebookContext.forModel(narrowQuestion, wide, null));
        equal(heading + "- newest" + separator + boundaryQuestion,
                NotebookContext.forModel(boundaryQuestion, "- oldest " + "x".repeat(64)
                        + "\n- newest", null));

        String hugeQuestion = "é".repeat(NotebookContext.MAX_BYTES);
        equal(hugeQuestion, NotebookContext.forModel(hugeQuestion, memoryMarkdown, null));
        System.out.println("NotebookContextTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
