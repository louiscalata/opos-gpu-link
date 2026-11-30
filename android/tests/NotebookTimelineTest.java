package os.opos.launcher;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class NotebookTimelineTest {
    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final int COVER_TRACK_PX = 600;
    private static final int INNER_TRACK_PX = 2300;
    private static final int COVER_GAP_PX = NotebookTimeline.hitPx(0, 2.0f);
    private static final int INNER_GAP_PX = NotebookTimeline.hitPx(0, 2.625f);

    public static void main(String[] args) {
        ordering();
        tapAndDrag();
        yAtRoundTrips();
        hitArea();
        dayTicks();
        monthTicksThinned();
        localDay();
        singleItem();
        emptyNotebook();
        System.out.println("NotebookTimelineTest: OK");
    }

    private static void ordering() {
        List<NotebookTimeline.Item> merged = NotebookTimeline.merge(
                Arrays.asList(note("n1", 100), note("n2", 300)),
                Arrays.asList(chat("c1", 200), chat("c2", 300)));
        List<String> ids = new ArrayList<>();
        for (NotebookTimeline.Item item : merged) ids.add(item.id);
        equal(Arrays.asList("n2", "c2", "c1", "n1"), ids);
        equal(NotebookTimeline.Kind.CHAT, merged.get(2).kind);
    }

    private static void tapAndDrag() {
        equal(0, NotebookTimeline.indexAt(-40, 500, 5));
        equal(0, NotebookTimeline.indexAt(0, 500, 5));
        equal(0, NotebookTimeline.indexAt(99, 500, 5));
        equal(1, NotebookTimeline.indexAt(100, 500, 5));
        equal(4, NotebookTimeline.indexAt(499, 500, 5));
        equal(4, NotebookTimeline.indexAt(500, 500, 5));
        equal(4, NotebookTimeline.indexAt(900, 500, 5));
        int previous = 0;
        for (int y = -50; y <= 550; y += 7) {
            int index = NotebookTimeline.indexAt(y, 500, 5);
            check(index >= previous);
            previous = index;
        }
        equal(4, previous);
        for (int i = 0; i < 5; i++) {
            equal(i, NotebookTimeline.indexAt(NotebookTimeline.yAt(i, 500, 5), 500, 5));
        }
    }

    private static void hitArea() {
        equal(96, COVER_GAP_PX);
        equal(126, INNER_GAP_PX);
        equal(200, NotebookTimeline.hitPx(200, 2.0f));
    }

    private static void yAtRoundTrips() {
        equal(0, NotebookTimeline.yAt(0, 5, 3));
        equal(2, NotebookTimeline.yAt(1, 5, 3));
        equal(4, NotebookTimeline.yAt(2, 5, 3));
        equal(5, NotebookTimeline.yAt(3, 5, 3));
        equal(0, NotebookTimeline.yAt(1, 0, 3));
        equal(0, NotebookTimeline.yAt(1, 5, 0));
        for (int count = 1; count <= 40; count++) {
            for (int height = count; height <= 80; height++) {
                for (int index = 0; index < count; index++) {
                    int y = NotebookTimeline.yAt(index, height, count);
                    equal(index, NotebookTimeline.indexAt(y, height, count));
                    check(y >= 0 && y < height);
                }
            }
        }
        int largeHeight = Integer.MAX_VALUE;
        int largeCount = 1_000_003;
        for (int index : new int[] {0, 1, 500_001, 1_000_002}) {
            equal(index, NotebookTimeline.indexAt(
                    NotebookTimeline.yAt(index, largeHeight, largeCount),
                    largeHeight, largeCount));
        }
        equal(2, NotebookTimeline.indexAt(
                NotebookTimeline.yAt(2, COVER_TRACK_PX, 5), COVER_TRACK_PX, 5));
    }

    /** Ten days fit as day ticks on the inner screen, but only as one month tick on the cover. */
    private static void dayTicks() {
        List<NotebookTimeline.Item> items = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            items.add(note("d" + i, at(2026, 11, 28 - i, 12)));
        }
        List<NotebookTimeline.Tick> inner =
                NotebookTimeline.ticks(items, UTC, INNER_TRACK_PX, INNER_GAP_PX);
        equal(10, inner.size());
        equal("28 NOV", inner.get(0).label);
        equal("19 NOV", inner.get(9).label);
        equal(9, inner.get(9).index);
        spaced(inner, INNER_GAP_PX, INNER_TRACK_PX);

        List<NotebookTimeline.Tick> cover =
                NotebookTimeline.ticks(items, UTC, COVER_TRACK_PX, COVER_GAP_PX);
        equal(1, cover.size());
        equal("NOV 2026", cover.get(0).label);
        equal(0, cover.get(0).yPx);
    }

    private static void monthTicksThinned() {
        List<NotebookTimeline.Item> items = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            items.add(chat("m" + i, at(2026 - i / 12, 12 - i % 12, 1, 12)));
        }
        List<NotebookTimeline.Tick> cover =
                NotebookTimeline.ticks(items, UTC, COVER_TRACK_PX, COVER_GAP_PX);
        List<NotebookTimeline.Tick> inner =
                NotebookTimeline.ticks(items, UTC, INNER_TRACK_PX, INNER_GAP_PX);
        equal(6, cover.size());
        equal(12, inner.size());
        equal("DEC 2026", cover.get(0).label);
        equal("AUG 2026", cover.get(1).label);
        equal(4, cover.get(1).index);
        spaced(cover, COVER_GAP_PX, COVER_TRACK_PX);
        spaced(inner, INNER_GAP_PX, INNER_TRACK_PX);
    }

    /** Ticks follow the phone's own calendar day, not UTC. */
    private static void localDay() {
        List<NotebookTimeline.Item> items =
                Collections.singletonList(note("late", at(2026, 11, 28, 2)));
        equal("27 NOV", NotebookTimeline.ticks(items, ZoneId.of("America/Los_Angeles"),
                INNER_TRACK_PX, INNER_GAP_PX).get(0).label);
        equal("28 NOV", NotebookTimeline.ticks(items, UTC,
                INNER_TRACK_PX, INNER_GAP_PX).get(0).label);
    }

    private static void singleItem() {
        List<NotebookTimeline.Item> items = Collections.singletonList(chat("only", at(2026, 3, 5, 9)));
        equal(0, NotebookTimeline.indexAt(-1, COVER_TRACK_PX, 1));
        equal(0, NotebookTimeline.indexAt(COVER_TRACK_PX / 2f, COVER_TRACK_PX, 1));
        equal(0, NotebookTimeline.indexAt(COVER_TRACK_PX + 1, COVER_TRACK_PX, 1));
        List<NotebookTimeline.Tick> ticks =
                NotebookTimeline.ticks(items, UTC, COVER_TRACK_PX, COVER_GAP_PX);
        equal(1, ticks.size());
        equal("5 MAR", ticks.get(0).label);
        equal(0, ticks.get(0).index);
    }

    private static void emptyNotebook() {
        List<NotebookTimeline.Item> none = Collections.emptyList();
        equal(0, NotebookTimeline.merge(none, none).size());
        equal(-1, NotebookTimeline.indexAt(10, COVER_TRACK_PX, 0));
        equal(0, NotebookTimeline.ticks(none, UTC, COVER_TRACK_PX, COVER_GAP_PX).size());
    }

    private static void spaced(List<NotebookTimeline.Tick> ticks, int gapPx, int trackPx) {
        for (int i = 0; i < ticks.size(); i++) {
            check(ticks.get(i).yPx >= 0 && ticks.get(i).yPx < trackPx);
            if (i > 0) check(ticks.get(i).yPx - ticks.get(i - 1).yPx >= gapPx);
        }
    }

    private static long at(int year, int month, int day, int hour) {
        return ZonedDateTime.of(year, month, day, hour, 0, 0, 0, UTC).toInstant().toEpochMilli();
    }

    private static NotebookTimeline.Item note(String id, long atMs) {
        return new NotebookTimeline.Item(NotebookTimeline.Kind.NOTE, id, atMs);
    }

    private static NotebookTimeline.Item chat(String id, long atMs) {
        return new NotebookTimeline.Item(NotebookTimeline.Kind.CHAT, id, atMs);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
