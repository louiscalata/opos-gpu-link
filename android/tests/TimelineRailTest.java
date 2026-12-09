package os.opos.launcher;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class TimelineRailTest {
    public static void main(String[] args) {
        thumbPosition();
        touchPosition();
        roundTrips();
        rowOffsets();
        dragAndStep();
        bubbleLabels();
        equal(48, TimelineRail.MIN_HIT_DP);
        System.out.println("TimelineRailTest: OK");
    }

    private static void thumbPosition() {
        equal(0, TimelineRail.thumbTop(-1, 100, 20, 10));
        equal(71, TimelineRail.thumbTop(8, 100, 20, 10));
        equal(80, TimelineRail.thumbTop(9, 100, 20, 10));
        equal(80, TimelineRail.thumbTop(Integer.MAX_VALUE, 100, 20, 10));
        equal(0, TimelineRail.thumbTop(1, 100, 20, 0));
        equal(0, TimelineRail.thumbTop(1, 100, 20, 1));
        equal(0, TimelineRail.thumbTop(5, 20, 20, 10));
        equal(0, TimelineRail.thumbTop(5, 19, 20, 10));
        equal(Integer.MAX_VALUE - 20, TimelineRail.thumbTop(
                Integer.MAX_VALUE - 1, Integer.MAX_VALUE, 20, Integer.MAX_VALUE));
    }

    private static void touchPosition() {
        equal(0, TimelineRail.indexAt(-20, 100, 20, 10));
        equal(8, TimelineRail.indexAt(80, 100, 20, 10));
        equal(9, TimelineRail.indexAt(120, 100, 20, 10));
        equal(1, TimelineRail.indexAt(11, 30, 21, 10));
        equal(0, TimelineRail.indexAt(11, 30, 21, 0));
        equal(0, TimelineRail.indexAt(11, 30, 21, 1));
        equal(0, TimelineRail.indexAt(11, 21, 21, 10));
        equal(0, TimelineRail.indexAt(11, 20, 21, 10));
        equal(299, TimelineRail.indexAt(42, 62, 40, 300));
        equal(0, TimelineRail.indexAt(Float.NaN, 100, 20, 10));
        // A short track shares pixel positions across adjacent indices.
        equal(0, TimelineRail.thumbTop(1, 62, 40, 300));
        equal(0, TimelineRail.indexAt(20, 62, 40, 300));
        equal(11, TimelineRail.thumbTop(150, 62, 40, 300));
        equal(150, TimelineRail.indexAt(31, 62, 40, 300));
    }

    private static void roundTrips() {
        // Exact inversion requires at least count - 1 pixels of travel.
        int thumb = 21;
        for (int count = 1; count <= 300; count++) {
            for (int track : new int[]{thumb + count - 1, 600, 2300}) {
                for (int index = 0; index < count; index++) {
                    int top = TimelineRail.thumbTop(index, track, thumb, count);
                    equal(index, TimelineRail.indexAt(top + thumb / 2f, track, thumb, count));
                }
            }
        }
    }

    private static void rowOffsets() {
        int[] tops = {12, 50, 100};
        equal(12, TimelineRail.scrollTo(tops, -1));
        equal(50, TimelineRail.scrollTo(tops, 1));
        equal(100, TimelineRail.scrollTo(tops, 3));
        equal(0, TimelineRail.scrollTo(new int[0], 0));
        equal(0, TimelineRail.scrollTo(null, 0));
        equal(0, TimelineRail.clampIndex(-1, 3));
        equal(1, TimelineRail.clampIndex(1, 3));
        equal(2, TimelineRail.clampIndex(Integer.MAX_VALUE, 3));
        equal(0, TimelineRail.clampIndex(2, 0));
    }

    private static void dragAndStep() {
        TimelineRail.Selection selection = new TimelineRail.Selection();
        equal(false, selection.startDrag(7));
        equal(false, selection.step(1));
        selection.setCount(4);
        equal(false, selection.step(-1));
        equal(false, selection.step(2));
        equal(true, selection.startDrag(7));
        equal(false, selection.startDrag(8));
        equal(7, selection.pointer());
        equal(true, selection.dragTo(100, 100, 20));
        equal(false, selection.dragTo(100, 100, 20));
        selection.setFirstVisible(1);
        equal(3, selection.index());
        equal(false, selection.step(-1));
        equal(true, selection.stopDrag());
        equal(-1, selection.pointer());
        equal(false, selection.stopDrag());
        equal(false, selection.dragTo(0, 100, 20));
        equal(false, selection.step(1));
        equal(true, selection.step(-1));
        equal(true, selection.step(-1));
        equal(true, selection.step(1));
        equal(2, selection.index());
        selection.setFirstVisible(1);
        equal(1, selection.index());
        selection.setCount(1);
        equal(0, selection.index());
        equal(false, selection.canStep(1));
    }

    private static void bubbleLabels() {
        long atMs = Instant.parse("2026-12-05T01:00:00Z").toEpochMilli();
        List<NotebookTimeline.Item> items = List.of(
                new NotebookTimeline.Item(NotebookTimeline.Kind.NOTE, "n1", atMs),
                new NotebookTimeline.Item(NotebookTimeline.Kind.CHAT, "c1", atMs));
        ZoneId pacific = ZoneId.of("America/Los_Angeles");
        String dec4 = mediumDate(LocalDate.of(2026, 12, 4), Locale.US);
        String dec5 = mediumDate(LocalDate.of(2026, 12, 5), Locale.UK);
        equal(dec4 + " · Notes", TimelineRail.bubbleText(items, 0, pacific, Locale.US));
        equal(dec5 + " · Chats", TimelineRail.bubbleText(items, 1, ZoneOffset.UTC, Locale.UK));
        equal("Not measured", TimelineRail.bubbleText(List.of(), 0, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(items, -1, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(items, 2, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(null, 0, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(Collections.singletonList(null),
                0, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(
                List.of(new NotebookTimeline.Item(null, "unknown", atMs)), 0, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(items, 0, null, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(items, 0, pacific, null));
        equal("Conversaciones: " + dec4, TimelineRail.bubbleText(items, 1, pacific,
                Locale.US, "%2$s: %1$s", "Notas", "Conversaciones", "Sin datos"));
    }

    private static String mediumDate(LocalDate date, Locale locale) {
        return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale));
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
