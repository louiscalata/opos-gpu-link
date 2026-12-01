package os.opos.launcher;

/** Shared stroke state for answer cards and scoreboard rows. */
final class LaneFrameStroke {
    enum Kind { WAITING, ACTIVE, DONE, ERROR, STOPPED }

    static final float WAITING_WIDTH_DP = FrameStatePolicy.QUEUED_WIDTH_DP;
    static final float ACTIVE_WIDTH_DP = FrameStatePolicy.ANSWERING_WIDTH_DP;
    static final float RESULT_WIDTH_DP = FrameStatePolicy.RESULT_WIDTH_DP;
    static final long BREATH_PERIOD_MS = FrameStatePolicy.BREATH_PERIOD_MS;
    static final float MARK_SIZE_TEXT_RATIO = 0.72f;
    static final float MARK_SIZE_STROKE_RATIO = 3f;

    final Kind kind;
    final String color;
    final float widthDp;
    final boolean paused;
    final boolean animate;
    final int alpha;

    private LaneFrameStroke(Kind kind, String color, float widthDp, boolean paused,
                            boolean animate, int alpha) {
        this.kind = kind;
        this.color = color;
        this.widthDp = widthDp;
        this.paused = paused;
        this.animate = animate;
        this.alpha = alpha;
    }

    static LaneFrameStroke fromText(CharSequence state) { return fromText(state, false, false, 0L); }

    static LaneFrameStroke fromText(CharSequence state, boolean cablePaused,
                                    boolean reducedMotion, long elapsedMs) {
        if ("Stopped".contentEquals(state == null ? "" : state)) {
            return new LaneFrameStroke(Kind.STOPPED, UiPalette.STROKE, RESULT_WIDTH_DP,
                    false, false, 255);
        }
        UiPalette.Tone tone = UiPalette.tone(state);
        if (tone == UiPalette.Tone.ERROR) return new LaneFrameStroke(Kind.ERROR,
                UiPalette.ERROR_DARK, RESULT_WIDTH_DP, false, false, 255);
        if (tone == UiPalette.Tone.OK) return new LaneFrameStroke(Kind.DONE,
                UiPalette.OK_DARK, RESULT_WIDTH_DP, false, false, 255);
        if (cablePaused && (WorkingIndicator.working(state) || tone == UiPalette.Tone.PAUSED)) {
            return new LaneFrameStroke(Kind.ACTIVE, UiPalette.WHITE, ACTIVE_WIDTH_DP,
                    true, false, 255);
        }
        if (WorkingIndicator.working(state) || WorkingIndicator.preparing(state)) return new LaneFrameStroke(Kind.ACTIVE,
                UiPalette.WHITE, ACTIVE_WIDTH_DP, false, !reducedMotion,
                reducedMotion ? FrameStatePolicy.ANSWERING_MAX_ALPHA
                        : FrameStatePolicy.breathingAlpha(elapsedMs));
        return new LaneFrameStroke(Kind.WAITING, UiPalette.STROKE, WAITING_WIDTH_DP,
                false, false, FrameStatePolicy.QUEUED_ALPHA);
    }
}
