package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

/** The edition line follows the device's calendar day: midnight, resume, clock and zone changes. */
public final class DatelineClockTest {
    public static void main(String[] args) throws Exception {
        LocalDate friday = LocalDate.of(2026, 12, 4);
        LocalDate saturday = LocalDate.of(2026, 12, 5);

        DatelineClock clock = new DatelineClock();
        check(!clock.stale(friday), "nothing is stale before the first draw");

        clock.shown(friday);
        check(!clock.stale(friday), "same day is not stale");
        check(clock.stale(saturday), "the next day is stale");
        equal("SAT 5 DEC 2026 \u00b7 PHONE + PC GPU EDITION", Dateline.format(saturday, "PC"));

        clock.shown(saturday);
        check(!clock.stale(saturday), "redrawing records the new day");
        check(clock.stale(friday), "the clock set back is stale");
        check(clock.stale(LocalDate.of(2027, 1, 1)), "a new year is stale");

        wiring();
        System.out.println("DatelineClockTest: OK");
    }

    /** MainActivity must keep refreshing on resume and on every clock broadcast, within start/stop. */
    private static void wiring() throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String resume = between(source, "protected void onResume()", "public void onWindowFocusChanged");
        require(resume, "refreshEditionDate()");

        String start = between(source, "protected void onStart()", "static boolean isResumed()");
        require(start, "Intent.ACTION_DATE_CHANGED");
        require(start, "Intent.ACTION_TIME_CHANGED");
        require(start, "Intent.ACTION_TIMEZONE_CHANGED");
        require(start, "registerReceiver(dayReceiver");

        String stop = between(source, "protected void onStop()", "handler.removeCallbacks(poll)");
        require(stop, "unregisterReceiver(dayReceiver)");

        String receiver = between(source, "private final BroadcastReceiver dayReceiver",
                "private TextView cableBannerTitle");
        require(receiver, "refreshEditionDate()");

        String refresh = between(source, "private void refreshEditionDate()", "\n    }\n");
        require(refresh, "datelineClock.stale(LocalDate.now())");
        require(refresh, "pcLabelled(dateline, editionLabel())");
        require(refresh, "pcLabelled(frontDateline, editionLabel())");
        String label = between(source, "private String editionLabel()", "\n    }\n");
        require(label, "datelineClock.shown(date)");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        if (from < 0) throw new AssertionError("missing: " + start);
        int to = source.indexOf(end, from + start.length());
        if (to < 0) throw new AssertionError("missing end: " + end);
        return source.substring(from, to);
    }

    private static void require(String text, String expected) {
        if (!text.contains(expected)) throw new AssertionError("missing: " + expected);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
