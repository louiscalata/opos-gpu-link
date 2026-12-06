package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookCleanupTest {
    public static void main(String[] args) {
        Map<String, String> values = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookStore notebooks = new NotebookStore(store);
        NotebookChats chats = new NotebookChats(store);
        NotebookMemory memory = new NotebookMemory(store);
        NotebookCorrections corrections = new NotebookCorrections(store);
        String id = NotebookMigration.DEFAULT_NOTEBOOK_ID;
        String title = NotebookMigration.DEFAULT_NOTEBOOK_TITLE;
        notebooks.upsert(new NotebookStore.Notebook(id, 1000, title));
        memory.write(id, "- Prefers metric");
        corrections.record(id, "Sam", "Jo", 1000);
        chats.add(id, "10", 1000);

        NotebookCleanup.clearOwnedRecords(null, null, null, id);
        NotebookCleanup.clearOwnedRecords(chats, memory, corrections, "");
        equal("- Prefers metric", memory.read(id));
        equal(1, corrections.list(id).size());
        equal(1, chats.chats(id).size());

        NotebookCleanup.clearOwnedRecords(chats, memory, corrections, id);
        notebooks.deleteNotebook(id);
        equal(List.of(), notebooks.notebooks());
        notebooks.upsert(new NotebookStore.Notebook(id, 2000, title));
        equal("", memory.read(id));
        equal(List.of(), corrections.list(id));
        equal(List.of(), chats.chats(id));
        equal("", chats.notebookOf("10"));
        System.out.println("NotebookCleanupTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
