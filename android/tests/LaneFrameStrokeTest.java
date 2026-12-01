package os.opos.launcher;

public final class LaneFrameStrokeTest {
    public static void main(String[] args) {
        LaneFrameStroke waiting = LaneFrameStroke.fromText("Queued");
        equal(LaneFrameStroke.Kind.WAITING, waiting.kind);
        equal(UiPalette.STROKE, waiting.color);
        equal(LaneFrameStroke.WAITING_WIDTH_DP, waiting.widthDp);
        check(!waiting.pulse);

        LaneFrameStroke active = LaneFrameStroke.fromText("Streaming…");
        equal(LaneFrameStroke.Kind.ACTIVE, active.kind);
        equal(UiPalette.WHITE, active.color);
        equal(2f, active.widthDp);
        check(active.pulse);

        LaneFrameStroke done = LaneFrameStroke.fromText("Done · 1.2 s");
        equal(LaneFrameStroke.Kind.DONE, done.kind);
        equal(UiPalette.OK_DARK, done.color);
        check(!done.pulse);

        LaneFrameStroke failed = LaneFrameStroke.fromText("Failed: unavailable");
        equal(LaneFrameStroke.Kind.ERROR, failed.kind);
        equal(UiPalette.ERROR_DARK, failed.color);
        check(!failed.pulse);

        equal(LaneFrameStroke.Kind.WAITING,
                LaneFrameStroke.fromText("Paused · waiting").kind);
        equal(LaneFrameStroke.Kind.WAITING, LaneFrameStroke.fromText("Stopped").kind);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError("Expected true");
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but got " + actual);
        }
    }
}
