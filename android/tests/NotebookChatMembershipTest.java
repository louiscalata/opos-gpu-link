package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookChatMembershipTest {
    public static void main(String[] args) throws Exception {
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
        String openNotesOwner = NotebookChatMembership.ownerAtSend(true, "1");
        String closedNotesOwner = NotebookChatMembership.ownerAtSend(false, "1");
        equal("1", openNotesOwner);
        equal("", closedNotesOwner);
        for (String invalid : new String[]{null, "", "invalid"}) {
            equal("", NotebookChatMembership.ownerAtSend(true, invalid));
        }

        NotebookStore notebooks = new NotebookStore(store);
        notebooks.upsert(new NotebookStore.Notebook("1", 1000, "First"));
        notebooks.upsert(new NotebookStore.Notebook("2", 1000, "Second"));
        equal(true, NotebookChatMembership.recordIfOwned(chats, notebooks, openNotesOwner, "11", 2000));
        equal("1", chats.notebookOf("11"));
        boolean notesOpen = false;
        String homeOwnerAtAdmission = NotebookChatMembership.ownerAtSend(notesOpen, "2");
        notesOpen = true;
        equal("2", NotebookChatMembership.ownerAtSend(notesOpen, "2"));
        equal(false, NotebookChatMembership.recordIfOwned(
                chats, notebooks, homeOwnerAtAdmission, "12", 3000));
        equal("", chats.notebookOf("12"));
        NotebookStore.Notebook home = HomeNotebook.ensure(notebooks, chats, null, null, "Home", 3000);
        String homeTarget = HomeNotebook.targetForAsk(false, "2", home);
        String homeOwner = NotebookChatMembership.ownerAtSend(homeTarget != null, homeTarget);
        equal("1000000", homeOwner);
        equal(true, NotebookChatMembership.recordIfOwned(chats, notebooks, homeOwner, "14", 3000));
        equal(homeOwner, chats.notebookOf("14"));

        String missingHome = HomeNotebook.targetForAsk(false, "2", null);
        String missingOwner = NotebookChatMembership.ownerAtSend(missingHome != null, missingHome);
        equal("", missingOwner);
        equal(false, NotebookChatMembership.recordIfOwned(chats, notebooks, missingOwner, "15", 3000));
        equal("", chats.notebookOf("15"));
        notebooks.deleteNotebook("1");
        equal(false, NotebookChatMembership.recordIfOwned(chats, notebooks, openNotesOwner, "13", 4000));
        equal("", chats.notebookOf("13"));
        // History files an answer under the notebook the ask used, not the one open in Notes.
        String source = Files.readString(Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        equal(true, source.contains("latestNotebookId = !notebookId.isEmpty() ? notebookId : ownSubmission"));
        equal(true, source.contains("? activeNotebookId : submitted.notebookId;"));
        System.out.println("NotebookChatMembershipTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
