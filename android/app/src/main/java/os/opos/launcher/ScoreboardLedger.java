package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Pure scoreboard rows derived from the current answer snapshot. */
final class ScoreboardLedger {
    enum State {
        DONE, WORKING, WARMING, QUEUED, PAUSED, STOPPED, FAILED;

        String word() {
            return switch (this) {
                case DONE -> UiStrings.ledgerDone;
                case WORKING -> UiStrings.ledgerWorking;
                case WARMING -> UiStrings.ledgerWarming;
                case QUEUED -> UiStrings.ledgerQueued;
                case PAUSED -> UiStrings.ledgerPaused;
                case STOPPED -> UiStrings.ledgerStopped;
                case FAILED -> UiStrings.ledgerFailed;
            };
        }
    }

    static final class Row {
        final String pane;
        final String model;
        final String where;
        final State state;
        final Long elapsedMs;
        final int words;
        final boolean flipMissingReading;
        final String accessibilityLabel;

        private Row(String pane, String model, String where, State state,
                    Long elapsedMs, int words, boolean flipLedger) {
            this.pane = pane;
            this.model = model;
            this.where = where;
            this.state = state;
            this.elapsedMs = elapsedMs;
            this.words = words;
            this.flipMissingReading = flipLedger && (state == State.DONE || state == State.FAILED);
            this.accessibilityLabel = label(model, where, state, elapsedMs, words,
                    flipMissingReading);
        }

        String elapsedText() {
            return elapsedMs == null && flipMissingReading
                    ? UiStrings.notMeasured : elapsedMs == null ? "—" : NewspaperSummary.seconds(elapsedMs);
        }

        String bylineElapsedText() {
            return elapsedMs == null && !flipMissingReading ? "" : elapsedText();
        }

        boolean isQueuedPhone() {
            return state == State.QUEUED && UiStrings.wherePhone.equals(where);
        }
    }

    static final class DisplayRows {
        final List<Row> rows;
        final Row fastest;
        final Row longest;

        private DisplayRows(List<Row> rows, Row fastest, Row longest) {
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            this.fastest = fastest;
            this.longest = longest;
        }

        String jumpTarget(int index) {
            return rows.get(index).pane;
        }
    }

    private ScoreboardLedger() {}

    static List<Row> rows(List<NewspaperSummary.Lane> lanes) {
        return rows(lanes, false);
    }

    static List<Row> rows(List<NewspaperSummary.Lane> lanes, boolean flipLedger) {
        List<Row> rows = new ArrayList<>();
        if (lanes == null) return rows;
        for (NewspaperSummary.Lane lane : lanes) {
            if (lane == null || !lane.included) continue;
            String pane = lane.pane == null ? "" : lane.pane;
            String model = ModelDisplay.label(lane.label);
            String where = DeviceLayoutPolicy.side(pane, null) == DeviceLayoutPolicy.Side.COMPUTER
                    ? computerWhere() : UiStrings.wherePhone;
            rows.add(new Row(pane, model, where, state(lane), lane.elapsedMs,
                    Math.max(0, lane.words), flipLedger));
        }
        rows.sort(Comparator.comparingInt((Row row) -> rank(row.state))
                .thenComparingLong(row -> row.state == State.DONE && row.elapsedMs != null
                        ? row.elapsedMs : Long.MAX_VALUE));
        return rows;
    }

    static DisplayRows display(List<Row> rows, boolean cover) {
        Row fastest = null;
        Row longest = null;
        int timed = 0;
        int counted = 0;
        int firstWordCount = -1;
        boolean variedWordCounts = false;
        if (!cover) for (Row row : rows) {
            if (row.state != State.DONE) continue;
            if (row.elapsedMs != null) {
                timed++;
                if (fastest == null || row.elapsedMs < fastest.elapsedMs) fastest = row;
            }
            if (row.words > 0) {
                counted++;
                if (firstWordCount < 0) firstWordCount = row.words;
                else if (row.words != firstWordCount) variedWordCounts = true;
                if (longest == null || row.words > longest.words) longest = row;
            }
        }
        return new DisplayRows(rows, timed >= 2 ? fastest : null,
                counted >= 2 && (DesignTokens.active == null || variedWordCounts) ? longest : null);
    }

    static boolean phoneLaneQueued(List<Row> rows) {
        if (rows == null) return false;
        for (Row row : rows) {
            if (row != null && row.isQueuedPhone()) {
                return true;
            }
        }
        return false;
    }

    static State state(NewspaperSummary.Lane lane) {
        String value = lane.state == null ? "" : lane.state.trim().toLowerCase(Locale.US);
        if (value.startsWith("done") || "unmeasured".equals(lane.timingMarker)) return State.DONE;
        if (ErrorCopy.errorLine(lane.state)) return State.FAILED;
        if (value.startsWith("stopped") || value.startsWith("cancelled")) return State.STOPPED;
        if (value.startsWith("paused") || "paused".equals(lane.timingMarker)) return State.PAUSED;
        if (value.startsWith("queued") || value.startsWith("waiting for its turn")) return State.QUEUED;
        if (WorkingIndicator.preparing(lane.state)) return State.WARMING;
        if (WorkingIndicator.working(lane.state) || lane.pending) return State.WORKING;
        if (lane.state == null || lane.state.trim().isEmpty()
                || "—".equals(lane.state.trim())) return State.QUEUED;
        return State.QUEUED;
    }

    private static int rank(State state) {
        switch (state) {
            case DONE: return 0;
            case WORKING:
            case WARMING: return 1;
            case QUEUED: return 2;
            case PAUSED: return 3;
            case STOPPED: return 4;
            default: return 5;
        }
    }

    private static String label(String model, String where, State state,
                                Long elapsedMs, int words, boolean flipMissingReading) {
        StringBuilder result = new StringBuilder(model).append(", ").append(where)
                .append(", ").append(state.word().toLowerCase(Locale.US));
        if (elapsedMs != null) {
            result.append(", ").append(String.format(Locale.US,
                    UiStrings.accessibilitySecondsFormat,
                    Math.max(0, elapsedMs) / 1000.0));
        } else if (flipMissingReading) {
            result.append(", ").append(UiStrings.notMeasured);
        }
        result.append(", ").append(String.format(Locale.US, words == 1
                ? UiStrings.accessibilityWordFormat : UiStrings.accessibilityWordsFormat, words));
        return result.toString();
    }

    private static String computerWhere() {
        if (DesignTokens.active == null) return UiStrings.whereComputer;
        String kind = ComputerWords.current();
        return ComputerWords.COMPUTER.equals(kind) ? UiStrings.whereComputer
                : ComputerWords.title(kind);
    }
}
