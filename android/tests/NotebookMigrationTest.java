package os.opos.launcher;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookMigrationTest {
    public static void main(String[] args) {
        migrate("", "");
        migrate("Long ".repeat(3000), "Long ".repeat(3000));
        migrate("A note with facts.", "A note with facts.");
        createsMissingDefaultNotebook();
        preservesGlobalNoteIds();
        oversizedLegacyRemains();
        retriesAfterPartialWrite();
        System.out.println("NotebookMigrationTest: OK");
    }

    private static void migrate(String legacy, String expected) {
        Map<String, String> values = new HashMap<>();
        values.put(NotebookMigration.LEGACY_KEY, legacy);
        HistoryStore.Store prefs = store(values);
        NotebookStore notebooks = new NotebookStore(prefs);
        check(NotebookMigration.migrate(prefs, notebooks, 10));
        equal(expected.isEmpty() ? 0 : 1, notebooks.notes("1").size());
        if (!expected.isEmpty()) equal(expected, notebooks.notes("1").get(0).text);
        check(!values.containsKey(NotebookMigration.LEGACY_KEY));
        check(NotebookMigration.migrate(prefs, notebooks, 20));
        equal(expected.isEmpty() ? 0 : 1, notebooks.notes("1").size());
    }


    private static void retriesAfterPartialWrite() {
        Map<String, String> values = new HashMap<>();
        values.put(NotebookMigration.LEGACY_KEY, "kept text");
        final boolean[] failNote = {true};
        HistoryStore.Store prefs = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                if (failNote[0] && writes.containsKey("note_v1_1")) {
                    failNote[0] = false;
                    return;
                }
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookStore notebooks = new NotebookStore(prefs);
        check(!NotebookMigration.migrate(prefs, notebooks, 10));
        equal("kept text", values.get(NotebookMigration.LEGACY_KEY));
        check(NotebookMigration.migrate(prefs, notebooks, 20));
        equal("kept text", notebooks.notes("1").get(0).text);
    }

    private static void createsMissingDefaultNotebook() {
        Map<String, String> values = new HashMap<>();
        values.put(NotebookMigration.LEGACY_KEY, "Legacy text");
        HistoryStore.Store prefs = store(values);
        NotebookStore notebooks = new NotebookStore(prefs);
        notebooks.upsert(new NotebookStore.Notebook("2", 1, "Existing notebook"));
        check(NotebookMigration.migrate(prefs, notebooks, 10));
        equal(2, notebooks.notebooks().size());
        equal("Legacy text", notebooks.notes("1").get(0).text);
    }

    private static void preservesGlobalNoteIds() {
        Map<String, String> values = new HashMap<>();
        values.put(NotebookMigration.LEGACY_KEY, "Legacy text");
        HistoryStore.Store prefs = store(values);
        NotebookStore notebooks = new NotebookStore(prefs);
        notebooks.upsert(new NotebookStore.Notebook("1", 1, "Notebook"));
        notebooks.upsert(new NotebookStore.Notebook("2", 2, "Other notebook"));
        notebooks.upsert(new NotebookStore.Note("1", "2", 3, "Existing text",
                Collections.emptyList(), Collections.emptyList()));
        check(NotebookMigration.migrate(prefs, notebooks, 10));
        equal("Existing text", notebooks.notes("2").get(0).text);
        equal("Legacy text", notebooks.notes("1").get(0).text);
    }

    private static void oversizedLegacyRemains() {
        Map<String, String> values = new HashMap<>();
        String legacy = "x".repeat(NotebookStore.MAX_TEXT_BYTES + 1);
        values.put(NotebookMigration.LEGACY_KEY, legacy);
        HistoryStore.Store prefs = store(values);
        check(!NotebookMigration.migrate(prefs, new NotebookStore(prefs), 10));
        equal(legacy, values.get(NotebookMigration.LEGACY_KEY));
        check(!values.containsKey("notebook_legacy_migrated_v1"));
    }

    private static HistoryStore.Store store(Map<String, String> values) {
        return new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
