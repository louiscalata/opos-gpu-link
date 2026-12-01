package os.opos.launcher;

/** Frame appearance derived from the existing lane state. */
final class LaneFrameStroke {
    enum Kind { WAITING, ACTIVE, DONE, ERROR }

    static final float WAITING_WIDTH_DP = 0.5f;
    static final float ACTIVE_WIDTH_DP = 2f;
    static final float RESULT_WIDTH_DP = 1f;

    final Kind kind;
    final String color;
    final float widthDp;
    final boolean pulse;

    private LaneFrameStroke(Kind kind, String color, float widthDp, boolean pulse) {
        this.kind = kind;
        this.color = color;
        this.widthDp = widthDp;
        this.pulse = pulse;
    }

    static LaneFrameStroke fromText(CharSequence state) {
        UiPalette.Tone tone = UiPalette.tone(state);
        if (tone == UiPalette.Tone.ERROR) {
            return new LaneFrameStroke(Kind.ERROR, UiPalette.ERROR_DARK,
                    RESULT_WIDTH_DP, false);
        }
        if (tone == UiPalette.Tone.OK) {
            return new LaneFrameStroke(Kind.DONE, UiPalette.OK_DARK,
                    RESULT_WIDTH_DP, false);
        }
        if (WorkingIndicator.working(state)) {
            return new LaneFrameStroke(Kind.ACTIVE, UiPalette.WHITE,
                    ACTIVE_WIDTH_DP, true);
        }
        return new LaneFrameStroke(Kind.WAITING, UiPalette.STROKE,
                WAITING_WIDTH_DP, false);
    }
}
