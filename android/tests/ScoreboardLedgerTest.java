package os.opos.launcher;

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

        ScoreboardLedger.DisplayRows cover = ScoreboardLedger.display(rows, true, 1.5f);
        equal(rows, cover.rows);
        equal("0.6s", cover.rows.get(0).elapsedText());
        equal("—", cover.rows.get(5).elapsedText());
        equal("", cover.footer);
        equal(ScoreboardLedger.RowLayout.INLINE,
                ScoreboardLedger.rowLayout(cover, 220, 120, 30, 30, 8));
        equal(ScoreboardLedger.RowLayout.TIME_ONLY,
                ScoreboardLedger.rowLayout(cover, 150, 120, 30, 30, 8));

        ScoreboardLedger.DisplayRows inner = ScoreboardLedger.display(rows, false, 1f);
        ScoreboardLedger.DisplayRows large = ScoreboardLedger.display(rows, false, 1.5f);
        equal(ScoreboardLedger.RowLayout.STACKED,
                ScoreboardLedger.rowLayout(large, 300, 120, 30, 30, 8));
        equal(ScoreboardLedger.RowLayout.STACKED,
                ScoreboardLedger.rowLayout(inner, 150, 120, 30, 30, 8));
        List<String> expectedTargets = Arrays.asList("gpu", "m2", "phone", "m1", "m3", "g1");
        equal(expectedTargets.size(), inner.rows.size());
        equal(expectedTargets.size(), large.rows.size());
        for (int i = 0; i < expectedTargets.size(); i++) {
            equal(expectedTargets.get(i), inner.jumpTarget(i));
            equal(expectedTargets.get(i), large.jumpTarget(i));
        }
        equal("AceInstruct 1.5B, phone, working, 247 words",
                rows.get(2).accessibilityLabel);
        equal(6, ScoreboardLedger.rows(lanes).size());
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
