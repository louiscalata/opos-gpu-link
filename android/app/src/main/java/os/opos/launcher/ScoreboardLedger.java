package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Pure scoreboard rows derived from the current answer snapshot. */
final class ScoreboardLedger {
    enum State {
        DONE("✓", "Done"), WORKING("●", "Working"), QUEUED("○", "Queued"),
        PAUSED("◐", "Paused"), STOPPED("■", "Stopped"), FAILED("✕", "Failed");

        final String glyph;
        final String word;

        State(String glyph, String word) {
            this.glyph = glyph;
            this.word = word;
        }
    }

    static final class Row {
        final String pane;
        final String model;
        final String where;
        final State state;
        final Long elapsedMs;
        final int words;
        final String accessibilityLabel;
        final String frameDescription;

        private Row(String pane, String model, String where, State state,
                    Long elapsedMs, int words) {
            this.pane = pane;
            this.model = model;
            this.where = where;
            this.state = state;
            this.elapsedMs = elapsedMs;
            this.words = words;
            this.accessibilityLabel = label(model, where, state, elapsedMs, words);
            this.frameDescription = model + ", " + (state == State.DONE ? "done"
                    : state == State.FAILED ? "error" : state == State.WORKING
                    || state == State.PAUSED ? "answering" : "queued");
        }

        String elapsedText() {
            return elapsedMs == null ? "—" : String.format(Locale.US, "%.1fs",
                    Math.max(0, elapsedMs) / 1000.0);
        }
    }

    static final class DisplayRows {
        final List<Row> rows;
        final boolean compact;
        final boolean showWords;
        final boolean stackMetrics;
        final int hiddenCount;
        final String footer;

        private DisplayRows(List<Row> rows, boolean compact, boolean showWords,
                            boolean stackMetrics,
                            int hiddenCount, String footer) {
            this.rows = Collections.unmodifiableList(rows);
            this.compact = compact;
            this.showWords = showWords;
            this.stackMetrics = stackMetrics;
            this.hiddenCount = hiddenCount;
            this.footer = footer;
        }

        String allLabel() {
            return hiddenCount == 0 ? "" : "All " + (rows.size() + hiddenCount);
        }
    }

    private ScoreboardLedger() {}

    static List<Row> rows(List<NewspaperSummary.Lane> lanes) {
        List<Row> rows = new ArrayList<>();
        if (lanes == null) return rows;
        for (NewspaperSummary.Lane lane : lanes) {
            if (lane == null || !lane.included) continue;
            String pane = lane.pane == null ? "" : lane.pane;
            String model = ModelDisplay.label(lane.label);
            String where = DeviceLayoutPolicy.side(pane, null) == DeviceLayoutPolicy.Side.COMPUTER
                    ? "MacBook" : "phone";
            rows.add(new Row(pane, model, where, state(lane), lane.elapsedMs,
                    Math.max(0, lane.words)));
        }
        rows.sort(Comparator.comparingInt((Row row) -> rank(row.state))
                .thenComparingLong(row -> row.state == State.DONE && row.elapsedMs != null
                        ? row.elapsedMs : Long.MAX_VALUE));
        return rows;
    }

    static DisplayRows display(List<Row> rows, boolean cover, float fontScale,
                               boolean expanded) {
        return display(rows, cover, fontScale, expanded, Integer.MAX_VALUE);
    }

    static DisplayRows display(List<Row> rows, boolean cover, float fontScale,
                               boolean expanded, int maxRows) {
        List<Row> all = rows == null ? Collections.emptyList() : rows;
        boolean compact = cover && !expanded;
        boolean showAll = compact && all.size() > 3;
        boolean showWords = true;
        boolean stackMetrics = !cover && fontScale >= 1.5f;
        int count = Math.min(all.size(), compact ? Math.min(3, all.size()) : all.size());
        count = Math.min(count, Math.max(0, maxRows));
        List<Row> visible = new ArrayList<>(all.subList(0, count));
        return new DisplayRows(visible, compact, showWords, stackMetrics,
                compact && all.size() > count ? all.size() - count : 0, footer(all));
    }

    static DisplayRows cover(List<Row> rows, float fontScale) {
        List<Row> all = rows == null ? Collections.emptyList() : rows;
        return new DisplayRows(new ArrayList<>(all), true, true, false, 0, "");
    }

    enum RowLayout { INLINE, TIME_ONLY, STACKED }

    static RowLayout rowLayout(DisplayRows display, float width, float name,
                               float time, float words, float gap) {
        boolean fits = name + time + words + 2 * gap <= width;
        if (display.compact) return fits ? RowLayout.INLINE : RowLayout.TIME_ONLY;
        return display.stackMetrics || !fits ? RowLayout.STACKED : RowLayout.INLINE;
    }

    static String footer(List<Row> rows) {
        Row fastest = null;
        Row longest = null;
        if (rows != null) for (Row row : rows) {
            if (row.state == State.DONE && row.elapsedMs != null
                    && (fastest == null || row.elapsedMs < fastest.elapsedMs)) fastest = row;
            if (longest == null || row.words > longest.words) longest = row;
        }
        if (fastest == null && longest == null) return "";
        StringBuilder footer = new StringBuilder();
        if (fastest != null) footer.append("Fastest ").append(fastest.model).append(' ')
                .append(fastest.elapsedText());
        if (longest != null) {
            if (footer.length() > 0) footer.append(" · ");
            footer.append("Longest ").append(longest.model).append(' ')
                    .append(longest.words).append('w');
        }
        return footer.toString();
    }

    static boolean phoneLaneQueued(List<Row> rows) {
        if (rows == null) return false;
        for (Row row : rows) {
            if (row != null && "phone".equals(row.where) && row.state == State.QUEUED) {
                return true;
            }
        }
        return false;
    }

    private static State state(NewspaperSummary.Lane lane) {
        String value = lane.state == null ? "" : lane.state.trim().toLowerCase(Locale.US);
        if (value.startsWith("done") || "unmeasured".equals(lane.timingMarker)) return State.DONE;
        if (ErrorCopy.errorLine(lane.state)) return State.FAILED;
        if (value.startsWith("stopped") || value.startsWith("cancelled")) return State.STOPPED;
        if (value.startsWith("paused") || "paused".equals(lane.timingMarker)) return State.PAUSED;
        if (value.startsWith("queued") || value.startsWith("waiting for its turn")) return State.QUEUED;
        if (WorkingIndicator.working(lane.state) || lane.pending) return State.WORKING;
        if (lane.state == null || lane.state.trim().isEmpty()
                || "—".equals(lane.state.trim())) return State.QUEUED;
        return State.QUEUED;
    }

    private static int rank(State state) {
        switch (state) {
            case DONE: return 0;
            case WORKING: return 1;
            case QUEUED: return 2;
            case PAUSED: return 3;
            case STOPPED: return 4;
            default: return 5;
        }
    }

    private static String label(String model, String where, State state,
                                Long elapsedMs, int words) {
        StringBuilder result = new StringBuilder(model).append(", ").append(where)
                .append(", ").append(state.word.toLowerCase(Locale.US));
        if (elapsedMs != null) {
            result.append(", ").append(String.format(Locale.US, "%.1f seconds",
                    Math.max(0, elapsedMs) / 1000.0));
        }
        result.append(", ").append(words).append(" words");
        return result.toString();
    }
}
