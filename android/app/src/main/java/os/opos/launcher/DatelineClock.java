package os.opos.launcher;

import java.time.LocalDate;

/** Remembers which calendar day the masthead edition line shows. */
final class DatelineClock {
    private LocalDate shown;

    /** Records the day now on screen. */
    void shown(LocalDate day) {
        shown = day;
    }

    /** True when the device's day differs from the one on screen, in either direction. */
    boolean stale(LocalDate today) {
        return shown != null && !shown.equals(today);
    }
}
