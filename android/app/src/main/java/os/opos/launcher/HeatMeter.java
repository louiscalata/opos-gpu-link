package os.opos.launcher;

/**
 * The phone heat meter in the masthead, from Android's thermal status (PowerManager 0..6:
 * none, light, moderate, severe, critical, emergency, shutdown).
 * Cool (0–1) and warm (2) use ink; hot (3–6) uses error red.
 */
final class HeatMeter {
    private HeatMeter() {}

    /** A status Android actually reports; anything else hides the meter. */
    static boolean known(int status) { return status >= 0 && status <= 6; }

    /** The two ordinary, cool statuses. */
    static boolean cool(int status) { return status >= 0 && status <= 1; }

    /** Red only when Android reports hot or worse. */
    static boolean hot(int status) { return status >= 3 && status <= 6; }

    /** The same heat state uses the same palette tone in every layout and theme. */
    static UiPalette.Tone tone(int status) {
        if (hot(status)) return UiPalette.Tone.ERROR;
        return UiPalette.Tone.NEUTRAL;
    }

    /** The label format: "● Phone warm"; compact (cover screen) "● warm". */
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
