package os.opos.launcher;

public final class LaneFrameStrokeTest {
    public static void main(String[] args) {
        LaneFrameStroke waiting = LaneFrameStroke.fromText("Queued");
        equal(LaneFrameStroke.Kind.WAITING, waiting.kind);
        equal(UiPalette.STROKE, waiting.color);
        equal(LaneFrameStroke.WAITING_WIDTH_DP, waiting.widthDp);
        check(!waiting.animate);
        equal(128, waiting.alpha);

        LaneFrameStroke active = LaneFrameStroke.fromText("Streaming…");
        equal(LaneFrameStroke.Kind.ACTIVE, active.kind);
        equal(UiPalette.WHITE, active.color);
        equal(1.5f, active.widthDp);
        check(active.animate);
        check(!active.paused);
        LaneFrameStroke warming = LaneFrameStroke.fromText("Loading model");
        equal(LaneFrameStroke.Kind.ACTIVE, warming.kind);
        equal(active.widthDp, warming.widthDp);
        check(warming.animate);
        LaneFrameStroke paused = LaneFrameStroke.fromText("Streaming…", true, false, 700L);
        equal(LaneFrameStroke.Kind.ACTIVE, paused.kind);
        check(paused.paused && !paused.animate);
        LaneFrameStroke still = LaneFrameStroke.fromText("Thinking…", false, true, 700L);
        check(!still.animate);
        equal(242, still.alpha);
        LaneFrameStroke reducedPaused = LaneFrameStroke.fromText("Paused", true, true, 700L);
        check(reducedPaused.paused && !reducedPaused.animate);
        equal(255, reducedPaused.alpha);

        LaneFrameStroke done = LaneFrameStroke.fromText("Done · 1.2 s");
        equal(LaneFrameStroke.Kind.DONE, done.kind);
        equal(UiPalette.OK_DARK, done.color);
        check(!done.animate);

        LaneFrameStroke failed = LaneFrameStroke.fromText("Failed: unavailable");
        equal(LaneFrameStroke.Kind.ERROR, failed.kind);
        equal(UiPalette.ERROR_DARK, failed.color);
        check(!failed.animate);

        equal(LaneFrameStroke.Kind.WAITING,
                LaneFrameStroke.fromText("Paused · waiting").kind);
        equal(LaneFrameStroke.Kind.STOPPED, LaneFrameStroke.fromText("Stopped").kind);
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
