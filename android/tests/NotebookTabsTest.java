package os.opos.launcher;

import java.util.List;
import java.util.Map;

public final class NotebookTabsTest {
    public static void main(String[] args) {
        equal(NotebookTabs.Tab.NOTES, NotebookTabs.restore(null));
        equal(NotebookTabs.Tab.NOTES, NotebookTabs.restore(""));
        equal(NotebookTabs.Tab.NOTES, NotebookTabs.restore("UNKNOWN"));
        for (NotebookTabs.Tab tab : NotebookTabs.Tab.values()) {
            equal(tab, NotebookTabs.restore(tab.name()));
        }

        equal("10", NotebookTabs.countText(10, true));
        equal("0", NotebookTabs.countText(0, true));
        equal("Not measured", NotebookTabs.countText(-1, true));
        equal("Not measured", NotebookTabs.countText(10, false));

        String boundary = "a".repeat(119) + "😀";
        List<NotebookChats.Entry> entries = List.of(
                new NotebookChats.Entry("3", 3000),
                new NotebookChats.Entry("2", 2000),
                new NotebookChats.Entry("1", 1000));
        Map<String, HistoryStore.Issue> issuesById = Map.of(
                "3", issue("3", " " + boundary + "more "),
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

        System.out.println("NotebookTabsTest: OK");
    }

    private static HistoryStore.Issue issue(String id, String question) {
        return new HistoryStore.Issue(id, 0, question, "", "", List.of());
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
