package os.opos.launcher;

/** Maps a stop's runtime state to its frame appearance and motion. */
final class FrameStatePolicy {
    enum State { QUEUED, ANSWERING, DONE, ERROR, PAUSED, CONNECTED }
    enum Style { DIM_GRAY, WHITE, SPLIT, GREEN, RED, DASHED }

    static final long SPIN_PERIOD_MS = LaneFrameStroke.TURN_MS;
    static final float WHITE_SHARE = 0.60f;

    static final class Frame {
        final Style style;
        final float whiteShare;
        final float phaseDegrees;
        final boolean animated;
        final String mark;
        final String accessibilityState;

        private Frame(Style style, float whiteShare, float phaseDegrees, boolean animated,
                      String mark, String accessibilityState) {
            this.style = style;
            this.whiteShare = whiteShare;
            this.phaseDegrees = phaseDegrees;
            this.animated = animated;
            this.mark = mark;
            this.accessibilityState = accessibilityState;
        }
    }

    private FrameStatePolicy() {}

    static Frame resolve(State state, boolean reducedMotion, boolean paused,
                         long elapsedMs, float frozenPhaseDegrees) {
        if (state == State.ERROR) return new Frame(Style.RED, 0f, 0f, false, "✕", "error");
        if (state == State.DONE) return new Frame(Style.GREEN, 0f, 0f, false, "✓", "done");
        if (state == State.QUEUED) return new Frame(Style.DIM_GRAY, 0f, 0f, false, "", "");
        if (state == State.PAUSED) return new Frame(Style.DASHED, 0f, 0f, false, "", "");
        if (state == State.CONNECTED) return new Frame(Style.WHITE, 1f, 0f, false, "", "");
        if (paused) return new Frame(Style.SPLIT, WHITE_SHARE,
                normalize(frozenPhaseDegrees), false, "‖", "paused");
        if (state == State.ANSWERING && reducedMotion) {
            return new Frame(Style.SPLIT, WHITE_SHARE, 0f, false, "", "");
        }
        if (state == State.ANSWERING) {
            float phase = phaseDegrees(elapsedMs);
            return new Frame(Style.SPLIT, WHITE_SHARE, phase, true, "", "");
        }
        return new Frame(Style.WHITE, 1f, 0f, false, "", "");
    }

    static float phaseDegrees(long elapsedMs) {
        return Math.floorMod(elapsedMs, SPIN_PERIOD_MS) * (360f / SPIN_PERIOD_MS);
    }

    static State laneState(ScoreboardLedger.State state) {
        switch (state) {
            case DONE: return State.DONE;
            case FAILED: return State.ERROR;
            case WORKING:
            case PAUSED: return State.ANSWERING;
            default: return State.QUEUED;
        }
    }

    private static float normalize(float value) {
        float result = value % 360f;
        return result < 0 ? result + 360f : result;
    }
}
