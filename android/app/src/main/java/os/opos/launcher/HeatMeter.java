package os.opos.launcher;

/**
 * The phone heat meter in the masthead, from Android's thermal status (PowerManager 0..6:
 * none, light, moderate, severe, critical, emergency, shutdown). Host-testable; no Android
 * types. Cool (0–1) and warm (2) use ink; hot (3–6) uses error red.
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

    /**
     * The heat word for a status from {@code words}, ordered cool, warm, hot, very hot,
     * too hot. Unknown: "".
     */
    static String word(int status, String[] words) {
        switch (status) {
            case 0: case 1: return words[0];
            case 2: return words[1];
            case 3: return words[2];
            case 4: return words[3];
            case 5: case 6: return words[4];
            default: return "";
        }
    }
}
