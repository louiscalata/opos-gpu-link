package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

final class InfoModelReadinessWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String status = between(source, "private void renderStatus()", "private void setupDeviceBand()");
        require(status, "updateInfoModelRows(infoDialog);");
        String cable = between(source, "void onReceive(Context context, Intent intent)", "schedule(0);");
        require(cable, "renderStatus();");
        String snapshot = between(source, "flipCoverUpdateGate.applySnapshot(", "this::updateButtons");
        require(snapshot, "renderStatus();");

        String info = between(source, "private void populateInfo(", "private void applyReaderPreference(");
        require(info, "modelReadiness.add(infoModelReadiness(pane, model));");
        require(info, "infoModelReadiness(pane, paneOf(snapshot, pane))");
        require(info, "setIfChanged(value, readiness);");
        require(info, "row.setContentDescription(");
        require(info, "!Boolean.FALSE.equals(cableConnected) && !awaitingReplugSnapshot");
        System.out.println("InfoModelReadinessWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Missing source for " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String expected) {
        if (!source.contains(expected)) throw new AssertionError("Missing " + expected);
    }
}
