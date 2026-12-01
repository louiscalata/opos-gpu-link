package os.opos.launcher;

/** Keeps a lane's animation angle stable while its work is paused. */
final class LaneFramePhase {
    private float value;
    private boolean paused;

    LaneFramePhase(float initialValue) {
        value = LaneFrameStroke.unit(initialValue);
    }

    float update(float runningValue, boolean isPaused) {
        float running = LaneFrameStroke.unit(runningValue);
        if (isPaused) {
            if (!paused) value = running;
            paused = true;
            return value;
        }
        if (paused) paused = false;
        value = running;
        return value;
    }

    float value() { return value; }
    boolean isPaused() { return paused; }
}
