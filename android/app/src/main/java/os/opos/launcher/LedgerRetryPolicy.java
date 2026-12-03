package os.opos.launcher;

final class LedgerRetryPolicy {
    private LedgerRetryPolicy() {}

    static boolean show(DeviceProfile.Kind panel, boolean coverMode, boolean cardVisible,
                        boolean answerDisplayable, boolean retryVisible, boolean stopped) {
        boolean inner = panel == DeviceProfile.Kind.FOLD8_INNER || panel == DeviceProfile.Kind.FLIP6_INNER;
        return retryVisible && ((inner && stopped)
                || (!cardVisible
                && (coverMode || panel == DeviceProfile.Kind.FOLD8_OUTER || !answerDisplayable)));
    }

    static int width(float contentWidth, float labelWidth, float gap, float density) {
        return (int) Math.ceil(Math.max(48f * density,
                Math.min(labelWidth + 2 * gap, contentWidth * .45f)));
    }

    static float textOffset(int retryWidth, float gap) {
        return retryWidth == 0 ? 0 : retryWidth + gap;
    }
}
