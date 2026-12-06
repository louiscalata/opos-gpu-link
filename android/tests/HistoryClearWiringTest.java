package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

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
        System.out.println("HistoryClearWiringTest: OK");
    }
}
