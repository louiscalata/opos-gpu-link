package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookChatsTest {
    public static void main(String[] args) {
        membership();
        capacity();
        invalidData();
        timeline();
        System.out.println("NotebookChatsTest: OK");
    }

    private static void membership() {
        MemoryStore store = new MemoryStore();
        NotebookChats chats = new NotebookChats(store);
        chats.add("1", "1234567890123456789", 1000);
        chats.add("1", "20", 999);

        NotebookChats fresh = new NotebookChats(store);
        equal("1", fresh.notebookOf("1234567890123456789"));
        List<NotebookChats.Entry> entries = fresh.chats("1");
        equal(2, entries.size());
        equal("1234567890123456789", entries.get(0).chatId);
        equal(1000L, entries.get(0).atMs);
        equal("20", entries.get(1).chatId);
        refused(UnsupportedOperationException.class, entries::clear);

        int beforeMove = store.updates;
        fresh.add("2", "1234567890123456789", 1001);
        equal(beforeMove + 1, store.updates);
        equal("20", fresh.chats("1").get(0).chatId);
        equal(1, fresh.chats("1").size());
        equal("2", fresh.notebookOf("1234567890123456789"));
        fresh.add("2", "1234567890123456789", 1002);
        equal(1, fresh.chats("2").size());
        equal("1234567890123456789", fresh.chats("2").get(0).chatId);
        equal(1001L, fresh.chats("2").get(0).atMs);

        fresh.remove("1234567890123456789");
        equal(0, fresh.chats("2").size());
        equal("", fresh.notebookOf("1234567890123456789"));

        fresh.add("1", "21", 1003);
        fresh.removeNotebook("1");
        equal(0, fresh.chats("1").size());
        equal("", fresh.notebookOf("20"));
        equal("", fresh.notebookOf("21"));
    }

    private static void capacity() {
        MemoryStore store = new MemoryStore();
        NotebookChats chats = new NotebookChats(store);
        for (int i = 0; i < 200; i++) chats.add("3", String.valueOf(i), 1000 + i);
        int beforeEviction = store.updates;
        chats.add("3", "200", 1200);
        equal(beforeEviction + 1, store.updates);
        List<NotebookChats.Entry> entries = chats.chats("3");
        equal(200, entries.size());
        equal("200", entries.get(0).chatId);
        equal("1", entries.get(199).chatId);
        equal("", chats.notebookOf("0"));
        equal("3", chats.notebookOf("200"));

        chats.add("4", "201", 2000);
        int beforeMove = store.updates;
        chats.add("3", "201", 999);
        equal(beforeMove + 1, store.updates);
        equal(200, chats.chats("3").size());
        equal(0, chats.chats("4").size());
        equal("", chats.notebookOf("201"));
    }

    private static void invalidData() {
        MemoryStore store = new MemoryStore();
        NotebookChats chats = new NotebookChats(store);
        for (String corrupt : List.of("corrupt", "x:1", "1:2\n2:broken", "1:9223372036854775808",
                "1:2\n1:3")) {
            store.values.put("notebook_chats_v1_4", corrupt);
            equal(0, chats.chats("4").size());
        }
        store.values.put("chat_notebook_v1_1", "broken");
        equal("", chats.notebookOf("1"));
        chats.add("4", "1", -1);
        equal(-1L, chats.chats("4").get(0).atMs);
        store.values.put("notebook_chats_v1_4", "corrupt");
        chats.remove("1");
        equal("", chats.notebookOf("1"));

        for (String invalid : new String[] {null, "", "invalid", "-1", "12345678901234567890"}) {
            refused(IllegalArgumentException.class, () -> chats.add(invalid, "1", 1000));
            refused(IllegalArgumentException.class, () -> chats.add("1", invalid, 1000));
            refused(IllegalArgumentException.class, () -> chats.remove(invalid));
            refused(IllegalArgumentException.class, () -> chats.removeNotebook(invalid));
            refused(IllegalArgumentException.class, () -> chats.notebookOf(invalid));
            refused(IllegalArgumentException.class, () -> chats.chats(invalid));
        }
    }

    private static void timeline() {
        List<NotebookStore.Note> notes = List.of(
                new NotebookStore.Note("11", "1", 1000, "First", List.of(), List.of()),
                new NotebookStore.Note("12", "1", 1001, "Second", List.of(), List.of()));
        List<NotebookChats.Entry> chats = List.of(
                new NotebookChats.Entry("21", 1000), new NotebookChats.Entry("22", 1001));
        List<NotebookTimeline.Item> items = NotebookChats.timeline(notes, chats);
        equal(4, items.size());
        item(items.get(0), NotebookTimeline.Kind.NOTE, "12", 1001);
        item(items.get(1), NotebookTimeline.Kind.CHAT, "22", 1001);
        item(items.get(2), NotebookTimeline.Kind.NOTE, "11", 1000);
        item(items.get(3), NotebookTimeline.Kind.CHAT, "21", 1000);
    }

    private static void item(NotebookTimeline.Item item, NotebookTimeline.Kind kind, String id,
                             long atMs) {
        equal(kind, item.kind);
        equal(id, item.id);
        equal(atMs, item.atMs);
    }

    private static final class MemoryStore implements HistoryStore.Store {
        final Map<String, String> values = new HashMap<>();
        int updates;

        @Override public String get(String key) { return values.get(key); }

        @Override public void update(Map<String, String> writes, List<String> removals) {
            updates++;
            for (String key : removals) values.remove(key);
            values.putAll(writes);
        }
    }

    private static void refused(Class<? extends RuntimeException> type, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            if (type.isInstance(expected)) return;
            throw expected;
        }
        throw new AssertionError("expected " + type.getSimpleName());
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
