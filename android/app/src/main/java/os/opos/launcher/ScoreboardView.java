package os.opos.launcher;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.content.Context;
import android.view.View;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.animation.DecelerateInterpolator;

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
    private int activeStroke;
    private int waitingStroke;
    private int rowPulse = 255;
    private ValueAnimator pulseAnimator;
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
        activeStroke = 0xFFFFFFFF;
        waitingStroke = 0xFF5C5C5C;
        setClickable(true);
        setFocusable(true);
    }

    void updatePalette(int inkColor, int successColor, int errorColor) {
        ink = inkColor;
        success = successColor;
        error = errorColor;
        activeStroke = 0xFFFFFFFF;
        invalidate();
    }

    void setRows(ScoreboardLedger.DisplayRows rows) {
        boolean hadActive = hasActiveRows();
        displayRows = rows;
        boolean hasActive = hasActiveRows();
        if (hadActive != hasActive) updatePulse(hasActive);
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
            float glyphWidth = paint.measureText(row.state.glyph + " ");
            float whereWidth = paint.measureText(row.where);
            float stateWidth = paint.measureText(row.state.word);
            paint.setTypeface(mono);
            float timeWidth = paint.measureText(row.elapsedText());
            float wordsWidth = displayRows.showWords ? paint.measureText(row.words + "w") : 0;
            paint.setTypeface(serif);
            float gap = 8f * density;
            float wordsX = right - wordsWidth;
            float timeX = right - timeWidth - (displayRows.showWords ? wordsWidth + gap : 0);
            float whereX = timeX - whereWidth - gap;
            float stateX = whereX - stateWidth - gap;
            float modelX = left + glyphWidth;
            float maxNameWidth = Math.max(0, stateX - modelX - gap);
            paint.setColor(row.state == ScoreboardLedger.State.DONE ? success
                    : row.state == ScoreboardLedger.State.FAILED ? error : ink);
            canvas.drawText(row.state.glyph, left, y, paint);
            paint.setColor(ink);
            canvas.drawText(ellipsize(row.model, maxNameWidth), modelX, y, paint);
            canvas.drawText(row.state.word, stateX, y, paint);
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

    private boolean hasActiveRows() {
        if (displayRows == null) return false;
        for (ScoreboardLedger.Row row : displayRows.rows) {
            if (row.state == ScoreboardLedger.State.WORKING) return true;
        }
        return false;
    }

    private void updatePulse(boolean active) {
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        rowPulse = 255;
        if (!active) return;
        pulseAnimator = ValueAnimator.ofInt(255, 112);
        pulseAnimator.setDuration(1100);
        pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.setInterpolator(new DecelerateInterpolator());
        pulseAnimator.addUpdateListener(animation -> {
            rowPulse = (Integer) animation.getAnimatedValue();
            postInvalidateOnAnimation();
        });
        pulseAnimator.start();
    }

    private void drawRowFrame(Canvas canvas, ScoreboardLedger.Row row,
                              float left, float right, float top, float height, float density) {
        int color = row.state == ScoreboardLedger.State.DONE ? success
                : row.state == ScoreboardLedger.State.FAILED ? error
                : row.state == ScoreboardLedger.State.WORKING ? activeStroke : waitingStroke;
        float width = row.state == ScoreboardLedger.State.WORKING
                ? 2f * density : row.state == ScoreboardLedger.State.DONE
                || row.state == ScoreboardLedger.State.FAILED ? density : Math.max(1f, density * .5f);
        if (row.state == ScoreboardLedger.State.WORKING) {
            color = (rowPulse << 24) | (color & 0x00FFFFFF);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        canvas.drawRect(left + width / 2, top + width / 2,
                right - width / 2, top + height - width / 2, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(android.widget.TableLayout.class.getName());
        info.setContentDescription(phoneLaneQueued
                ? "Scoreboard. Phone models answer one at a time." : "Scoreboard");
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
                    : displayRows.rows.get(virtualViewId).accessibilityLabel);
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
