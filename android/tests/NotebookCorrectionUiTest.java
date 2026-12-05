package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class NotebookCorrectionUiTest {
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
        NotebookCorrections corrections = new NotebookCorrections(store);
        memory.write("1", "Call the computer Sam.");
        equal(true, NotebookCorrectionUi.enabled("", NotebookCorrectionUi.read(corrections, "1")));
        equal(false, NotebookCorrectionUi.enabled(null, List.of()));

        NotebookCorrectionUi.Draft draft = NotebookCorrectionUi.Draft.restore("1", " Sam ", " Jo ");
        equal(new NotebookCorrectionUi.Draft("1", " Sam ", " Jo "), draft);
        equal(null, NotebookCorrectionUi.Draft.restore("bad", "Sam", "Jo"));
        equal(null, NotebookCorrectionUi.Draft.restore("1", null, "Jo"));
        equal(NotebookCorrectionUi.SaveResult.MISSING_RIGHT,
                new NotebookCorrectionUi.Draft("1", "Sam", " \n ").save(memory, corrections, 1));
        equal(NotebookCorrectionUi.SaveResult.SAME_WORDING,
                new NotebookCorrectionUi.Draft("1", "Sam", "sam").save(memory, corrections, 1));
        equal(0, corrections.list("1").size());

        equal(NotebookCorrectionUi.SaveResult.SAVED, draft.save(memory, corrections, 2));
        equal("Call the computer Sam.", memory.read("1"));
        equal("Say \"Jo\", not \"Sam\" · 1 time", label(corrections.list("1").get(0), "time"));

        equal(NotebookCorrectionUi.SaveResult.SAVED,
                new NotebookCorrectionUi.Draft("1", "SAM", "jo").save(memory, corrections, 3));
        equal("Call the computer Jo.", memory.read("1"));
        equal("Say \"Jo\", not \"Sam\" · 2 times", label(corrections.list("1").get(0), "times"));

        equal(NotebookCorrectionUi.SaveResult.SAVED,
                new NotebookCorrectionUi.Draft("1", "", "Local").save(memory, corrections, 4));
        equal("Call the computer Jo.", memory.read("1"));
        List<NotebookCorrections.Entry> entries = corrections.list("1");
        equal("Say \"Local\" · 1 time", label(entries.get(0), "time"));
        equal(2, entries.get(1).count);
        equal(0, corrections.list("2").size());

        String key = "notebook_corrections_v1_1";
        values.put(key, "invalid!");
        equal(null, NotebookCorrectionUi.read(corrections, "1"));
        equal(false, NotebookCorrectionUi.enabled(memory.read("1"), NotebookCorrectionUi.read(corrections, "1")));
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, 5));
        equal("invalid!", values.get(key));
        equal("Call the computer Jo.", memory.read("1"));
        System.out.println("NotebookCorrectionUiTest: OK");
    }

    private static String label(NotebookCorrections.Entry entry, String times) {
        return NotebookCorrectionUi.rowLabel(entry, Locale.US,
                "Say \"%1$s\", not \"%3$s\" · %2$d " + times, "Say \"%1$s\" · %2$d " + times);
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
