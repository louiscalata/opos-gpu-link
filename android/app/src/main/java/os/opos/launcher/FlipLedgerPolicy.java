package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** The active look's short cover page shows the most useful answer first. */
final class FlipLedgerPolicy {
    static final int PANEL_MIN_DP = CoverScreenPolicy.MIN_ACTION_ROW_DP;
    static final int COVER_BODY_LINES = 3;

    record CoverBudget(boolean askLabel, int bodyLines, int scoreboardRows, int stackDp) {}

    private FlipLedgerPolicy() {}

    static List<ScoreboardLedger.Row> coverRows(List<ScoreboardLedger.Row> rows, int budget) {
        List<ScoreboardLedger.Row> ranked = new ArrayList<>(rows);
        ranked.sort(Comparator.comparingInt(row -> priority(row.state)));
        return ranked.subList(0, Math.min(ranked.size(), Math.max(0, budget)));
    }

    static List<ScoreboardLedger.Row> coverScoreboardRows(List<ScoreboardLedger.Row> ranked) {
        if (ranked.isEmpty()) return Collections.emptyList();
        ScoreboardLedger.State state = ranked.get(0).state;
        if (state == ScoreboardLedger.State.FAILED || state == ScoreboardLedger.State.STOPPED) {
            return ranked.subList(0, 1);
        }
        return ranked.size() <= 1 ? Collections.emptyList() : ranked.subList(1, 2);
    }

    static String mastheadStatus(boolean offline, boolean running, String offlineText,
                                 String runningText, String readyText) {
        return offline ? offlineText : running ? runningText : readyText;
    }

    private static int priority(ScoreboardLedger.State state) {
        return switch (state) {
            case WORKING, WARMING, QUEUED -> 0;
            case PAUSED -> 1;
            case FAILED -> 2;
            case DONE -> 3;
            case STOPPED -> 4;
        };
    }

    static String coverBody(boolean offline, String offlineText, ScoreboardLedger.Row row,
                            String status, String answer) {
        if (row == null) return offline ? offlineText : status;
        if (row.state == ScoreboardLedger.State.DONE) {
            String words = String.format(Locale.US, row.words == 1
                    ? UiStrings.accessibilityWordFormat : UiStrings.accessibilityWordsFormat,
                    row.words);
            return words + " · " + row.elapsedText() + " · " + row.model
                    + "\n" + preview(answer, 6);
        }
        if (offline) return offlineText;
        return row.model + " · " + row.state.word();
    }

    static String preview(String answer, int words) {
        String plain = answer == null ? "" : answer.replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll("\\s+", " ").trim();
        if (plain.isEmpty()) return UiStrings.notMeasured;
        String[] parts = plain.split(" ");
        if (parts.length <= words) return plain;
        return String.join(" ", java.util.Arrays.copyOf(parts, words)) + "…";
    }
}
