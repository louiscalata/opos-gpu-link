package os.opos.launcher;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

public final class TimelineRailTest {
    public static void main(String[] args) {
        thumbPosition();
        touchPosition();
        roundTrips();
        rowOffsets();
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
    }

    private static void roundTrips() {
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
    }

    private static void bubbleLabels() {
        long atMs = Instant.parse("2026-12-05T01:00:00Z").toEpochMilli();
        List<NotebookTimeline.Item> items = List.of(
                new NotebookTimeline.Item(NotebookTimeline.Kind.NOTE, "n1", atMs),
                new NotebookTimeline.Item(NotebookTimeline.Kind.CHAT, "c1", atMs));
        ZoneId pacific = ZoneId.of("America/Los_Angeles");
        equal("Dec 4, 2026 · Notes", TimelineRail.bubbleText(items, 0, pacific, Locale.US));
        equal("5 Dec 2026 · Chats", TimelineRail.bubbleText(items, 1, ZoneOffset.UTC, Locale.UK));
        equal("Not measured", TimelineRail.bubbleText(List.of(), 0, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(items, -1, pacific, Locale.US));
        equal("Not measured", TimelineRail.bubbleText(items, 2, pacific, Locale.US));
        equal("Conversaciones: Dec 4, 2026", TimelineRail.bubbleText(items, 1, pacific,
                Locale.US, "%2$s: %1$s", "Notas", "Conversaciones", "Sin datos"));
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
