package os.opos.launcher;

import android.graphics.Color;
import android.widget.TextView;

/**
 * The phone heat meter in the masthead, from Android's thermal status (PowerManager 0..6:
 * none, light, moderate, severe, critical, emergency, shutdown).
 * Cool (0–1) and warm (2) are ink text; hot (3–6) is paper text on an ink chip.
 */
final class HeatMeter {
    private HeatMeter() {}

    /** A status Android actually reports; anything else hides the meter. */
    static boolean known(int status) { return status >= 0 && status <= 6; }

    /** Android reports hot or worse. */
    static boolean hot(int status) { return status >= 3 && status <= 6; }

    static void applyColors(TextView meter, int status, UiPalette palette) {
        boolean hot = hot(status);
        int ink = UiPalette.argb(palette.ink());
        meter.setTextColor(hot ? UiPalette.argb(palette.paper()) : ink);
        meter.setBackgroundColor(hot ? ink : Color.TRANSPARENT);
    }

    static int label(boolean compact) {
        return compact ? R.string.heat_label_compact : R.string.heat_label;
    }

    static int word(int status) {
        switch (status) {
            case 0: case 1: return R.string.heat_cool;
            case 2: return R.string.heat_warm;
            case 3: return R.string.heat_hot;
            case 4: return R.string.heat_very_hot;
            case 5: case 6: return R.string.heat_too_hot;
            default: return 0;
        }
    }
}
