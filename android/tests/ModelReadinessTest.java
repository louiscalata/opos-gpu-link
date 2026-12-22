package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ModelReadinessTest {
    public static void main(String[] args) throws Exception {
        check(ModelReadiness.askReady(true, false, false, Boolean.FALSE, true, true));
        check(!ModelReadiness.askReady(true, false, true, Boolean.FALSE, false, true));
        check(!ModelReadiness.askReady(true, false, true, Boolean.TRUE, true, true));
        check(ModelReadiness.askReady(true, false, true, Boolean.TRUE, false, true));
        check(ModelReadiness.askReady(true, false, true, null, false, true));
        check(!ModelReadiness.askReady(true, true, true, Boolean.TRUE, false, true));
        check(!ModelReadiness.askReady(false, false, true, Boolean.TRUE, false, true));
        check(!ModelReadiness.askReady(true, false, true, Boolean.TRUE, false, false));
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int rows = source.indexOf("private void updateModelSelectionRows()");
        int date = source.indexOf("private String issueDate(", rows);
        int info = source.indexOf("private String infoModelReadiness(");
        int updateInfo = source.indexOf("private void updateInfoModelRows(", info);
        if (rows < 0 || date < 0 || info < 0 || updateInfo < 0) {
            throw new AssertionError("Missing model readiness");
        }
        String selection = source.substring(rows, date);
        String readiness = source.substring(info, updateInfo);
        if (!selection.contains("infoModelReadiness(pane, view)")
                || !readiness.contains("ModelReadiness.askReady(reachable, offline, PaneKeys.pc(pane),")) {
            throw new AssertionError("Model selection must use the info page cable and replug check");
        }
        int receiver = source.indexOf("private final BroadcastReceiver cableReceiver");
        int schedule = source.indexOf("schedule(0);", receiver);
        if (receiver < 0 || schedule < 0
                || !source.substring(receiver, schedule).contains("updateModelSelectionRows()")) {
            throw new AssertionError("A cable change must refresh model rows before the next snapshot");
        }
        System.out.println("ModelReadinessTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
