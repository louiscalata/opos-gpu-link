package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class HistoryClearWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf(".setPositiveButton(R.string.history_clear_action,");
        int end = source.indexOf("})));", start);
        if (start < 0 || end < 0) throw new AssertionError("Missing clear history handler");

        String handler = source.substring(start, end);
        int clear = handler.indexOf("historyStore.clear(");
        if (clear < 0 || handler.indexOf("fillHistoryRows();") <= clear
                || handler.indexOf("fillFoldHistory();") <= clear) {
            throw new AssertionError("Clear history must refresh both lists after clearing the store");
        }
        int fold = source.indexOf("private void fillFoldHistory()");
        int rows = source.indexOf("private void fillHistoryRows()", fold);
        if (fold < 0 || rows < 0) throw new AssertionError("Missing the fold history list");
        String foldBody = source.substring(fold, rows);
        if (!foldBody.contains("NotebookTabs.readOrUnknown(historyStore::list)")) {
            throw new AssertionError("The fold list must use the same unreadable-store guard as the history dialog");
        }
        HistoryStore history = new HistoryStore(new HistoryStore.Store() {
            @Override public String get(String key) {
                if ("history_index_v1".equals(key)) throw new ClassCastException("history_index_v1");
                return null;
            }
            @Override public void update(Map<String, String> values, List<String> removals) {}
        });
        try {
            history.list();
            throw new AssertionError("a non-text history index must throw");
        } catch (ClassCastException expected) {
            if (!"history_index_v1".equals(expected.getMessage())) throw expected;
        }
        if (NotebookTabs.readOrUnknown(history::list) != null) {
            throw new AssertionError("the guard must turn that read into the unreadable result");
        }
        System.out.println("HistoryClearWiringTest: OK");
    }
}
