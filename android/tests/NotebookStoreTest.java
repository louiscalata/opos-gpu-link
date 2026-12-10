package os.opos.launcher;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookStoreTest {
    public static void main(String[] args) {
        Map<String, String> values = new HashMap<>();
        HistoryStore.Store memory = new HistoryStore.Store() {
            public String get(String key) { return values.get(key); }
            public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookStore store = new NotebookStore(memory);
        equal(0, store.notebooks().size());
        equal(NotebookStore.TitleValidation.EMPTY, store.validateNotebookTitle("100", ""));
        equal(NotebookStore.TitleValidation.VALID, store.validateNotebookTitle("100", "é".repeat(128)));
        equal(NotebookStore.TitleValidation.TOO_LONG, store.validateNotebookTitle("100", "é".repeat(129)));

        store.upsert(new NotebookStore.Notebook("100", 100, "Inbox"));
        store.upsert(new NotebookStore.Notebook("200", 200, "GPUs"));
        store.upsert(new NotebookStore.Note("101", "100", 101, "first **note**",
                List.of(" gpu ", "gpu", "", "memory"), List.of("55", "55", "101")));
        store.upsert(new NotebookStore.Note("102", "100", 102, "second", List.of(), List.of()));
        store.upsert(new NotebookStore.Note("201", "200", 201, "other", List.of(), List.of()));

        NotebookStore reopened = new NotebookStore(memory);
        List<NotebookStore.Notebook> notebooks = reopened.notebooks();
        equal(2, notebooks.size());
        equal("200", notebooks.get(0).id);
        equal("Inbox", notebooks.get(1).title);
        equal(100L, notebooks.get(1).createdAtMs);
        List<NotebookStore.Note> inbox = reopened.notes("100");
        equal(2, inbox.size());
        equal("102", inbox.get(0).id);
        NotebookStore.Note first = inbox.get(1);
        equal("first **note**", first.text);
        equal("", first.title);
        equal("100", first.notebookId);
        equal(101L, first.createdAtMs);
        equal(List.of("gpu", "memory"), first.tags);
        equal(List.of("55"), first.linkIds);

        store.upsert(new NotebookStore.Note("102", "100", 102, "Cable setup",
                "second", List.of(), List.of()));
        NotebookStore.Note titled = reopened.notes("100").get(0);
        equal("Cable setup", titled.title);
        equal("second", titled.text);
        refused(() -> new NotebookStore.Note("1", "100", 1, "é".repeat(129),
                "Body", List.of(), List.of()));

        store.upsert(new NotebookStore.Notebook("300", 50, "Older"));
        store.upsert(new NotebookStore.Notebook("50", 300, "Newer"));
        equal(List.of("50", "200", "100", "300"), store.notebooks().stream()
                .map(notebook -> notebook.id).toList());
        store.upsert(new NotebookStore.Note("150", "100", 50, "older",
                List.of(), List.of()));
        store.upsert(new NotebookStore.Note("50", "100", 300, "newer",
                List.of(), List.of()));
        equal(List.of("50", "102", "101", "150"), store.notes("100").stream()
                .map(note -> note.id).toList());

        store.upsertNotes(List.of(new NotebookStore.Note("101", "100", 101, "edited",
                List.of(), List.of())));
        List<NotebookStore.Note> afterEdit = store.notes("100");
        equal(List.of("50", "102", "101", "150"), afterEdit.stream().map(note -> note.id).toList());
        equal("edited", afterEdit.get(2).text);

        refused(() -> store.upsert(new NotebookStore.Note("300", "999", 300, "x",
                List.of(), List.of())));
        refused(() -> new NotebookStore.Notebook("1", 1, "t".repeat(257)));
        refused(() -> new NotebookStore.Note("1", "100", 1,
                "x".repeat(NotebookStore.MAX_TEXT_BYTES + 1), List.of(), List.of()));
        refused(() -> new NotebookStore.Note("1", "100", 1, "x",
                List.of("t".repeat(65)), List.of()));
        refused(() -> new NotebookStore.Note("1", "100", 1, "x", List.of(), List.of("abc")));
        refused(() -> new NotebookStore.Notebook("abc", 1, "bad id"));
        List<String> tooManyTags = new ArrayList<>();
        for (int i = 0; i <= NotebookStore.MAX_TAGS; i++) tooManyTags.add("t" + i);
        refused(() -> new NotebookStore.Note("1", "100", 1, "x", tooManyTags, List.of()));

        List<String> tags = new ArrayList<>();
        for (int i = 0; i < NotebookStore.MAX_TAGS; i++) tags.add(("t" + i).repeat(32).substring(0, 64));
        List<String> links = new ArrayList<>();
        for (int i = 0; i < NotebookStore.MAX_LINKS; i++) links.add(Long.toString(Long.MAX_VALUE - i));
        store.upsert(new NotebookStore.Note("103", "100", 103,
                "é".repeat(NotebookStore.MAX_TEXT_BYTES / 2), tags, links));
        check(values.get("note_v1_103").length() <= NotebookStore.MAX_RECORD_BYTES);
        equal(NotebookStore.MAX_LINKS, store.notes("100").stream()
                .filter(note -> note.id.equals("103")).findFirst().orElseThrow().linkIds.size());
        store.queueDelete("103", 5000);
        NotebookStore restored = new NotebookStore(memory);
        equal("103", restored.pendingDelete(4000).note().id);
        restored.undoDelete();
        check(new NotebookStore(memory).pendingDelete(5000) == null);
        check(store.hasNoteId("103"));
        store.queueDelete("103", 6000);
        check(new NotebookStore(memory).pendingDelete(6000) == null);
        check(!store.hasNoteId("103"));
        check(store.notes("100").stream().noneMatch(note -> note.id.equals("103")));

        for (int i = 4; i < NotebookStore.MAX_NOTEBOOKS; i++) {
            store.upsert(new NotebookStore.Notebook(Integer.toString(1000 + i), i, "n" + i));
        }
        equal(NotebookStore.MAX_NOTEBOOKS, store.notebooks().size());
        equal(NotebookStore.TitleValidation.FULL, store.validateNotebookTitle("999999", "New"));
        equal(NotebookStore.TitleValidation.VALID, store.validateNotebookTitle("100", "Rename"));
        refused(() -> store.upsert(new NotebookStore.Notebook("9999", 1, "one too many")));
        store.upsert(new NotebookStore.Notebook("200", 200, "GPUs renamed"));
        equal(NotebookStore.MAX_NOTEBOOKS, store.notebooks().size());

        int notes = 5;
        for (int i = 0; notes < NotebookStore.MAX_NOTES; i++, notes++) {
            store.upsert(new NotebookStore.Note(Integer.toString(5000 + i), "200", i, "n",
                    List.of(), List.of()));
        }
        refused(() -> store.upsert(new NotebookStore.Note("9998", "200", 1, "full",
                List.of(), List.of())));
        store.upsert(new NotebookStore.Note("102", "100", 102, "still editable",
                List.of(), List.of()));
        equal("still editable", store.notes("100").stream()
                .filter(note -> note.id.equals("102")).findFirst().orElseThrow().text);

        String saved = values.get("note_v1_102");
        values.put("note_v1_102", "not base64 !");
        equal(3, store.notes("100").size());
        values.put("note_v1_102", Base64.getEncoder().encodeToString(new byte[] {0, 0, 0, 9}));
        equal(3, store.notes("100").size());
        values.put("note_v1_102", values.get("note_v1_101").substring(0, 12));
        equal(3, store.notes("100").size());
        values.put("note_v1_102", values.get("note_v1_101"));
        equal(3, store.notes("100").size());
        values.put("note_v1_102", saved);
        values.put("notebook_v1_100", values.get("notebook_v1_200"));
        check(store.notebooks().stream().noneMatch(notebook -> "100".equals(notebook.id)));
        store.upsert(new NotebookStore.Notebook("100", 100, "Inbox"));
        equal(4, store.notes("100").size());

        store.deleteNote("101");
        equal(3, store.notes("100").size());
        check(!values.containsKey("note_v1_101"));
        store.deleteNotebook("200");
        equal(0, store.notes("200").size());
        check(values.keySet().stream().noneMatch(key -> key.startsWith("note_v1_500")));
        check(!values.containsKey("notebook_v1_200"));
        equal(NotebookStore.MAX_NOTEBOOKS - 1, store.notebooks().size());
        equal(3, store.notes("100").size());
        store.upsert(new NotebookStore.Note("9998", "100", 1, "room again",
                List.of(), List.of()));
        equal(4, store.notes("100").size());
        Map<String, String> cleanupValues = new HashMap<>();
        HistoryStore.Store cleanupMemory = new HistoryStore.Store() {
            public String get(String key) { return cleanupValues.get(key); }
            public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) cleanupValues.remove(key);
                cleanupValues.putAll(writes);
            }
        };
        NotebookStore cleanup = new NotebookStore(cleanupMemory);
        cleanup.upsert(new NotebookStore.Notebook("1", 1, "Inbox"));
        cleanup.upsert(new NotebookStore.Note("2", "1", 2, "", List.of(), List.of()));
        cleanup.upsert(new NotebookStore.Note("3", "1", 3, " ", List.of(), List.of()));
        cleanup.deleteExactEmptyNotes();
        equal(List.of("3"), cleanup.notes("1").stream().map(note -> note.id).toList());

        Map<String, String> multiValues = new HashMap<>();
        Map<String, Integer> noteReads = new HashMap<>();
        HistoryStore.Store countingMemory = new HistoryStore.Store() {
            public String get(String key) {
                if (key.startsWith("note_v1_")) noteReads.merge(key, 1, Integer::sum);
                return multiValues.get(key);
            }
            public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) multiValues.remove(key);
                multiValues.putAll(writes);
            }
        };
        NotebookStore multi = new NotebookStore(countingMemory);
        multi.upsert(new NotebookStore.Notebook("1", 10, "Alpha"));
        multi.upsert(new NotebookStore.Notebook("2", 20, "Beta"));
        multi.upsert(new NotebookStore.Notebook("3", 30, "Gamma"));
        multi.upsert(new NotebookStore.Note("10", "1", 100, "a", List.of(), List.of()));
        multi.upsert(new NotebookStore.Note("20", "2", 300, "b", List.of(), List.of()));
        multi.upsert(new NotebookStore.Note("30", "3", 200, "c", List.of(), List.of()));
        noteReads.clear();
        List<NotebookStore.Note> visible = multi.visibleNotes("30");
        equal(List.of("20", "10"), visible.stream().map(note -> note.id).toList());
        equal(1, noteReads.getOrDefault("note_v1_10", 0));
        equal(1, noteReads.getOrDefault("note_v1_20", 0));
        equal(0, noteReads.getOrDefault("note_v1_30", 0));
        System.out.println("NotebookStoreTest: OK");
    }

    private static void refused(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("expected refusal");
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
