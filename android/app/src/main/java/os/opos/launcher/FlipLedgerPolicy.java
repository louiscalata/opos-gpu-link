package os.opos.launcher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The active look's short cover page shows the most useful answer first. */
final class FlipLedgerPolicy {
    static final int PANEL_MIN_DP = CoverScreenPolicy.MIN_ACTION_ROW_DP;
    static final int COVER_BODY_LINES = 3;

    private FlipLedgerPolicy() {}

    static List<ScoreboardLedger.Row> coverRows(List<ScoreboardLedger.Row> rows, int budget) {
        List<ScoreboardLedger.Row> ranked = new ArrayList<>(rows);
        ranked.sort(Comparator.comparingInt(row -> priority(row.state)));
        return ranked.subList(0, Math.min(ranked.size(), Math.max(0, budget)));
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
        if (offline) return offlineText;
        if (row == null) return status.isEmpty() ? UiStrings.notMeasured : status;
        String body = row.model + " · " + row.state.word();
        return row.state == ScoreboardLedger.State.DONE
                ? body + "\n" + preview(answer, 6) : body;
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
