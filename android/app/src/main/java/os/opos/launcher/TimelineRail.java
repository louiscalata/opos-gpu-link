package os.opos.launcher;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Locale;

/** Scrollbar geometry for a newest-first notebook timeline. */
final class TimelineRail {
    /** The rail's touch area is at least 48 dp wide, whatever is drawn. */
    static final int MIN_HIT_DP = NotebookTimeline.MIN_HIT_DP;

    private TimelineRail() {}

    static int thumbTop(int firstVisibleIndex, int trackPx, int thumbPx, int count) {
        if (count <= 1 || trackPx <= thumbPx) return 0;
        int index = clampIndex(firstVisibleIndex, count);
        return (int) Math.round((double) index * (trackPx - thumbPx) / (count - 1));
    }

    static int indexAt(float yPx, int trackPx, int thumbPx, int count) {
        if (count <= 1 || trackPx <= thumbPx) return 0;
        int travel = trackPx - thumbPx;
        double top = Math.max(0, Math.min(yPx - thumbPx / 2.0, travel));
        return (int) Math.round(top * (count - 1) / travel);
    }

    static int scrollTo(int[] rowTopsPx, int index) {
        if (rowTopsPx == null || rowTopsPx.length == 0) return 0;
        return rowTopsPx[clampIndex(index, rowTopsPx.length)];
    }

    static int clampIndex(int index, int count) {
        return count <= 0 ? 0 : Math.max(0, Math.min(index, count - 1));
    }

    static String bubbleText(List<NotebookTimeline.Item> items, int index, ZoneId zone,
                             Locale locale) {
        return bubbleText(items, index, zone, locale, "%1$s · %2$s", "Notes", "Chats",
                "Not measured");
    }

    static String bubbleText(List<NotebookTimeline.Item> items, int index, ZoneId zone,
                             Locale locale, String format, String notes, String chats,
                             String missing) {
        if (items == null || index < 0 || index >= items.size()) return missing;
        NotebookTimeline.Item item = items.get(index);
        DateTimeFormatter formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(locale);
        String date = formatter.format(Instant.ofEpochMilli(item.atMs).atZone(zone).toLocalDate());
        return String.format(locale, format, date,
                item.kind == NotebookTimeline.Kind.NOTE ? notes : chats);
    }
}
