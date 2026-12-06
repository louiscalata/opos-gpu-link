package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

final class HistoryArchiveWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("private void archiveCompletedQuestion()");
        int end = source.indexOf("private void renderStatus()", start);
        if (start < 0 || end < 0) throw new AssertionError("Missing the question archive method");

        String archive = source.substring(start, end);
        int save = archive.indexOf("historyStore.upsert(");
        int refresh = archive.indexOf("fillHistoryRows();");
        int saveFailure = archive.indexOf("} catch (IllegalArgumentException failure)");
        if (save < 0 || refresh <= save || saveFailure <= refresh) {
            throw new AssertionError("The History page must refresh after a successful archive save");
        }
        System.out.println("HistoryArchiveWiringTest: OK");
    }
}
