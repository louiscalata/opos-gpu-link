package os.opos.launcher;

/** Maps runtime state to a frame appearance and breathing opacity. */
final class FrameStatePolicy {
    enum State { QUEUED, ANSWERING, DONE, ERROR, PAUSED, STOPPED, CONNECTED, STALE }
    enum Style { DIM_GRAY, NEUTRAL, WHITE, ACTIVE, GREEN, RED, DASHED }

    static final long BREATH_PERIOD_MS = 2800L;
    static final float QUEUED_WIDTH_DP = 0.75f;
    static final float ANSWERING_WIDTH_DP = 1.5f;
    static final float CONNECTED_WIDTH_DP = 1f;
    static final float RESULT_WIDTH_DP = 1f;
    static final int QUEUED_ALPHA = 128;
    static final int ANSWERING_MIN_ALPHA = 128;
    static final int ANSWERING_MAX_ALPHA = 242;

    static final class Frame {
        final Style style;
        final int alpha;
        final boolean animated;
        final String mark;
        final String accessibilityState;

        private Frame(Style style, int alpha, boolean animated, String mark,
                      String accessibilityState) {
            this.style = style;
            this.alpha = alpha;
            this.animated = animated;
            this.mark = mark;
            this.accessibilityState = accessibilityState;
        }
    }

    private FrameStatePolicy() {}

    static Frame resolve(State state, boolean reducedMotion, boolean paused,
                         long elapsedMs, float ignored) {
        if (state == State.ERROR) return new Frame(Style.RED, 255, false, "✕", "error");
        if (state == State.DONE) return new Frame(Style.GREEN, 255, false, "✓", "done");
        if (state == State.STALE) return new Frame(Style.NEUTRAL, 255, false, "", "");
        if (state == State.STOPPED) return new Frame(Style.NEUTRAL, 255, false, "", "stopped");
        if (state == State.QUEUED) return new Frame(Style.DIM_GRAY, 255, false, "", "");
        if (state == State.PAUSED || paused) return new Frame(Style.DASHED, 255, false, "‖", "paused");
        if (state == State.ANSWERING) {
            int alpha = reducedMotion ? ANSWERING_MAX_ALPHA : breathingAlpha(elapsedMs);
            return new Frame(Style.ACTIVE, alpha, !reducedMotion, "", UiStrings.answering);
        }
        return new Frame(Style.WHITE, 255, false, "", "");
    }

    static Style queuedEdge(Frame frame, boolean retried) {
        return frame.style == Style.DIM_GRAY ? (retried ? Style.DIM_GRAY : Style.GREEN) : null;
    }

    static int breathingAlpha(long elapsedMs) {
        double phase = Math.floorMod(elapsedMs, BREATH_PERIOD_MS) / (double) BREATH_PERIOD_MS;
        double eased = (1d - Math.cos(phase * Math.PI * 2d)) / 2d;
        return Math.round(ANSWERING_MAX_ALPHA
                - (ANSWERING_MAX_ALPHA - ANSWERING_MIN_ALPHA) * (float) eased);
    }

    static State laneState(ScoreboardLedger.State state) {
        switch (state) {
            case DONE: return State.DONE;
            case FAILED: return State.ERROR;
            case WARMING:
            case WORKING: return State.ANSWERING;
            case PAUSED: return State.PAUSED;
            case STOPPED: return State.STOPPED;
            default: return State.QUEUED;
        }
    }
}
