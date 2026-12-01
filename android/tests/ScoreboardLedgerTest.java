package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ScoreboardLedgerTest {
    public static void main(String[] args) {
        List<NewspaperSummary.Lane> lanes = Arrays.asList(
                lane("Granite 4.1 3B", "Queued", null, 0, "m1"),
                lane("AceInstruct 1.5B", "Working", null, 247, "phone"),
                lane("Nemotron 3.5 Bolt", "Done", 600L, 20, "gpu"),
                lane("Qwen", "Done", 1200L, 40, "m2"),
                lane("Stopped model", "Stopped", 3000L, 9, "m3"),
                lane("Failed model", "Failed: error", null, 0, "g1"),
                new NewspaperSummary.Lane("Excluded", "words", "Done", 10L,
                        10L, false, 1, false, null, false, "gpu"));
        List<ScoreboardLedger.Row> rows = ScoreboardLedger.rows(lanes);
        equal(6, rows.size());
        equal("Nemotron 3.5 Bolt", rows.get(0).model);
        equal("Qwen", rows.get(1).model);
        equal(ScoreboardLedger.State.WORKING, rows.get(2).state);
        equal(ScoreboardLedger.State.QUEUED, rows.get(3).state);
        equal(ScoreboardLedger.State.STOPPED, rows.get(4).state);
        equal(ScoreboardLedger.State.FAILED, rows.get(5).state);
        equal("MacBook", rows.get(0).where);
        equal("phone", rows.get(2).where);
        equal("Nemotron 3.5 Bolt, MacBook, done, 0.6 seconds, 20 words",
                rows.get(0).accessibilityLabel);
        equal("Fastest Nemotron 3.5 Bolt 0.6s · Longest AceInstruct 1.5B 247w",
                ScoreboardLedger.footer(rows));
        check(ScoreboardLedger.phoneLaneQueued(rows));
        check(!ScoreboardLedger.phoneLaneQueued(ScoreboardLedger.rows(Arrays.asList(
                lane("Phone", "Done", 10L, 2, "phone"),
                lane("MacBook", "Queued", null, 0, "gpu")))));

        ScoreboardLedger.DisplayRows cover = ScoreboardLedger.display(rows, true, 1f, false);
        equal(3, cover.rows.size());
        equal(3, cover.hiddenCount);
        equal("All 6", cover.allLabel());
        check(cover.showWords);
        ScoreboardLedger.DisplayRows expanded = ScoreboardLedger.display(rows, true, 1f, true);
        equal(6, expanded.rows.size());
        equal(0, expanded.hiddenCount);
        ScoreboardLedger.DisplayRows large = ScoreboardLedger.display(rows, false, 1.5f, false);
        equal(6, large.rows.size());
        equal(ScoreboardLedger.RowLayout.STACKED,
                ScoreboardLedger.rowLayout(large, 300, 120, 30, 30, 8));
        equal(ScoreboardLedger.RowLayout.STACKED,
                ScoreboardLedger.rowLayout(ScoreboardLedger.display(rows, false, 1f, false),
                        150, 120, 30, 30, 8));
        ScoreboardLedger.DisplayRows largeCover = ScoreboardLedger.display(rows, true, 1.5f, false);
        equal(3, largeCover.rows.size());
        equal("All 6", largeCover.allLabel());
        check(largeCover.showWords);
        ScoreboardLedger.DisplayRows fitted = ScoreboardLedger.display(rows, true, 1.5f,
                false, 2);
        equal(2, fitted.rows.size());
        ScoreboardLedger.DisplayRows coverLedger = ScoreboardLedger.cover(rows, 0.8f);
        equal(rows, coverLedger.rows);
        equal("0.6s", coverLedger.rows.get(0).elapsedText());
        equal("—", coverLedger.rows.get(5).elapsedText());
        equal(0, coverLedger.hiddenCount);
        equal(ScoreboardLedger.State.DONE, coverLedger.rows.get(0).state);
        check(coverLedger.showWords);
        equal("", coverLedger.footer);
        equal(ScoreboardLedger.RowLayout.INLINE,
                ScoreboardLedger.rowLayout(coverLedger, 220, 120, 30, 30, 8));
        equal(ScoreboardLedger.RowLayout.TIME_ONLY,
                ScoreboardLedger.rowLayout(ScoreboardLedger.cover(rows, 1.5f),
                        150, 120, 30, 30, 8));
        equal("All 6", fitted.allLabel());
        ScoreboardLedger.DisplayRows threeRows = ScoreboardLedger.display(rows, true, 1f,
                false, 3);
        equal(3, threeRows.rows.size());
        equal("All 6", threeRows.allLabel());
        equal("AceInstruct 1.5B, phone, working, 247 words",
                rows.get(2).accessibilityLabel);
        equal(6, ScoreboardLedger.rows(lanes).size());
        equal("All 6", ScoreboardLedger.display(rows, true, 1f, false).allLabel());
    }

    private static NewspaperSummary.Lane lane(String model, String state, Long elapsed,
                                               int words, String pane) {
        return new NewspaperSummary.Lane(model, "answer", state, elapsed, elapsed,
                true, words, "Working".equals(state) || "Queued".equals(state), null,
                false, pane);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError("Expected true");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but got " + actual);
        }
    }
}
