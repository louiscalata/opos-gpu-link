package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** A lane Retry keeps the issue ID, so it must reopen the archive or history keeps the old lane. */
public final class LaneRetryArchiveWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String bind = between(source, "private void bindRetriedLane(", "private void stopAnswers()");
        requireAfter(bind, "latestRequestIds.put(pane, fresh.optString(\"id\"));",
                "archivedIssueId = \"\";");
        String reconcile = between(source, "private void reconcileLatestRequest(",
                "private void restoreLatestIds()");
        requireAfter(reconcile, "laneRetryRebind.remove(pane);", "archivedIssueId = \"\";");
        System.out.println("LaneRetryArchiveWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void requireAfter(String text, String anchor, String phrase) {
        int at = text.indexOf(anchor);
        if (at < 0 || text.indexOf(phrase, at) < 0) {
            throw new AssertionError("Missing " + phrase + " after " + anchor);
        }
    }
}
