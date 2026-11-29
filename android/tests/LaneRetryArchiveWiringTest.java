package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** A lane Retry keeps the issue ID, so it must reopen the archive or history keeps the old lane. */
public final class LaneRetryArchiveWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String bind = between(source, "private void bindRetriedLane(", "private void stopAnswers()");
        requireBetween(bind, "latestRequestIds.put(pane, fresh.optString(\"id\"));",
                "saveLatestRequest();");
        String reconcile = between(source, "private void reconcileLatestRequest(",
                "private void restoreLatestIds()");
        requireBetween(reconcile, "laneHealth.markRetried(pane);", "expected = id;");
        System.out.println("LaneRetryArchiveWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        if (from < 0) throw new AssertionError("Missing " + start);
        int to = source.indexOf(end, from + start.length());
        if (to < 0) throw new AssertionError("Missing " + end + " after " + start);
        return source.substring(from, to);
    }

    private static void requireBetween(String text, String start, String end) {
        String block = between(text, start, end);
        if (block.lines().noneMatch(line -> line.trim().equals("archivedIssueId = \"\";"))) {
            throw new AssertionError("Missing archive reset between " + start + " and " + end);
        }
    }
}
