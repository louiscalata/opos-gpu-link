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

    // Integer thumb positions round-trip when travel is at least count - 1.
    static int thumbTop(int firstVisibleIndex, int trackPx, int thumbPx, int count) {
        if (count <= 1 || trackPx <= thumbPx) return 0;
        int index = clampIndex(firstVisibleIndex, count);
        return (int) Math.round((double) index * (trackPx - thumbPx) / (count - 1));
    }

    static int indexAt(float yPx, int trackPx, int thumbPx, int count) {
        if (Float.isNaN(yPx) || count <= 1 || trackPx <= thumbPx) return 0;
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
        if (item == null || item.kind == null || zone == null || locale == null) return missing;
        DateTimeFormatter formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(locale);
        String date = formatter.format(Instant.ofEpochMilli(item.atMs).atZone(zone).toLocalDate());
        return String.format(locale, format, date,
                item.kind == NotebookTimeline.Kind.NOTE ? notes : chats);
    }
    static final class Selection {
        private int count;
        private int index;
        private int pointer = -1;

        int index() { return index; }
        int pointer() { return pointer; }
        boolean dragging() { return pointer != -1; }

        void setCount(int count) {
            this.count = Math.max(0, count);
            index = clampIndex(index, this.count);
        }

        void setFirstVisible(int index) {
            if (!dragging()) this.index = clampIndex(index, count);
        }

        boolean startDrag(int pointer) {
            if (count == 0 || dragging() || pointer < 0) return false;
            this.pointer = pointer;
            return true;
        }

        boolean dragTo(float y, int track, int thumb) {
            if (!dragging()) return false;
            return select(indexAt(y, track, thumb, count));
        }

        boolean stopDrag() {
            if (!dragging()) return false;
            pointer = -1;
            return true;
        }

        boolean canStep(int direction) {
            return !dragging() && ((direction == 1 && index < count - 1)
                    || (direction == -1 && index > 0));
        }

        boolean step(int direction) {
            return canStep(direction) && select(index + direction);
        }

        private boolean select(int next) {
            if (index == next) return false;
            index = next;
            return true;
        }
    }
}
