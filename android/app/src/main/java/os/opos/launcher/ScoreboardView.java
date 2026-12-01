package os.opos.launcher;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.RectF;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

/** Text-only ledger renderer. Supply the bundled JetBrains Mono face and theme colors. */
final class ScoreboardView extends ViewGroup {
    interface RowClickListener {
        void onRowClick(String pane);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ScoreboardLedger.DisplayRows displayRows;
    private Typeface serif;
    private Typeface mono;
    private int ink;
    private int success;
    private int error;
    private int waitingStroke;
    private final RectF frameBounds = new RectF();
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long frameStartMs;
    private boolean frameScheduled;
    private boolean hasActiveRows;
    private boolean reducedMotion;
    private float pausedPhase;
    private long pausedAt;
    private boolean rowWasPaused;
    private RowClickListener rowClickListener;
    private float textSizePx;
    private float rowHeightPx;
    private float[] rowTops = new float[0];
    private float[] rowHeights = new float[0];
    private ScoreboardLedger.RowLayout[] rowLayouts = new ScoreboardLedger.RowLayout[0];
    private boolean phoneLaneQueued;
    private final String phoneQueueLabel;

    ScoreboardView(Context context, Typeface serifFace, Typeface jetBrainsMono, int inkColor,
                   int successColor, int errorColor) {
        super(context);
        serif = serifFace;
        mono = jetBrainsMono;
        ink = inkColor;
        success = successColor;
        error = errorColor;
        waitingStroke = 0xFF5C5C5C;
        setWillNotDraw(false);
        phoneQueueLabel = context.getString(R.string.scoreboard_phone_queue);
    }

    void updatePalette(int inkColor, int successColor, int errorColor) {
        ink = inkColor;
        success = successColor;
        error = errorColor;
        invalidate();
    }

    void setRows(ScoreboardLedger.DisplayRows rows) {
        displayRows = rows;
        while (getChildCount() > rows.rows.size()) removeViewAt(getChildCount() - 1);
        while (getChildCount() < rows.rows.size()) {
            int index = getChildCount();
            Button target = new Button(getContext());
            target.setBackground(null);
            target.setOnClickListener(view -> {
                if (rowClickListener != null) rowClickListener.onRowClick(displayRows.jumpTarget(index));
            });
            addView(target, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setContentDescription(rows.rows.get(i).accessibilityLabel);
        }
        hasActiveRows = false;
        for (ScoreboardLedger.Row row : rows.rows) hasActiveRows |= row.state == ScoreboardLedger.State.WORKING;
        if (hasActiveRows) scheduleFrame();
        else frameScheduled = false;
        requestLayout();
        invalidate();
    }

    void setPhoneLaneQueued(boolean queued) {
        phoneLaneQueued = queued;
        requestLayout();
        invalidate();
    }

    void setRowClickListener(RowClickListener listener) {
        rowClickListener = listener;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        textSizePx = 12f * scaled;
        rowHeightPx = Math.max(48f * density, textSizePx * 2.4f);
        int rows = displayRows == null ? 0 : displayRows.rows.size();
        boolean footer = displayRows != null && !displayRows.footer.isEmpty();
        boolean waitingLine = phoneLaneQueued && rows > 0;
        float width = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        float gap = 8f * density;
        float contentWidth = width - 2 * gap - textSizePx;
        paint.setTextSize(textSizePx);
        rowTops = new float[rows];
        rowHeights = new float[rows];
        rowLayouts = new ScoreboardLedger.RowLayout[rows];
        float top = getPaddingTop();
        for (int i = 0; i < rows; i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            paint.setTypeface(serif);
            float nameWidth = paint.measureText(row.model);
            paint.setTypeface(mono);
            rowLayouts[i] = ScoreboardLedger.rowLayout(displayRows, contentWidth, nameWidth,
                    paint.measureText(row.elapsedText()), paint.measureText(Integer.toString(row.words)), gap);
            rowTops[i] = top;
            rowHeights[i] = rowLayouts[i] == ScoreboardLedger.RowLayout.STACKED
                    ? Math.max(rowHeightPx, textSizePx * 3.4f) : rowHeightPx;
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(Math.max(0, (int) width),
                    MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(
                    Math.round(top + rowHeights[i]) - Math.round(top), MeasureSpec.EXACTLY));
            top += rowHeights[i];
        }
        float height = top + getPaddingBottom() + (footer ? rowHeightPx : 0)
                + (waitingLine ? rowHeightPx : 0);
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                resolveSize((int) Math.ceil(height), heightMeasureSpec));
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        for (int i = 0; i < getChildCount(); i++) {
            View row = getChildAt(i);
            int y = Math.round(rowTops[i]);
            row.layout(getPaddingLeft(), y, getWidth() - getPaddingRight(),
                    y + row.getMeasuredHeight());
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (displayRows == null) return;
        paint.setTypeface(serif);
        paint.setTextSize(textSizePx);
        paint.setColor(ink);
        paint.setFontFeatureSettings("tnum");
        float density = getResources().getDisplayMetrics().density;
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float baseline = getPaddingTop() + (rowHeightPx - (paint.descent() - paint.ascent())) / 2f
                - paint.ascent();
        float footerTop = getPaddingTop();
        for (int i = 0; i < rowTops.length; i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            float top = rowTops[i];
            float height = rowHeights[i];
            drawRowFrame(canvas, row, left, right, top, height, density);
            float gap = 8f * density;
            float start = left + gap;
            float end = right - gap - textSizePx;
            boolean stacked = rowLayouts[i] == ScoreboardLedger.RowLayout.STACKED;
            String time = row.elapsedText();
            String words = Integer.toString(row.words);
            paint.setTypeface(mono);
            float wordsWidth = rowLayouts[i] == ScoreboardLedger.RowLayout.TIME_ONLY
                    ? 0 : paint.measureText(words);
            float timeX = end - paint.measureText(time) - (wordsWidth > 0 ? wordsWidth + gap : 0);
            float center = top + height / 2f;
            float offset = (paint.descent() + paint.ascent()) / 2f;
            float metricsY = center - offset + (stacked ? textSizePx * .7f : 0);
            paint.setColor(ink);
            canvas.drawText(time, timeX, metricsY, paint);
            if (wordsWidth > 0) canvas.drawText(words, end - wordsWidth, metricsY, paint);
            paint.setTypeface(serif);
            offset = (paint.descent() + paint.ascent()) / 2f;
            float nameY = center - offset - (stacked ? textSizePx * .7f : 0);
            canvas.drawText(ellipsize(row.model, (stacked ? end : timeX - gap) - start),
                    start, nameY, paint);
            footerTop = top + height;
        }
        float y = footerTop + baseline - getPaddingTop();
        if (!displayRows.footer.isEmpty()) {
            paint.setColor(ink);
            canvas.drawText(ellipsize(displayRows.footer, right - left), left, y, paint);
            drawRule(canvas, left, right, footerTop + rowHeightPx, density);
        }
        if (phoneLaneQueued && !displayRows.rows.isEmpty()) {
            paint.setColor(ink);
            paint.setTypeface(serif);
            canvas.drawText(ellipsize(phoneQueueLabel, right - left), left,
                    y + (displayRows.footer.isEmpty() ? 0 : rowHeightPx), paint);
        }
    }

    private void drawRowFrame(Canvas canvas, ScoreboardLedger.Row row,
                              float left, float right, float top, float height, float density) {
        boolean paused = row.state == ScoreboardLedger.State.PAUSED;
        if (paused != rowWasPaused) {
            rowWasPaused = paused;
            pausedAt = 0;
        }
        String stateText = row.state == ScoreboardLedger.State.WORKING ? "Streaming…"
                : paused ? "Paused" : row.state == ScoreboardLedger.State.DONE ? "Done"
                : row.state == ScoreboardLedger.State.FAILED ? "Failed" : "Queued";
        LaneFrameStroke stroke = LaneFrameStroke.fromText(stateText, paused, reducedMotion
                || !ValueAnimator.areAnimatorsEnabled(),
                phaseForRow(paused));
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeWidth(Math.max(1f, stroke.widthDp * density));
        framePaint.setPathEffect(stroke.paused
                ? new android.graphics.DashPathEffect(new float[]{6f * density, 4f * density}, 0f)
                : null);
        frameBounds.set(left + framePaint.getStrokeWidth() / 2f, top + framePaint.getStrokeWidth() / 2f,
                right - framePaint.getStrokeWidth() / 2f, top + height - framePaint.getStrokeWidth() / 2f);
        int green = success;
        int red = error;
        if (stroke.kind == LaneFrameStroke.Kind.ACTIVE) {
            if (!stroke.animate) {
                framePaint.setColor(0xFFFFFFFF);
                canvas.drawRect(frameBounds, framePaint);
                framePaint.setColor(green);
                canvas.save();
                canvas.clipRect(frameBounds.left, frameBounds.top,
                        frameBounds.left + frameBounds.width() * .4f, frameBounds.bottom);
                canvas.drawRect(frameBounds, framePaint);
                canvas.restore();
            } else {
                framePaint.setColor(green);
                canvas.drawRect(frameBounds, framePaint);
                framePaint.setColor(0xFFFFFFFF);
                float perimeter = 2f * (frameBounds.width() + frameBounds.height());
                drawArc(canvas, frameBounds, (stroke.phase * perimeter + frameBounds.width() * .6f)
                        % perimeter, perimeter * .6f);
            }
        } else {
            framePaint.setColor(stroke.kind == LaneFrameStroke.Kind.DONE ? green
                    : stroke.kind == LaneFrameStroke.Kind.ERROR ? red : waitingStroke);
            canvas.drawRect(frameBounds, framePaint);
        }
        framePaint.setPathEffect(null);
        drawCornerMark(canvas, row.state, density);
        if (paused) drawPausedMark(canvas, density);
        framePaint.setStyle(Paint.Style.FILL);
    }

    private void drawCornerMark(Canvas canvas, ScoreboardLedger.State state, float density) {
        if (state != ScoreboardLedger.State.DONE && state != ScoreboardLedger.State.FAILED) return;
        String mark = state == ScoreboardLedger.State.DONE ? "✓" : "✕";
        float strokeWidth = Math.max(1f, state == ScoreboardLedger.State.DONE
                || state == ScoreboardLedger.State.FAILED
                ? LaneFrameStroke.RESULT_WIDTH_DP * density : density);
        framePaint.setStyle(Paint.Style.FILL);
        framePaint.setColor(0xFFFFFFFF);
        framePaint.setTextSize(Math.max(strokeWidth * LaneFrameStroke.MARK_SIZE_STROKE_RATIO,
                textSizePx * LaneFrameStroke.MARK_SIZE_TEXT_RATIO));
        framePaint.setTypeface(Typeface.DEFAULT_BOLD);
        framePaint.setTextAlign(Paint.Align.RIGHT);
        float inset = Math.max(strokeWidth / 2f, framePaint.getTextSize() * 0.1f);
        float x = frameBounds.right + strokeWidth / 2f - inset;
        float y = frameBounds.top + strokeWidth / 2f + framePaint.getTextSize() * 0.82f;
        canvas.drawText(mark, x, y, framePaint);
        framePaint.setTextAlign(Paint.Align.LEFT);
    }

    private float phaseForRow(boolean paused) {
        long elapsed = android.os.SystemClock.uptimeMillis() - frameStartMs;
        if (paused) {
            if (pausedAt == 0) {
                pausedAt = elapsed;
                pausedPhase = LaneFrameStroke.phase(elapsed);
            }
            return pausedPhase;
        }
        if (pausedAt != 0) {
            float phase = pausedPhase;
            pausedAt = 0;
            return phase;
        }
        return LaneFrameStroke.phase(elapsed);
    }

    private void drawPausedMark(Canvas canvas, float density) {
        float strokeWidth = LaneFrameStroke.ACTIVE_WIDTH_DP * density;
        framePaint.setStyle(Paint.Style.FILL);
        framePaint.setColor(0xFFFFFFFF);
        framePaint.setTextSize(Math.max(strokeWidth * LaneFrameStroke.MARK_SIZE_STROKE_RATIO,
                textSizePx * LaneFrameStroke.MARK_SIZE_TEXT_RATIO));
        framePaint.setTypeface(Typeface.DEFAULT_BOLD);
        framePaint.setTextAlign(Paint.Align.RIGHT);
        float inset = Math.max(strokeWidth / 2f, framePaint.getTextSize() * 0.1f);
        float x = frameBounds.right + strokeWidth / 2f - inset;
        float y = frameBounds.top + strokeWidth / 2f + framePaint.getTextSize() * 0.82f;
        canvas.drawText("‖", x, y, framePaint);
        framePaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawArc(Canvas canvas, RectF bounds, float offset, float remaining) {
        float[] xs = {bounds.left, bounds.right, bounds.right, bounds.left, bounds.left};
        float[] ys = {bounds.top, bounds.top, bounds.bottom, bounds.bottom, bounds.top};
        for (int side = 0; side < 4 && remaining > 0f; side++) {
            float length = side % 2 == 0 ? bounds.width() : bounds.height();
            if (offset >= length) { offset -= length; continue; }
            float take = Math.min(remaining, length - offset);
            canvas.drawLine(xs[side] + (xs[side + 1] - xs[side]) * offset / length,
                    ys[side] + (ys[side + 1] - ys[side]) * offset / length,
                    xs[side] + (xs[side + 1] - xs[side]) * (offset + take) / length,
                    ys[side] + (ys[side + 1] - ys[side]) * (offset + take) / length,
                    framePaint);
            remaining -= take;
            offset = 0f;
        }
    }

    void setReducedMotion(boolean off) { reducedMotion = off; invalidate(); }

    private void scheduleFrame() {
        if (frameScheduled || !isAttachedToWindow()) return;
        frameScheduled = true;
        postOnAnimation(() -> {
            frameScheduled = false;
            invalidate();
            if (hasActiveRows && !reducedMotion && ValueAnimator.areAnimatorsEnabled()) scheduleFrame();
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (frameStartMs == 0) frameStartMs = android.os.SystemClock.uptimeMillis();
        if (displayRows != null) for (ScoreboardLedger.Row row : displayRows.rows) {
            if (row.state == ScoreboardLedger.State.WORKING) { scheduleFrame(); break; }
        }
    }

    @Override protected void onDetachedFromWindow() {
        frameScheduled = false;
        super.onDetachedFromWindow();
    }

    private void drawRule(Canvas canvas, float left, float right, float y, float density) {
        paint.setColor(ink);
        paint.setStrokeWidth(Math.max(1f, density));
        canvas.drawLine(left, y, right, y, paint);
    }

    private String ellipsize(String value, float maxWidth) {
        if (paint.measureText(value) <= maxWidth) return value;
        String shortened = value;
        while (!shortened.isEmpty() && paint.measureText(shortened + "…") > maxWidth) {
            shortened = shortened.substring(0, shortened.length() - 1);
        }
        return shortened + "…";
    }
}
