package os.opos.launcher;

import java.util.Arrays;
import java.util.List;

public final class TimingRowsTest {
    public static void main(String[] args) {
        List<TimingRows.Row> rows = TimingRows.parse(NewspaperSummary.timing(Arrays.asList(
                new NewspaperSummary.Lane("Mac", "a", "Done · 3.3 s", 3300L),
                new NewspaperSummary.Lane("MacBook gemma", "b", "Done · 12.0 s", 12000L),
                new NewspaperSummary.Lane("Phone", "", "Thinking…", null))));
        equal(3, rows.size());
        row(rows.get(0), "Mac", "3.3\u00a0s");
        row(rows.get(1), "MacBook gemma", "12.0\u00a0s");
        row(rows.get(2), "Phone", "working");
        // Every row has a label and a value, so the two columns line up.
        for (TimingRows.Row row : rows) check(!row.note());
        List<TimingRows.Row> markers = TimingRows.parse("Mac\u00a0paused\nPhone\u00a01.0\u00a0s");
        row(markers.get(0), "Mac", "paused");
        row(markers.get(1), "Phone", "1.0\u00a0s");
        // A line that is a note (no value) spans the card.
        List<TimingRows.Row> note = TimingRows.parse(
                "Lane wall elapsed · pause history unknown\nMac\u00a02.0\u00a0s");
        check(note.get(0).note());
        equal("Lane wall elapsed · pause history unknown", note.get(0).label);
        row(note.get(1), "Mac", "2.0\u00a0s");
        // Older saved issues used two spaces between label and value.
        row(TimingRows.parse("PC  2.0 s").get(0), "PC", "2.0\u00a0s");
        NewspaperSummary.Lane first = new NewspaperSummary.Lane(
                "Nemotron Mini 4B", "one", "Done", 1000L);
        NewspaperSummary.Lane second = new NewspaperSummary.Lane(
                "Nemotron Mini 4B", "two words", "Could not finish", null);
        List<NewspaperSummary.Lane> sameNames = Arrays.asList(first, second);
        String duplicateTiming = NewspaperSummary.timing(sameNames);
        List<NewspaperSummary.Lane> matches = TimingRows.matchingLanes(
                TimingRows.parse(duplicateTiming), sameNames);
        check(matches.get(0) == first);
        check(matches.get(1) == second);
        List<NewspaperSummary.Lane> withNote = TimingRows.matchingLanes(
                TimingRows.parse("A note\n" + duplicateTiming), sameNames);
        check(withNote.get(0) == null);
        check(withNote.get(1) == first);
        check(withNote.get(2) == second);
        NewspaperSummary.Lane stopped = new NewspaperSummary.Lane(
                "Nemotron Mini 4B", "one", "Stopped", 1200L);
        TimingRows.Row stoppedRow = TimingRows.parse(
                NewspaperSummary.timing(Arrays.asList(stopped))).get(0);
        equal(UiPalette.Tone.NEUTRAL, TimingRows.tone(stoppedRow, stopped));
        NewspaperSummary.Lane failed = new NewspaperSummary.Lane(
                "Nemotron Mini 4B", "one", "Stopped early. Here is what it wrote.", 1200L);
        TimingRows.Row failedRow = TimingRows.parse(
                NewspaperSummary.timing(Arrays.asList(failed))).get(0);
        equal(UiPalette.Tone.ERROR, TimingRows.tone(failedRow, failed));
        NewspaperSummary.Lane waiting = live("gpu", "Mac", 0);
        NewspaperSummary.Lane phoneWaiting = live("phone", "Phone", 0);
        NewspaperSummary.Lane early = live("gpu", "Mac", 2);
        NewspaperSummary.Lane phoneEarly = live("phone", "Phone", 1);
        NewspaperSummary.Lane later = live("gpu", "Mac", 4);
        NewspaperSummary.Lane phoneLater = live("phone", "Phone", 2);
        // The shape is the same before the first word, after it, and as word counts grow.
        equal("fgpu\nfphone\n", shapeOf("", Arrays.asList(waiting, phoneWaiting)));
        equal("fgpu\nfphone\n", shapeOf("", Arrays.asList(early, phoneEarly)));
        equal("fgpu\nfphone\n", shapeOf("", Arrays.asList(later, phoneLater)));
        // A lane whose label changes keeps its row; lanes that change places get new rows.
        equal("fgpu\nfphone\n", shapeOf("", Arrays.asList(live("gpu", "MacBook gemma", 4),
                phoneLater)));
        equal("fphone\nfgpu\n", shapeOf("", Arrays.asList(phoneLater, later)));
        equal(false, TimingRows.hasBar(waiting, 0));
        equal(true, TimingRows.hasBar(waiting, 2));
        NewspaperSummary.Lane skipped = new NewspaperSummary.Lane("Phone", "", "Ready", null,
                null, false, 0, false, null, false, "phone");
        equal("n\nfgpu\nlphone\n", shapeOf("A note\n", Arrays.asList(early, skipped)));
        equal(false, TimingRows.hasBar(skipped, 2));
        List<TimingRows.Row> saved = TimingRows.parse(NewspaperSummary.timingRow("Mac", "2.0 s"));
        equal("l\n", TimingRows.shape(saved, TimingRows.matchingLanes(saved, null)));
        equal("f\n", shapeOf("", Arrays.asList(first)));
        equal(UiPalette.Tone.NEUTRAL, TimingRows.tone(
                TimingRows.parse(NewspaperSummary.timingRow("Ready Model", "waiting")).get(0), null));
        equal(UiPalette.Tone.ERROR, TimingRows.tone(
                TimingRows.parse(NewspaperSummary.timingRow("Mac", "failed")).get(0), null));
        // A lane still answering keeps one description while words stream in.
        TimingRows.Row macRow = TimingRows.parse(NewspaperSummary.timing(
                Arrays.asList(early))).get(0);
        equal("Mac, working", TimingRows.viewDescription(macRow, early));
        equal("Mac, working", TimingRows.viewDescription(macRow, later));
        // A finished lane includes its final word count in the view description.
        NewspaperSummary.Lane done = new NewspaperSummary.Lane("Mac", "one two three",
                "Done · 3.3 s", 3300L, 3300L, true, 3, false, null, false, "gpu");
        TimingRows.Row doneRow = TimingRows.parse(NewspaperSummary.timing(
                Arrays.asList(done))).get(0);
        equal("Mac, 3.3 s, 3 words", TimingRows.viewDescription(doneRow, done));
        equal(0, TimingRows.parse("").size());
        equal(0, TimingRows.parse(null).size());
        System.out.println("TimingRowsTest: OK");
    }

    private static String shapeOf(String prefix, List<NewspaperSummary.Lane> lanes) {
        List<TimingRows.Row> rows = TimingRows.parse(prefix + NewspaperSummary.timing(lanes));
        return TimingRows.shape(rows, TimingRows.matchingLanes(rows, lanes));
    }

    private static NewspaperSummary.Lane live(String pane, String label, int words) {
        return new NewspaperSummary.Lane(label, "", "Streaming…", null, null, true, words,
                true, null, false, pane);
    }

    private static void row(TimingRows.Row row, String label, String value) {
        equal(label, row.label);
        equal(value, row.value);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
