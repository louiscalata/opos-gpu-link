package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits the THIS RUN timing text ("PC\u00a03.3\u00a0s" per line) into a label column and
 * a value column, so the card can show an aligned two-column list with tabular numbers.
 */
final class TimingRows {
    private static final char NBSP = '\u00a0';

    private TimingRows() {}

    static final class Row {
        final String label;
        final String value;

        Row(String label, String value) {
            this.label = label;
            this.value = value;
        }

        /** A line with no value is a note and spans the whole card. */
        boolean note() {
            return value.isEmpty();
        }
    }

    static List<Row> parse(String timing) {
        List<Row> rows = new ArrayList<>();
        if (timing == null || timing.trim().isEmpty()) return rows;
        for (String line : timing.split("\\n", -1)) {
            if (line.trim().isEmpty()) continue;
            rows.add(parseLine(NewspaperSummary.timingForDisplay(line)));
        }
        return rows;
    }

    /** Timing writes one row per lane, in pane order; note rows have no lane. */
    static List<NewspaperSummary.Lane> matchingLanes(List<Row> rows,
                                                     List<NewspaperSummary.Lane> lanes) {
        List<NewspaperSummary.Lane> matches = new ArrayList<>();
        int laneIndex = 0;
        for (Row row : rows) {
            if (row.note()) {
                matches.add(null);
                continue;
            }
            matches.add(lanes != null && laneIndex < lanes.size() ? lanes.get(laneIndex) : null);
            laneIndex++;
        }
        return matches;
    }

    /** An included lane's row is one TalkBack stop that reads its description. */
    static boolean focusable(NewspaperSummary.Lane lane) {
        return lane != null && lane.included;
    }

    /** A focusable row shows its words bar once any lane has words. */
    static boolean hasBar(NewspaperSummary.Lane lane, int maxWords) {
        return focusable(lane) && maxWords > 0;
    }

    /**
     * The views the rows need, one line per row: n note, l line, f focusable line and its
     * words bar view, hidden until a lane has words. Lines carry their label, so lanes that
     * change places get new views and TalkBack focus does not move to another lane.
     */
    static String shape(List<Row> rows, List<NewspaperSummary.Lane> rowLanes) {
        StringBuilder shape = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.note()) shape.append('n');
            else shape.append(focusable(rowLanes.get(i)) ? 'f' : 'l').append(row.label);
            shape.append('\n');
        }
        return shape.toString();
    }

    /** Child views the rows fill: one per row, plus a words bar under each focusable row. */
    static int viewCount(List<Row> rows, List<NewspaperSummary.Lane> rowLanes) {
        int views = rows.size();
        for (int i = 0; i < rows.size(); i++) {
            if (!rows.get(i).note() && focusable(rowLanes.get(i))) views++;
        }
        return views;
    }

    /**
     * The row TalkBack reads. Its word count is left out while the row has focus, so each
     * streamed word does not make TalkBack read the row again.
     */
    static String description(Row row, NewspaperSummary.Lane lane, boolean focused) {
        return RaceLine.rowDescription(row.label, row.value, focused ? -1 : lane.words);
    }

    /** The lane state owns the row color; a timing value cannot turn a Stop into an error. */
    static UiPalette.Tone tone(Row row, NewspaperSummary.Lane lane) {
        return UiPalette.tone(lane == null ? row.label + " " + row.value : lane.state);
    }

    private static Row parseLine(String line) {
        String[] tokens = line.split(String.valueOf(NBSP), -1);
        if (tokens.length < 2) return new Row(line.trim(), "");
        int valueTokens = tokens.length >= 3 && "s".equals(tokens[tokens.length - 1])
                && isNumber(tokens[tokens.length - 2]) ? 2 : 1;
        StringBuilder label = new StringBuilder();
        for (int i = 0; i < tokens.length - valueTokens; i++) {
            if (i > 0) label.append(' ');
            label.append(tokens[i]);
        }
        StringBuilder value = new StringBuilder();
        for (int i = tokens.length - valueTokens; i < tokens.length; i++) {
            if (value.length() > 0) value.append(NBSP);
            value.append(tokens[i]);
        }
        return new Row(label.toString().trim(), value.toString());
    }

    private static boolean isNumber(String token) {
        if (token.isEmpty()) return false;
        boolean dot = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '.' && !dot && i > 0) dot = true;
            else if (c < '0' || c > '9') return false;
        }
        return true;
    }
}
