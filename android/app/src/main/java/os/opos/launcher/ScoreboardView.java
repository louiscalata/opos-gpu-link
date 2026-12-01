package os.opos.launcher;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.graphics.RectF;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.View;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

/** Text-only ledger renderer. Supply the bundled JetBrains Mono face and theme colors. */
final class ScoreboardView extends View {
    interface RowClickListener {
        void onRowClick(ScoreboardLedger.Row row);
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
    private float framePhase;
    private long frameStartMs;
    private boolean frameScheduled;
    private boolean hasActiveRows;
    private boolean reducedMotion;
    private float pausedPhase;
    private long pausedAt;
    private boolean rowWasPaused;
    private RowClickListener rowClickListener;
    private Runnable expandListener;
    private float textSizePx;
    private float rowHeightPx;
    private float[] rowTops = new float[0];
    private final Rect rowBounds = new Rect();
    private final AccessibilityNodeProvider accessibilityProvider = new LedgerNodeProvider();
    private float expandTop;
    private boolean phoneLaneQueued;
    private float waitingLineTop;

    ScoreboardView(Context context, Typeface serifFace, Typeface jetBrainsMono, int inkColor,
                   int successColor, int errorColor) {
        super(context);
        serif = serifFace;
        mono = jetBrainsMono;
        ink = inkColor;
        success = successColor;
        error = errorColor;
        waitingStroke = 0xFF5C5C5C;
        setClickable(true);
        setFocusable(true);
    }

    void updatePalette(int inkColor, int successColor, int errorColor) {
        ink = inkColor;
        success = successColor;
        error = errorColor;
        invalidate();
    }

    void setRows(ScoreboardLedger.DisplayRows rows) {
        displayRows = rows;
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

    void setExpandListener(Runnable listener) {
        expandListener = listener;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        textSizePx = 12f * scaled;
        rowHeightPx = Math.max(48f * density, textSizePx * 2.4f);
        int rows = displayRows == null ? 0 : displayRows.rows.size();
        boolean footer = displayRows != null && !displayRows.footer.isEmpty();
        boolean expand = displayRows != null && displayRows.hiddenCount > 0;
        boolean headings = displayRows != null && displayRows.showColumnHeadings;
        boolean waitingLine = phoneLaneQueued && rows > 0;
        float height = getPaddingTop() + getPaddingBottom() + rows * rowHeightPx
                + (headings ? rowHeightPx : 0)
                + (footer ? rowHeightPx : 0) + (expand ? rowHeightPx : 0)
                + (waitingLine ? rowHeightPx : 0);
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                resolveSize((int) Math.ceil(height), heightMeasureSpec));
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
        float headingOffset = displayRows.showColumnHeadings ? rowHeightPx : 0;
        if (displayRows.showColumnHeadings) {
            paint.setColor(ink);
            float stateHeader = paint.measureText("State");
            float whereHeader = paint.measureText("Where");
            paint.setTypeface(mono);
            float wordsHeader = displayRows.showWords ? paint.measureText("Words") : 0;
            float timeHeader = paint.measureText("Time");
            paint.setTypeface(serif);
            float stateX = right - wordsHeader - timeHeader - whereHeader - stateHeader
                    - 32f * density;
            canvas.drawText("Model", left, baseline, paint);
            canvas.drawText("State", stateX, baseline, paint);
            canvas.drawText("Where", right - wordsHeader - timeHeader - whereHeader
                    - 16f * density, baseline, paint);
            paint.setTypeface(mono);
            canvas.drawText("Time", right - wordsHeader - timeHeader - 8f * density,
                    baseline, paint);
            if (displayRows.showWords) canvas.drawText("Words", right - wordsHeader, baseline, paint);
            paint.setTypeface(serif);
            drawRule(canvas, left, right, getPaddingTop() + rowHeightPx, density);
        }
        rowTops = new float[displayRows.rows.size()];
        for (int i = 0; i < displayRows.rows.size(); i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            float top = getPaddingTop() + headingOffset + i * rowHeightPx;
            rowTops[i] = top;
            drawRowFrame(canvas, row, left, right, top, rowHeightPx, density);
            float y = baseline + headingOffset + i * rowHeightPx;
            float whereWidth = paint.measureText(row.where);
            paint.setTypeface(mono);
            float timeWidth = paint.measureText(row.elapsedText());
            float wordsWidth = displayRows.showWords ? paint.measureText(row.words + "w") : 0;
            paint.setTypeface(serif);
            float gap = 8f * density;
            float wordsX = right - wordsWidth;
            float timeX = right - timeWidth - (displayRows.showWords ? wordsWidth + gap : 0);
            float whereX = timeX - whereWidth - gap;
            float modelX = left;
            float maxNameWidth = Math.max(0, whereX - modelX - gap);
            paint.setColor(ink);
            canvas.drawText(ellipsize(row.model, maxNameWidth), modelX, y, paint);
            canvas.drawText(row.where, whereX, y, paint);
            paint.setTypeface(mono);
            canvas.drawText(row.elapsedText(), timeX, y, paint);
            if (displayRows.showWords) canvas.drawText(row.words + "w", wordsX, y, paint);
            paint.setTypeface(serif);
            if (i + 1 < displayRows.rows.size()) drawRule(canvas, left, right, top + rowHeightPx, density);
        }
        float footerTop = getPaddingTop() + headingOffset + displayRows.rows.size() * rowHeightPx;
        float y = baseline + headingOffset + displayRows.rows.size() * rowHeightPx;
        if (!displayRows.footer.isEmpty()) {
            paint.setColor(ink);
            canvas.drawText(ellipsize(displayRows.footer, right - left), left, y, paint);
            drawRule(canvas, left, right, footerTop + rowHeightPx, density);
        }
        expandTop = footerTop + (!displayRows.footer.isEmpty() ? rowHeightPx : 0);
        if (displayRows.hiddenCount > 0) {
            paint.setColor(ink);
            canvas.drawText(displayRows.allLabel(), left,
                    expandTop + (baseline - getPaddingTop()), paint);
        }
        // Rows below the ledger stack under the column headings too, so each starts where
        // the previous one ends instead of sharing the footer's line.
        waitingLineTop = expandTop + (displayRows.hiddenCount > 0 ? rowHeightPx : 0);
        if (phoneLaneQueued && !displayRows.rows.isEmpty()) {
            paint.setColor(ink);
            paint.setTypeface(serif);
            canvas.drawText(ellipsize("Phone models answer one at a time.", right - left),
                    left, waitingLineTop + (baseline - getPaddingTop()), paint);
        }
    }

    private void drawRowFrame(Canvas canvas, ScoreboardLedger.Row row,
                              float left, float right, float top, float height, float density) {
        boolean paused = row.state == ScoreboardLedger.State.PAUSED
                && "gpu".equals(row.pane);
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

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.TableLayout.class.getName());
        info.setContentDescription(phoneLaneQueued
                ? "Scoreboard. Phone models answer one at a time. " + rowFrameDescriptions()
                : "Scoreboard. " + rowFrameDescriptions());
        for (int i = 0; i < virtualChildCount(); i++) info.addChild(this, i);
        if (phoneLaneQueued && !displayRows.rows.isEmpty()) info.addChild(this, rowTops.length
                + (displayRows.hiddenCount > 0 ? 1 : 0));
    }

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return accessibilityProvider;
    }

    private int virtualChildCount() {
        return rowTops.length + (displayRows != null && displayRows.hiddenCount > 0 ? 1 : 0)
                + (phoneLaneQueued && displayRows != null && !displayRows.rows.isEmpty() ? 1 : 0);
    }

    private final class LedgerNodeProvider extends AccessibilityNodeProvider {
        @Override public AccessibilityNodeInfo createAccessibilityNodeInfo(int virtualViewId) {
            if (virtualViewId < 0 || virtualViewId >= virtualChildCount()) return null;
            AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain();
            info.setSource(ScoreboardView.this, virtualViewId);
            info.setParent(ScoreboardView.this);
            info.setPackageName(getContext().getPackageName());
            info.setClassName("android.widget.Button");
            info.setFocusable(true);
            info.setClickable(true);
            boolean expand = displayRows.hiddenCount > 0 && virtualViewId == rowTops.length;
            boolean waiting = phoneLaneQueued && !displayRows.rows.isEmpty()
                    && virtualViewId == rowTops.length + (displayRows.hiddenCount > 0 ? 1 : 0);
            info.setContentDescription(waiting ? "Phone models answer one at a time."
                    : expand ? displayRows.allLabel()
                    : displayRows.rows.get(virtualViewId).frameDescription);
            float top = waiting ? waitingLineTop : expand ? expandTop : rowTops[virtualViewId];
            rowBounds.set(getPaddingLeft(), (int) top, getWidth() - getPaddingRight(),
                    (int) (top + rowHeightPx));
            info.setBoundsInParent(rowBounds);
            Rect screen = new Rect(rowBounds);
            int[] location = new int[2];
            getLocationOnScreen(location);
            screen.offset(location[0], location[1]);
            info.setBoundsInScreen(screen);
            info.setVisibleToUser(getVisibility() == VISIBLE);
            return info;
        }

        @Override public boolean performAction(int virtualViewId, int action, android.os.Bundle args) {
            if (action != AccessibilityNodeInfo.ACTION_CLICK || virtualViewId < 0
                    || virtualViewId >= virtualChildCount()) return false;
            if (displayRows.hiddenCount > 0 && virtualViewId == rowTops.length) {
                if (expandListener != null) expandListener.run();
            } else if (virtualViewId < rowTops.length && rowClickListener != null) {
                rowClickListener.onRowClick(displayRows.rows.get(virtualViewId));
            }
            return true;
        }
    }

    private String rowFrameDescriptions() {
        StringBuilder value = new StringBuilder();
        if (displayRows != null) for (ScoreboardLedger.Row row : displayRows.rows) {
            if (value.length() > 0) value.append(". ");
            value.append(row.frameDescription);
        }
        return value.toString();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float y = event.getY();
            for (int i = 0; i < rowTops.length; i++) {
                if (y >= rowTops[i] && y < rowTops[i] + rowHeightPx) {
                    performClick();
                    if (rowClickListener != null) rowClickListener.onRowClick(displayRows.rows.get(i));
                    return true;
                }
            }
            if (displayRows != null && displayRows.hiddenCount > 0
                    && y >= expandTop && y < expandTop + rowHeightPx) {
                performClick();
                if (expandListener != null) expandListener.run();
                return true;
            }
            if (phoneLaneQueued && !displayRows.rows.isEmpty()
                    && y >= waitingLineTop && y < waitingLineTop + rowHeightPx) {
                performClick();
                return true;
            }
        }
        return event.getAction() == MotionEvent.ACTION_DOWN
                || event.getAction() == MotionEvent.ACTION_MOVE;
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
