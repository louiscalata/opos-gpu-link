package os.opos.launcher;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Host-testable rules for a notebook's date bar: notes and chats in one list,
 * newest first, a tap or drag on the bar picks an item, and date ticks are
 * thinned so their labels never crowd each other.
 */
final class NotebookTimeline {
    static final int MIN_HIT_DP = 48;
    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("d MMM", Locale.US);
    private static final DateTimeFormatter MONTH =
            DateTimeFormatter.ofPattern("MMM yyyy", Locale.US);

    enum Kind { NOTE, CHAT }

    static final class Item {
        final Kind kind;
        final String id;
        final long atMs;

        Item(Kind kind, String id, long atMs) {
            this.kind = kind;
            this.id = id;
            this.atMs = atMs;
        }
    }

    static final class Tick {
        final int index, yPx;
        final String label;
        final String readerLabel;

        Tick(int index, int yPx, String label) {
            this.index = index;
            this.yPx = yPx;
            this.label = label.toUpperCase(Locale.US);
            this.readerLabel = label;
        }
    }

    private NotebookTimeline() {}

    /** Newest first; items with the same time keep notes before chats, each in its given order. */
    static List<Item> merge(List<Item> notes, List<Item> chats) {
        List<Item> items = new ArrayList<>(notes);
        items.addAll(chats);
        items.sort(Comparator.comparingLong((Item item) -> item.atMs).reversed());
        return Collections.unmodifiableList(items);
    }

    /** The item under a y position on the bar; positions past either end pick the end item. */
    static int indexAt(float yPx, int trackHeightPx, int count) {
        if (count <= 0) return -1;
        if (trackHeightPx <= 0 || yPx <= 0) return 0;
        int index = (int) (yPx * count / trackHeightPx);
        return Math.min(count - 1, index);
    }

    static int yAt(int index, int trackHeightPx, int count) {
        if (count <= 0 || trackHeightPx <= 0 || index <= 0) return 0;
        if (index >= count) return trackHeightPx;
        long numerator = (long) index * trackHeightPx;
        return (int) ((numerator + count - 1) / count);
    }

    /** A touch size of at least 48 dp, whatever is drawn. */
    static int hitPx(int drawnPx, float density) {
        return Math.max(drawnPx, (int) Math.ceil(MIN_HIT_DP * density));
    }

    /**
     * One tick where each day starts, or each month when the days would not fit,
     * dropping any tick closer than minGapPx to the one kept above it.
     */
    static List<Tick> ticks(List<Item> items, ZoneId zone, int trackHeightPx, int minGapPx) {
        List<Integer> dayStarts = starts(items, zone, false);
        boolean byDay = (long) dayStarts.size() * minGapPx <= trackHeightPx;
        List<Integer> starts = byDay ? dayStarts : starts(items, zone, true);
        List<Tick> ticks = new ArrayList<>();
        for (int index : starts) {
            int y = yAt(index, trackHeightPx, items.size());
            if (!ticks.isEmpty() && y - ticks.get(ticks.size() - 1).yPx < minGapPx) continue;
            LocalDate date = date(items.get(index), zone);
            String label = (byDay ? DAY : MONTH).format(date);
            ticks.add(new Tick(index, y, label));
        }
        return Collections.unmodifiableList(ticks);
    }

    private static List<Integer> starts(List<Item> items, ZoneId zone, boolean byMonth) {
        List<Integer> starts = new ArrayList<>();
        Object previous = null;
        for (int i = 0; i < items.size(); i++) {
            LocalDate date = date(items.get(i), zone);
            Object bucket = byMonth ? YearMonth.from(date) : date;
            if (!bucket.equals(previous)) starts.add(i);
            previous = bucket;
        }
        return starts;
    }

    private static LocalDate date(Item item, ZoneId zone) {
        return Instant.ofEpochMilli(item.atMs).atZone(zone).toLocalDate();
    }
}
