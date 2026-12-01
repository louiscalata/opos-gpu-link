package os.opos.launcher;

public final class FrameStatePolicyTest {
    public static void main(String[] args) {
        eq(FrameStatePolicy.Style.DIM_GRAY, resolve(FrameStatePolicy.State.QUEUED, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.GREEN, resolve(FrameStatePolicy.State.DONE, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.RED, resolve(FrameStatePolicy.State.ERROR, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.WHITE, resolve(FrameStatePolicy.State.CONNECTED, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.DASHED, resolve(FrameStatePolicy.State.PAUSED, false, false, 0, 0).style);

        FrameStatePolicy.Frame active = resolve(FrameStatePolicy.State.ANSWERING, false, false, 600, 0);
        eq(FrameStatePolicy.Style.SPLIT, active.style);
        check(active.animated);
        near(0.60f, active.whiteShare);
        near(90f, active.phaseDegrees);
        FrameStatePolicy.Frame frozen = resolve(FrameStatePolicy.State.ANSWERING, false, true, 4000, 91.5f);
        check(!frozen.animated);
        near(91.5f, frozen.phaseDegrees);
        FrameStatePolicy.Frame reduced = resolve(FrameStatePolicy.State.ANSWERING, true, false, 900, 0);
        check(!reduced.animated);
        near(0f, reduced.phaseDegrees);
        System.out.println("FrameStatePolicyTest: OK");
    }

    private static FrameStatePolicy.Frame resolve(FrameStatePolicy.State state,
            boolean reduced, boolean paused, long elapsed, float frozen) {
        return FrameStatePolicy.resolve(state, reduced, paused, elapsed, frozen);
    }

    private static void near(float expected, float actual) {
        if (Math.abs(expected - actual) > 0.001f) throw new AssertionError(expected + " != " + actual);
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
