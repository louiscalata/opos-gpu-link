package os.opos.launcher;

/** Shared frame state and motion policy for answer cards and scoreboard rows. */
final class LaneFrameStroke {
    enum Kind { WAITING, ACTIVE, DONE, ERROR }

    static final float WAITING_WIDTH_DP = 0.5f;
    static final float ACTIVE_WIDTH_DP = 2f;
    static final float RESULT_WIDTH_DP = 1f;
    static final long TURN_MS = 2400L;

    final Kind kind;
    final String color;
    final float widthDp;
    final boolean paused;
    final boolean animate;
    final float phase;
    final float fill;

    private LaneFrameStroke(Kind kind, String color, float widthDp, boolean paused,
                            boolean animate, float phase, float fill) {
        this.kind = kind;
        this.color = color;
        this.widthDp = widthDp;
        this.paused = paused;
        this.animate = animate;
        this.phase = phase;
        this.fill = fill;
    }

    static LaneFrameStroke fromText(CharSequence state) {
        return fromText(state, false, false, 0f);
    }

    static LaneFrameStroke fromText(CharSequence state, boolean cablePaused,
                                    boolean reducedMotion, float phase) {
        return fromText(state, cablePaused, reducedMotion, phase, 1f);
    }

    static LaneFrameStroke fromText(CharSequence state, boolean cablePaused,
                                    boolean reducedMotion, float phase, float fill) {
        UiPalette.Tone tone = UiPalette.tone(state);
        if (tone == UiPalette.Tone.ERROR) {
            return new LaneFrameStroke(Kind.ERROR, UiPalette.ERROR_DARK,
                    RESULT_WIDTH_DP, false, false, 0f, 1f);
        }
        if (tone == UiPalette.Tone.OK) {
            return new LaneFrameStroke(Kind.DONE, UiPalette.OK_DARK,
                    RESULT_WIDTH_DP, false, false, 0f, 1f);
        }
        if (cablePaused && (WorkingIndicator.working(state)
                || UiPalette.tone(state) == UiPalette.Tone.PAUSED)) {
            return new LaneFrameStroke(Kind.ACTIVE, UiPalette.WHITE,
                    ACTIVE_WIDTH_DP, true, false, unit(phase), unit(fill));
        }
        if (UiPalette.tone(state) == UiPalette.Tone.PAUSED) {
            return new LaneFrameStroke(Kind.ACTIVE, UiPalette.WHITE,
                    ACTIVE_WIDTH_DP, true, false, unit(phase), unit(fill));
        }
        if (WorkingIndicator.working(state)) {
            return new LaneFrameStroke(Kind.ACTIVE, UiPalette.WHITE,
                    ACTIVE_WIDTH_DP, false, !reducedMotion, reducedMotion ? 0f : unit(phase),
                    reducedMotion ? 1f : unit(fill));
        }
        return new LaneFrameStroke(Kind.WAITING, UiPalette.STROKE,
                WAITING_WIDTH_DP, false, false, 0f, 1f);
    }

    static float unit(float value) {
        return value - (float) Math.floor(value);
    }

    static float phase(long elapsedMs) {
        return unit((elapsedMs % TURN_MS) / (float) TURN_MS);
    }
}
