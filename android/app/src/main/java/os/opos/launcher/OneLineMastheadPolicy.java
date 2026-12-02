package os.opos.launcher;

/** Pure compact masthead formatting and size decisions. */
final class OneLineMastheadPolicy {
    static final int HEIGHT_DP = 48;
    static final int LARGE_FONT_HEIGHT_DP = 56;

    private OneLineMastheadPolicy() {}

    static int heightDp(float fontScale) {
        return fontScale >= 1.5f ? LARGE_FONT_HEIGHT_DP : HEIGHT_DP;
    }

    static String heat(String device, String temperature) {
        return temperature == null || temperature.isEmpty()
                ? "" : "● " + device + " " + temperature;
    }
}
