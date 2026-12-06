package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookChatMembershipTest {
    public static void main(String[] args) {
        Map<String, String> values = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookChats chats = new NotebookChats(store);
        HistoryStore history = new HistoryStore(store);

        NotebookChatMembership.record(null, "1", "10", 1000);
        for (String invalid : new String[]{null, "", "invalid"}) {
            NotebookChatMembership.record(chats, invalid, "10", 1000);
            NotebookChatMembership.record(chats, "1", invalid, 1000);
        }
        equal(Map.of(), values);

        history.upsert(new HistoryStore.Issue("10", 1000, "Saved question", "", "", List.of()));
        NotebookChatMembership.record(chats, "1", "10", 1000);
        NotebookChatMembership.record(chats, "1", "10", 2000);
        equal("1", chats.notebookOf("10"));

        List<NotebookChats.Entry> entries = chats.measuredChats("1");
        equal(1, entries.size());
        List<NotebookTabs.ChatRow> rows =
                NotebookTabs.chatRows(entries, NotebookTabs.chatHistory(history));
        equal(1, rows.size());
        equal("10", rows.get(0).chatId);
        equal("Saved question", rows.get(0).question);
        equal(1000L, rows.get(0).atMs);
        System.out.println("NotebookChatMembershipTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
