package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

final class LedgerRetryWiringTest {
    public static void main(String[] args) throws Exception {
        Path launcher = Path.of("app/src/main/java/os/opos/launcher");
        String activity = Files.readString(launcher.resolve("MainActivity.java"));
        require(activity, "frontScoreboard.setRowRetryListener(pane -> retryLane(pane, false));");
        requireMethod(activity, "updateFrontPageScoreboard", "syncLedgerRetries();");
        requireMethod(activity, "updateLaneRetry", "syncLedgerRetries();");
        requireMethod(activity, "updateButtons", "syncLedgerRetries();");
        requireMethod(activity, "syncLedgerRetries", "button.getVisibility() == View.VISIBLE");
        requireMethod(activity, "syncLedgerRetries", "button.getText().toString()");
        requireMethod(activity, "syncLedgerRetries", "button.isEnabled()");
        String scoreboard = Files.readString(launcher.resolve("ScoreboardView.java"));
        require(scoreboard, "retry.setContentDescription(getContext().getString(R.string.lane_retry_description));");
        System.out.println("LedgerRetryWiringTest: OK");
    }

    private static void requireMethod(String source, String method, String expected) {
        int start = source.indexOf("private void " + method + "(");
        int end = source.indexOf("\n    }", start);
        require(source.substring(start, end), expected);
    }

    private static void require(String source, String expected) {
        if (!source.contains(expected)) throw new AssertionError("Missing " + expected);
    }
}
