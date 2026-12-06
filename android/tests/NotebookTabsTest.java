package os.opos.launcher;

import java.text.DateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class NotebookTabsTest {
    public static void main(String[] args) {
        equal(NotebookTabs.Tab.NOTES, NotebookTabs.restore(null));
        equal(NotebookTabs.Tab.NOTES, NotebookTabs.restore(""));
        equal(NotebookTabs.Tab.NOTES, NotebookTabs.restore("UNKNOWN"));
        for (NotebookTabs.Tab tab : NotebookTabs.Tab.values()) {
            equal(tab, NotebookTabs.restore(tab.name()));
        }

        for (NotebookTabs.Tab tab : NotebookTabs.Tab.values()) {
            equal(true, NotebookTabs.showNotes(false, false, tab));
            equal(true, NotebookTabs.showNotes(true, true, tab));
            equal(tab == NotebookTabs.Tab.NOTES, NotebookTabs.showNotes(true, false, tab));
        }

        String boundary = "a".repeat(119) + "😀";
        List<NotebookChats.Entry> entries = List.of(
                new NotebookChats.Entry("3", 3000),
                new NotebookChats.Entry("2", 2000),
                new NotebookChats.Entry("1", 1000));
        Map<String, HistoryStore.Issue> issuesById = Map.of(
                "3", issue("3", " " + boundary + "b "),
                "1", issue("1", " " + boundary + " "));

        List<NotebookTabs.ChatRow> rows = NotebookTabs.chatRows(entries, issuesById);
        equal(2, rows.size());
        equal("3", rows.get(0).chatId);
        equal(boundary + "…", rows.get(0).question);
        equal(3000L, rows.get(0).atMs);
        equal("1", rows.get(1).chatId);
        equal(boundary, rows.get(1).question);
        equal(1000L, rows.get(1).atMs);
        try {
            rows.clear();
            throw new AssertionError("chat rows must be unmodifiable");
        } catch (UnsupportedOperationException expected) {
        }
        equal(1, NotebookTabs.missingChats(entries, issuesById));
        equal(0, NotebookTabs.missingChats(List.of(), issuesById));

        equal(3, NotebookTabs.missingChats(entries, Map.of()));
        equal(List.of(), NotebookTabs.chatRows(null, issuesById));
        equal(List.of(), NotebookTabs.chatRows(entries, null));
        equal(0, NotebookTabs.missingChats(null, issuesById));
        equal(0, NotebookTabs.missingChats(entries, null));
        for (String blank : new String[]{null, "", " \t "}) {
            equal("", NotebookTabs.chatRows(entries, Map.of("3", issue("3", blank))).get(0).question);
        }
        List<NotebookChats.Entry> duplicate = List.of(entries.get(2), entries.get(2));
        equal(2, NotebookTabs.chatRows(duplicate, issuesById).size());
        equal(0, NotebookTabs.missingChats(duplicate, issuesById));

        chatNoteFields();
        guardedStores();
        restoredMemoryDraft();
        System.out.println("NotebookTabsTest: OK");
    }

    private static void chatNoteFields() {
        var missing = new NotebookTabs.ChatNoteFields("", "", "", "");
        equal(missing, NotebookTabs.chatNoteFields(null));
        equal(missing, NotebookTabs.chatNoteFields(issue("3", null)));

        HistoryStore.Lane unnamed = new HistoryStore.Lane("phone", " ", " ", "", "", null, 0);
        HistoryStore.Lane blank = new HistoryStore.Lane("phone", "Phone", "", "", "", " ", 0);
        equal(missing, NotebookTabs.chatNoteFields(new HistoryStore.Issue("3", -1, null, "", "",
                Arrays.asList(null, unnamed))));
        equal(new NotebookTabs.ChatNoteFields("Phone", "Question", "", ""),
                NotebookTabs.chatNoteFields(issue("3", " Question ").withLanes(List.of(blank))));
        equal(missing, NotebookTabs.chatNoteFields(issue("3", null).withLanes(nonLaneEntries())));

        HistoryStore.Lane answered = new HistoryStore.Lane("gpu", " ", " GPU ", "", "", " Answer ", 0);
        long askedAt = 1_800_000_000_000L;
        var issue = new HistoryStore.Issue("3", askedAt, "Question", "", "",
                Arrays.asList(null, blank, answered));
        String date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(askedAt));
        equal(new NotebookTabs.ChatNoteFields("GPU", "Question", "Answer", date),
                NotebookTabs.chatNoteFields(issue));
        HistoryStore.Lane labelled = new HistoryStore.Lane("phone", " Phone ", "Maker", "", "", "Text", 0);
        equal(new NotebookTabs.ChatNoteFields("Phone", "Question", "Text", date),
                NotebookTabs.chatNoteFields(issue.withLanes(List.of(labelled, answered))));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static List<HistoryStore.Lane> nonLaneEntries() {
        return (List) List.of("invalid lane");
    }

    private static void guardedStores() {
        Preferences preferences = new Preferences();
        NotebookChats chats = new NotebookChats(preferences);
        HistoryStore history = new HistoryStore(preferences);
        NotebookMemory memory = new NotebookMemory(preferences);
        NotebookStore notes = new NotebookStore(preferences);
        notes.upsert(new NotebookStore.Notebook("1", 0, "Notebook"));
        equal(List.of(), notes.measuredNotes("1"));
        equal(null, notes.measuredNotes("2"));
        NotebookStore.Note saved = new NotebookStore.Note("1", "1", 1,
                "Saved note", List.of(), List.of());
        notes.upsert(saved);
        preferences.data.put("note_index_v1", "broken\n1\n\n1\n2\n3");
        preferences.data.put("note_v1_2", "broken");
        preferences.data.put("note_v1_3", 3);
        equal(List.of("Saved note"), notes.measuredNotes("1").stream().map(note -> note.text).toList());
        NotebookStore.Note chat = NoteActions.saveChat("4", "1", "10", "", "",
                "😀".repeat(NotebookStore.MAX_TEXT_BYTES), "");
        notes.upsert(chat);
        equal(chat.text, notes.notes("1").get(0).text);
        equal(NotebookStore.MAX_TEXT_BYTES, NotebookMemory.bytes(chat.text));
        equal(List.of("4", "1"), notes.measuredNotes("1").stream().map(note -> note.id).toList());
        equal(List.of("4", "1"), notes.notes("1").stream().map(note -> note.id).toList());

        notes.upsert(new NotebookStore.Note("201", "1", 1, "Over limit", List.of(), List.of()));
        StringBuilder fullIndex = new StringBuilder("1\n");
        for (int id = 2; id <= NotebookStore.MAX_NOTES; id++) fullIndex.append(id).append('\n');
        preferences.data.put("note_index_v1", fullIndex.append("201").toString());
        equal(List.of("4", "1"), notes.measuredNotes("1").stream().map(note -> note.id).toList());
        preferences.data.put("note_index_v1", 3);
        equal(null, NotebookTabs.readOrUnknown(() -> notes.measuredNotes("1")));
        equal(List.of(), NotebookTabs.readOrUnknown(() -> chats.measuredChats("1")));
        equal(Map.of(), NotebookTabs.chatHistory(history));
        equal("", NotebookTabs.readOrUnknown(() -> memory.read("1")));

        preferences.data.put("notebook_chats_v1_1", 3);
        equal(null, NotebookTabs.readOrUnknown(() -> chats.measuredChats("1")));
        preferences.data.put("notebook_chats_v1_1", "2:100\n2:300");
        equal(null, NotebookTabs.readOrUnknown(() -> chats.measuredChats("1")));
        equal(List.of(), chats.chats("1"));
        preferences.data.put("notebook_chats_v1_1", "2:100\n3:300");
        equal(List.of("3", "2"), chats.measuredChats("1").stream().map(row -> row.chatId).toList());

        preferences.data.put("history_index_v1", 3);
        equal(null, NotebookTabs.chatHistory(history));
        preferences.data.put("history_index_v1", "broken");
        equal(null, NotebookTabs.chatHistory(history));
        preferences.data.put("history_index_v1", "3");
        equal(Map.of(), NotebookTabs.chatHistory(history));
        preferences.data.put("history_issue_v1_3", 3);
        equal(null, NotebookTabs.chatHistory(history));
        preferences.data.put("history_issue_v1_3", "broken");
        equal(null, NotebookTabs.chatHistory(history));
        equal(List.of(), history.list());
        preferences.data.remove("history_issue_v1_3");
        history.upsert(issue("3", "Saved question"));
        equal("Saved question", NotebookTabs.chatHistory(history).get("3").question);
        equal(1, NotebookTabs.missingChats(chats.measuredChats("1"), NotebookTabs.chatHistory(history)));

        preferences.data.put("notebook_memory_v1_1", false);
        equal(null, NotebookTabs.readOrUnknown(() -> memory.read("1")));
        equal(false, new NotebookTabs.MemoryDraft("1", "Replacement").save(memory));
        equal(false, preferences.data.get("notebook_memory_v1_1"));
    }

    private static void restoredMemoryDraft() {
        NotebookMemory memory = new NotebookMemory(new Preferences());
        memory.write("1", "Original");
        memory.write("2", "Other notebook");
        NotebookTabs.MemoryDraft open = new NotebookTabs.MemoryDraft("1", "Unsaved draft\n");
        NotebookTabs.MemoryDraft restored = NotebookTabs.MemoryDraft.restore(
                open.notebookId(), open.markdown());
        equal(open, restored);
        equal("Original", memory.read("1"));
        equal(true, restored.save(memory));
        equal("Unsaved draft", memory.read("1"));
        equal("Other notebook", memory.read("2"));
        equal(null, NotebookTabs.MemoryDraft.restore(null, "orphaned"));
        equal(null, NotebookTabs.MemoryDraft.restore("bad-id", "orphaned"));
        equal(null, NotebookTabs.MemoryDraft.restore("1", null));
        equal("", NotebookTabs.MemoryDraft.restore("1", "").markdown());
    }

    private static final class Preferences implements HistoryStore.Store {
        final Map<String, Object> data = new HashMap<>();

        @Override public String get(String key) {
            return (String) data.get(key);
        }

        @Override public void update(Map<String, String> values, List<String> removals) {
            for (String key : removals) data.remove(key);
            data.putAll(values);
        }
    }

    private static HistoryStore.Issue issue(String id, String question) {
        return new HistoryStore.Issue(id, 0, question, "", "", List.of());
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
