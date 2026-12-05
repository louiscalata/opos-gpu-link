package os.opos.launcher;

import java.time.LocalDate;

/** Remembers which calendar day the masthead edition line shows. */
final class DatelineClock {
    /** System broadcasts after which the calendar day on screen may be wrong. */
    static final String[] CHANGE_ACTIONS = {
        "android.intent.action.DATE_CHANGED",
        "android.intent.action.TIME_SET",
        "android.intent.action.TIMEZONE_CHANGED",
    };

    private LocalDate shown;

    /** Records a drawn edition line. With several lines drawn separately the oldest day is kept. */
    void drawn(LocalDate day) {
        if (shown == null || day.isBefore(shown)) shown = day;
    }

    /** Records that every edition line was redrawn for this day. */
    void redrawn(LocalDate day) {
        shown = day;
    }

    /** True when the device day differs from the day drawn, in either direction. */
    boolean stale(LocalDate day) {
        return shown != null && !shown.equals(day);
    }
}
