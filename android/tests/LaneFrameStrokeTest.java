package os.opos.launcher;

public final class LaneFrameStrokeTest {
    public static void main(String[] args) {
        LaneFrameStroke waiting = LaneFrameStroke.fromText("Queued");
        equal(LaneFrameStroke.Kind.WAITING, waiting.kind);
        equal(UiPalette.STROKE, waiting.color);
        equal(LaneFrameStroke.WAITING_WIDTH_DP, waiting.widthDp);
        check(!waiting.animate);

        LaneFrameStroke active = LaneFrameStroke.fromText("Streaming…");
        equal(LaneFrameStroke.Kind.ACTIVE, active.kind);
        equal(UiPalette.WHITE, active.color);
        equal(2f, active.widthDp);
        check(active.animate);
        check(!active.paused);
        LaneFrameStroke paused = LaneFrameStroke.fromText("Streaming…", true, false, .25f);
        equal(LaneFrameStroke.Kind.ACTIVE, paused.kind);
        check(paused.paused && !paused.animate);
        equal(.25f, paused.phase);
        LaneFrameStroke still = LaneFrameStroke.fromText("Thinking…", false, true, .25f);
        check(!still.animate);
        equal(0f, still.phase);
        LaneFrameStroke reducedPaused = LaneFrameStroke.fromText("Paused", true, true, .75f);
        check(reducedPaused.paused && !reducedPaused.animate);
        equal(.75f, reducedPaused.phase);
        LaneFrameStroke filling = LaneFrameStroke.fromText("Streaming…", false, false,
                .25f, .5f);
        equal(.25f, filling.phase);
        equal(.5f, filling.fill);
        equal(0f, LaneFrameStroke.phase(0));
        equal(.5f, LaneFrameStroke.phase(1200));
        equal(0f, LaneFrameStroke.phase(2400));

        LaneFramePhase phase = new LaneFramePhase(.2f);
        equal(.4f, phase.update(.4f, true));
        equal(.4f, phase.update(.8f, true));
        check(phase.isPaused());
        equal(.4f, phase.update(.4f, false));
        check(!phase.isPaused());
        equal(.6f, phase.update(.6f, false));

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
