package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ReconnectProjectionWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String status = between(source, "private void renderStatus()", "private void renderDeviceBand(");
        String band = between(source, "private void renderDeviceBand(boolean linkConnected,",
                "private void styleDeviceBand()");
        String connection = between(source, "private Connection pcConnection(", "private String infoPairingStatus(");
        int checking = band.indexOf("awaitingReplugSnapshot\n"
                + "                ? DeviceLayoutPolicy.snapshotState(cableConnected, false, false, false, false)");
        if (checking < 0 || band.indexOf(": suppliedProjection == null", checking) < 0
                || band.indexOf("hasVisibleStreamingPcAnswer()", checking) < 0) {
            throw new AssertionError("Replug must put both Fold band projections into the waiting state");
        }
        if (!connection.contains("if (awaitingReplugSnapshot || !reachable || gpu == null) return Connection.UNKNOWN;")
                || !connection.contains("default: return getString(R.string.info_unknown)")
                || !status.contains("setInfoPcStatus(infoDialog, Connection.UNKNOWN)")
                || !status.contains("updateInfoPcRows(infoDialog, gpu, connection)")) {
            throw new AssertionError("Info must show checking while the replug snapshot is pending");
        }
        System.out.println("ReconnectProjectionWiringTest: OK");
    }

    private static String between(String source, String first, String next) {
        int start = source.indexOf(first);
        int end = source.indexOf(next, start + 1);
        if (start < 0 || end < 0) throw new AssertionError("Missing connection projection " + first);
        return source.substring(start, end);
    }
}
