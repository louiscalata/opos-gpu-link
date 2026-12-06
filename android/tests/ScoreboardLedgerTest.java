package os.opos.launcher;

import java.util.Arrays;
import java.util.List;

public final class ScoreboardLedgerTest {
    public static void main(String[] args) {
        DesignTokens.active = null;
        ComputerWords.set(ComputerWords.COMPUTER);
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
        check(ScoreboardLedger.phoneLaneQueued(rows));
        check(!ScoreboardLedger.phoneLaneQueued(ScoreboardLedger.rows(Arrays.asList(
                lane("Phone", "Done", 10L, 2, "phone"),
                lane("MacBook", "Queued", null, 0, "gpu")))));

        ScoreboardLedger.DisplayRows cover = ScoreboardLedger.display(rows, true);
        equal(rows, cover.rows);
        equal("0.6 s", cover.rows.get(0).elapsedText());
        equal("—", cover.rows.get(5).elapsedText());
        equal("—", cover.rows.get(5).answerElapsedText("Not measured"));
        check(cover.fastest == null && cover.longest == null);
        ScoreboardLedger.DisplayRows inner = ScoreboardLedger.display(rows, false);
        equal("Nemotron 3.5 Bolt", inner.fastest.model);
        equal("Qwen", inner.longest.model);
        ScoreboardLedger.DisplayRows pending = ScoreboardLedger.display(
                Arrays.asList(rows.get(2), rows.get(3)), false);
        check(pending.fastest == null && pending.longest == null);
        ScoreboardLedger.DisplayRows single = ScoreboardLedger.display(
                Arrays.asList(rows.get(0), rows.get(4)), false);
        check(single.fastest == null && single.longest == null);
        ScoreboardLedger.DisplayRows timed = ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("First", "Done", 20L, 4, "gpu"),
                lane("Empty", "Done", 30L, 0, "phone"))), false);
        equal("First", timed.fastest.model);
        check(timed.longest == null);
        ScoreboardLedger.DisplayRows counted = ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("First", "Done", 20L, 4, "gpu"),
                lane("Untimed", "Done", null, 2, "phone"))), false);
        check(counted.fastest == null);
        equal("First", counted.longest.model);
        ScoreboardLedger.DisplayRows both = ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("First", "Done", 20L, 4, "gpu"),
                lane("Second", "Done", 30L, 2, "phone"))), false);
        equal("First", both.fastest.model);
        equal("First", both.longest.model);
        ScoreboardLedger.DisplayRows wordTie = ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("First", "Done", 20L, 4, "gpu"),
                lane("Second", "Done", 30L, 4, "phone"),
                lane("Empty", "Done", 40L, 0, "m1"))), false);
        equal("First", wordTie.longest.model);
        DesignTokens.active = DesignTokens.OPTION_C;
        equal("Not measured", cover.rows.get(5).answerElapsedText("Not measured"));
        equal("—", cover.rows.get(2).answerElapsedText("Not measured"));
        equal("—", cover.rows.get(3).answerElapsedText("Not measured"));
        equal("—", ScoreboardLedger.rows(List.of(
                lane("Phone", "Paused", null, 0, "phone"))).get(0)
                .answerElapsedText("Not measured"));
        ScoreboardLedger.Row untimed = ScoreboardLedger.rows(List.of(
                lane("Phone", "Done", null, 7, "phone"))).get(0);
        equal("Not measured", untimed.answerElapsedText("Not measured"));
        ScoreboardLedger.Row stoppedUntimed = ScoreboardLedger.rows(List.of(
                lane("Phone", "Stopped", null, 7, "phone"))).get(0);
        equal("Not measured", stoppedUntimed.answerElapsedText("Not measured"));
        equal("—", ScoreboardLedger.rows(List.of(
                lane("Phone", "Loading model", null, 0, "phone"))).get(0)
                .answerElapsedText("Not measured"));
        wordTie = ScoreboardLedger.display(ScoreboardLedger.rows(List.of(
                lane("First", "Done", 20L, 4, "gpu"),
                lane("Second", "Done", 30L, 4, "phone"),
                lane("Empty", "Done", 40L, 0, "m1"))), false);
        check(wordTie.longest == null);
        ScoreboardLedger.DisplayRows variedWithEmpty = ScoreboardLedger.display(
                ScoreboardLedger.rows(List.of(
                        lane("First", "Done", 20L, 4, "gpu"),
                        lane("Second", "Done", 30L, 2, "phone"),
                        lane("Empty", "Done", 40L, 0, "m1"))), false);
        equal("First", variedWithEmpty.longest.model);
        DesignTokens.active = null;
        List<String> expectedTargets = Arrays.asList("gpu", "m2", "phone", "m1", "m3", "g1");
        equal(expectedTargets.size(), inner.rows.size());
        for (int i = 0; i < expectedTargets.size(); i++) {
            equal(expectedTargets.get(i), inner.jumpTarget(i));
            equal(expectedTargets.get(i), cover.jumpTarget(i));
        }
        equal("AceInstruct 1.5B, phone, working, 247 words",
                rows.get(2).accessibilityLabel);
        equal(6, ScoreboardLedger.rows(lanes).size());
        ScoreboardLedger.Row warming = ScoreboardLedger.rows(Arrays.asList(
                lane("Warming model", "Loading model", null, 0, "phone"))).get(0);
        equal(ScoreboardLedger.State.WARMING, warming.state);
        equal(FrameStatePolicy.State.ANSWERING, FrameStatePolicy.laneState(warming.state));
        check(warming.accessibilityLabel.contains("preparing model"));
        ComputerWords.set(ComputerWords.PC);
        ScoreboardLedger.Row pc = ScoreboardLedger.rows(List.of(
                lane("Computer model", "Done", 10L, 1, "gpu"))).get(0);
        equal("MacBook", pc.where);
        equal("Computer model, MacBook, done, 0.0 seconds, 1 word", pc.accessibilityLabel);
        DesignTokens.active = DesignTokens.OPTION_C;
        pc = ScoreboardLedger.rows(List.of(
                lane("Computer model", "Done", 10L, 1, "gpu"))).get(0);
        equal("PC", pc.where);
        equal("Computer model, PC, done, 0.0 seconds, 1 word", pc.accessibilityLabel);
        DesignTokens.active = null;
        ComputerWords.set(ComputerWords.COMPUTER);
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
