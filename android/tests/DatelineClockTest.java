package os.opos.launcher;

import java.time.LocalDate;

/** The edition line follows the device's calendar day: midnight, clock set back, new year. */
public final class DatelineClockTest {
    public static void main(String[] args) {
        LocalDate friday = LocalDate.of(2026, 12, 4);
        LocalDate saturday = LocalDate.of(2026, 12, 5);

        DatelineClock clock = new DatelineClock();
        check(!clock.stale(friday), "nothing is stale before the first draw");

        clock.drawn(friday);
        check(!clock.stale(friday), "same day is not stale");
        check(clock.stale(saturday), "the next day is stale");
        equal("SAT 5 DEC 2026 \u00b7 PHONE + PC GPU EDITION", Dateline.format(saturday, "PC"));

        clock.redrawn(saturday);
        check(!clock.stale(saturday), "redrawing records the new day");
        check(clock.stale(friday), "the clock set back is stale");
        check(clock.stale(LocalDate.of(2027, 1, 1)), "a new year is stale");

        // Two lines drawn on either side of midnight leave the clock on the older day, so the
        // next check redraws both.
        DatelineClock straddle = new DatelineClock();
        straddle.drawn(friday);
        straddle.drawn(saturday);
        check(straddle.stale(saturday), "the older drawn day wins");
        straddle.redrawn(saturday);
        check(!straddle.stale(saturday), "one redraw settles both lines");

        // The clock set back between two lines leaves them disagreeing, even on the older day.
        DatelineClock backward = new DatelineClock();
        backward.drawn(saturday);
        backward.drawn(friday);
        check(backward.stale(friday), "lines drawn on different days stay stale");
        backward.redrawn(friday);
        check(!backward.stale(friday), "a redraw settles lines that disagreed");

        equal("android.intent.action.DATE_CHANGED,android.intent.action.TIME_SET,"
                + "android.intent.action.TIMEZONE_CHANGED", String.join(",", DatelineClock.CHANGE_ACTIONS));
        System.out.println("DatelineClockTest: OK");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
