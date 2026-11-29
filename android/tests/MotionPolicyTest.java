package os.opos.launcher;

public final class MotionPolicyTest {
    public static void main(String[] args) {
        // Motion is on only with animators enabled, both scales above 0 and no accessibility switch.
        check(!MotionPolicy.motionOff(1f, 1f, false, true));
        check(!MotionPolicy.motionOff(0.5f, 2f, false, true));
        check(MotionPolicy.motionOff(0f, 1f, false, true));
        check(MotionPolicy.motionOff(1f, 0f, false, true));
        check(MotionPolicy.motionOff(1f, 1f, true, true));
        check(MotionPolicy.motionOff(1f, 1f, false, false));
        check(MotionPolicy.motionOff(Float.NaN, 1f, false, true));

        // Every kind stays inside the short, calm band; motion off is instant.
        for (MotionPolicy.Kind kind : MotionPolicy.Kind.values()) {
            long ms = MotionPolicy.durationMs(kind, false);
            check(ms >= MotionPolicy.MIN_MS && ms <= MotionPolicy.MAX_MS);
            equal(0, MotionPolicy.durationMs(kind, true));
        }
        check(MotionPolicy.durationMs(MotionPolicy.Kind.COLLAPSE, false)
                <= MotionPolicy.durationMs(MotionPolicy.Kind.EXPAND, false));
        check(LaneCardLayout.GROW_MS == MotionPolicy.Kind.GROW.ms);

        // Containers animate layout changes unless motion is off or views inside them are
        // rebuilt each refresh.
        check(MotionPolicy.animateLayout(false, false));
        check(!MotionPolicy.animateLayout(true, false));
        check(!MotionPolicy.animateLayout(false, true));
        check(!MotionPolicy.animateLayout(true, true));

        // Handler delays follow the developer-options scale by hand.
        equal(180, MotionPolicy.wallClockMs(180, 1f));
        equal(90, MotionPolicy.wallClockMs(180, 0.5f));
        equal(1800, MotionPolicy.wallClockMs(180, 10f));
        equal(1800, MotionPolicy.wallClockMs(180, 50f));
        equal(0, MotionPolicy.wallClockMs(180, 0f));
        equal(0, MotionPolicy.wallClockMs(0, 1f));
        equal(180, MotionPolicy.wallClockMs(180, Float.NaN));

        // A state line fades only on a change of kind, not on each word or second.
        String waiting = MotionPolicy.stateKind(UiPalette.tone("Waiting for the model"), false);
        String working = MotionPolicy.stateKind(UiPalette.tone("Answering"), true);
        String done = MotionPolicy.stateKind(UiPalette.tone("Done · 12 s"), false);
        String doneLater = MotionPolicy.stateKind(UiPalette.tone("Done · 13 s"), false);
        String paused = MotionPolicy.stateKind(UiPalette.tone("Paused"), false);
        String stopped = MotionPolicy.stateKind(UiPalette.tone("Stopped"), false);
        check(MotionPolicy.fadeOnStateChange(waiting, working, false));
        check(MotionPolicy.fadeOnStateChange(working, done, false));
        check(MotionPolicy.fadeOnStateChange(working, paused, false));
        check(MotionPolicy.fadeOnStateChange(paused, working, false));
        check(MotionPolicy.fadeOnStateChange(working, stopped, false));
        check(!MotionPolicy.fadeOnStateChange(done, doneLater, false));
        check(!MotionPolicy.fadeOnStateChange(working, working, false));
        check(!MotionPolicy.fadeOnStateChange("", working, false));
        check(!MotionPolicy.fadeOnStateChange(null, working, false));
        check(!MotionPolicy.fadeOnStateChange(working, done, true));
        equal("NEUTRAL", MotionPolicy.stateKind(null, false));

        // The focus editor's progress: black scrim to 60 %, page to 0.97, card opaque by half.
        near(0f, MotionPolicy.scrimAlpha(0f));
        near(0.6f, MotionPolicy.scrimAlpha(1f));
        near(0.6f, MotionPolicy.scrimAlpha(2f));
        near(1f, MotionPolicy.pageScale(0f));
        near(0.97f, MotionPolicy.pageScale(1f));
        near(0f, MotionPolicy.cardAlpha(0f));
        near(1f, MotionPolicy.cardAlpha(0.5f));
        near(1f, MotionPolicy.cardAlpha(1f));
        near(5f, MotionPolicy.lerp(0f, 10f, 0.5f));
        System.out.println("MotionPolicyTest: OK");
    }

    private static void near(float expected, float actual) {
        if (Math.abs(expected - actual) > 0.0001f) throw new AssertionError(expected + " != " + actual);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(long expected, long actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
