package os.opos.launcher;

public final class FrameStatePolicyTest {
    public static void main(String[] args) {
        eq(FrameStatePolicy.Style.DIM_GRAY, resolve(FrameStatePolicy.State.QUEUED, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.GREEN, resolve(FrameStatePolicy.State.DONE, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.RED, resolve(FrameStatePolicy.State.ERROR, false, false, 0, 0).style);
        eq(FrameStatePolicy.Style.WHITE, resolve(FrameStatePolicy.State.CONNECTED, false, false, 0, 0).style);
        FrameStatePolicy.Frame queued = resolve(FrameStatePolicy.State.QUEUED, false, false, 0, 0);
        eq(FrameStatePolicy.Style.GREEN, FrameStatePolicy.queuedEdge(queued, false));
        eq(FrameStatePolicy.Style.DIM_GRAY, FrameStatePolicy.queuedEdge(queued, true));
        check(FrameStatePolicy.queuedEdge(
                resolve(FrameStatePolicy.State.ANSWERING, false, false, 0, 0), true) == null);
        eq(255, queued.alpha);
        for (boolean retried : new boolean[] {false, true}) {
            FrameStateDrawable drawable = new FrameStateDrawable(2f);
            drawable.setBounds(0, 0, 120, 48);
            drawable.setFrame(queued);
            drawable.setRetried(retried);
            android.graphics.Canvas canvas = new android.graphics.Canvas();
            drawable.draw(canvas);
            eq(5, canvas.lineCount);
            eq(retried ? FrameStateDrawable.DIM_GRAY : FrameStateDrawable.GREEN, canvas.lastLineColor);
            near(6f, canvas.lastLineWidth);
            near(3f, canvas.lastLineX);
            eq(null, canvas.text);
        }
        FrameStateDrawable readerFrame = new FrameStateDrawable();
        readerFrame.setBounds(0, 0, 120, 48);
        readerFrame.setReaderMarks(true);
        for (FrameStatePolicy.State state : new FrameStatePolicy.State[] {
                FrameStatePolicy.State.DONE, FrameStatePolicy.State.ERROR, FrameStatePolicy.State.PAUSED}) {
            readerFrame.setFrame(resolve(state, false, false, 0, 0));
            android.graphics.Canvas canvas = new android.graphics.Canvas();
            readerFrame.draw(canvas);
            eq(6, canvas.lineCount);
            eq(FrameStateDrawable.WHITE, canvas.lastLineColor);
            eq(null, canvas.text);
        }
        eq(242, resolve(FrameStatePolicy.State.ANSWERING, true, false, 900, 0).alpha);
        eq(242, FrameStatePolicy.breathingAlpha(0));
        eq(128, FrameStatePolicy.breathingAlpha(1400));
        eq(242, FrameStatePolicy.breathingAlpha(2800));
        eq(FrameStatePolicy.Style.DASHED, resolve(FrameStatePolicy.State.PAUSED, false, false, 0, 0).style);
        eq("✓", resolve(FrameStatePolicy.State.DONE, false, false, 0, 0).mark);
        eq("✕", resolve(FrameStatePolicy.State.ERROR, false, false, 0, 0).mark);
        FrameStatePolicy.Frame stopped = resolve(FrameStatePolicy.State.STOPPED, false, false, 0, 0);
        eq(FrameStatePolicy.Style.NEUTRAL, stopped.style);
        check(!stopped.animated && FrameStatePolicy.queuedEdge(stopped, true) == null);
        eq("", stopped.mark);
        eq("", resolve(FrameStatePolicy.State.QUEUED, false, false, 0, 0).mark);
        eq("", resolve(FrameStatePolicy.State.ANSWERING, false, false, 0, 0).mark);
        eq("‖", resolve(FrameStatePolicy.State.PAUSED, false, false, 0, 0).mark);
        eq("done", resolve(FrameStatePolicy.State.DONE, false, false, 0, 0).accessibilityState);
        eq("error", resolve(FrameStatePolicy.State.ERROR, false, false, 0, 0).accessibilityState);

        FrameStatePolicy.Frame active = resolve(FrameStatePolicy.State.ANSWERING, false, false, 600, 0);
        eq(FrameStatePolicy.Style.ACTIVE, active.style);
        check(active.animated);
        eq(FrameStatePolicy.breathingAlpha(600), active.alpha);
        eq(true, active.animated);
        FrameStatePolicy.Frame frozen = resolve(FrameStatePolicy.State.ANSWERING, false, true, 4000, 91.5f);
        check(!frozen.animated);
        eq(FrameStatePolicy.Style.DASHED, frozen.style);
        eq("‖", frozen.mark);
        eq(255, frozen.alpha);
        FrameStatePolicy.Frame reduced = resolve(FrameStatePolicy.State.ANSWERING, true, false, 900, 0);
        check(!reduced.animated);
        eq(242, reduced.alpha);
        eq(false, reduced.animated);
        for (float scale : new float[] {0.8f, 1.5f}) {
            FrameStateDrawable drawable = new FrameStateDrawable();
            drawable.setTextSize(16f * scale);
            FrameStatePolicy.Frame done = resolve(FrameStatePolicy.State.DONE, false, false, 0, 0);
            FrameStateDrawable.Mark mark = drawable.markBounds(0, 0, 120, 48, 2f, done);
            check(mark.left >= 0f && mark.top >= 0f);
            check(mark.right <= 120f && mark.bottom <= 48f);
            check(mark.width() >= 2f && mark.height() >= 2f);
            check(mark.right <= 120f - 2f);
            eq(FrameStateDrawable.WHITE, mark.color);
            eq(done.mark, mark.text);
            drawable.setBounds(0, 0, 120, 48);
            drawable.setFrame(done);
            android.graphics.Canvas canvas = new android.graphics.Canvas();
            drawable.draw(canvas);
            eq(FrameStateDrawable.DONE_FILL, canvas.lastRectColor);
            eq(done.mark, canvas.text);
            eq(FrameStateDrawable.WHITE, canvas.textColor);
            check(canvas.textX >= 0f && canvas.textRight <= 120f - 2f);
            check(canvas.textTop >= 2f && canvas.textY <= 48f - 2f);
            check(canvas.textSize > 0f && canvas.textSize <= 16f * scale);
        }
        verifyTheme(false);
        verifyTheme(true);
        readerMarkPreservesPaint();
        System.out.println("FrameStatePolicyTest: OK");
    }

    private static void verifyTheme(boolean light) {
        UiPalette palette = new UiPalette(light ? UiPalette.Theme.LIGHT : UiPalette.Theme.DARK);
        int ink = light ? 0xff000000 : FrameStateDrawable.WHITE;
        FrameStateDrawable drawable = new FrameStateDrawable(2f);
        drawable.setPalette(FrameStateDrawable.GREEN, FrameStateDrawable.RED,
                FrameStateDrawable.DIM_GRAY, ink);
        drawable.setBounds(0, 0, 120, 48);
        drawable.setShowQueuedEdge(false);
        drawable.setFrame(resolve(FrameStatePolicy.State.QUEUED, false, false, 0, 0));
        android.graphics.Canvas canvas = new android.graphics.Canvas();
        drawable.draw(canvas);
        String waiting = String.format("#%06X", canvas.lastLineColor & 0xffffff);
        check(UiPalette.contrast(palette.paper(), waiting) >= UiPalette.MIN_STROKE_CONTRAST);
        for (FrameStatePolicy.State state : new FrameStatePolicy.State[] {
                FrameStatePolicy.State.CONNECTED, FrameStatePolicy.State.PAUSED,
                FrameStatePolicy.State.STOPPED}) {
            drawable.setFrame(resolve(state, false, false, 0, 0));
            drawable.draw(canvas);
            eq(ink, canvas.lastLineColor);
            near(2 * LaneFrameStroke.RESULT_WIDTH_DP, canvas.lastLineWidth);
        }
        drawable.setFrame(resolve(FrameStatePolicy.State.ANSWERING, true, false, 900, 0));
        drawable.draw(canvas);
        near(2 * LaneFrameStroke.ACTIVE_WIDTH_DP, canvas.lastLineWidth);
        check(!drawable.isAnimated());
    }

    private static void readerMarkPreservesPaint() {
        android.graphics.Paint paint = new android.graphics.Paint(0);
        android.graphics.PathEffect dash = new android.graphics.DashPathEffect(new float[]{6, 4}, 0);
        paint.setStrokeWidth(3);
        paint.setStrokeCap(android.graphics.Paint.Cap.SQUARE);
        paint.setPathEffect(dash);
        paint.setTextSize(12);

        android.graphics.Canvas canvas = new android.graphics.Canvas();
        FrameStateDrawable.drawMark(canvas, paint, "‖", 4, 8, 20);
        eq(2, canvas.lineCount);
        eq(null, canvas.lastLineEffect);
        FrameStateDrawable.drawMark(canvas, paint, "?", 4, 8, 20);
        eq("?", canvas.text);
        near(4, canvas.textX);
        near(28, canvas.textY);
        near(20, canvas.textSize);
        near(3, paint.getStrokeWidth());
        near(12, paint.getTextSize());
        eq(dash, paint.getPathEffect());
        eq(android.graphics.Paint.Cap.SQUARE, paint.getStrokeCap());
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
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
