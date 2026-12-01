package os.opos.launcher;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import java.util.function.Function;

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
    private boolean frameScheduled;
    private boolean hasActiveRows;
    private boolean reducedMotion;
    private RowClickListener rowClickListener;
    private float textSizePx;
    private float rowHeightPx;
    private float[] rowTops = new float[0];
    private float[] rowHeights = new float[0];
    private ScoreboardLedger.RowLayout[] rowLayouts = new ScoreboardLedger.RowLayout[0];
    private boolean phoneLaneQueued;
    private final String phoneQueueLabel;
    private java.util.function.Predicate<String> retriedLane = pane -> false;
    private final FrameStateDrawable sharedFrame;
    private final Function<ScoreboardLedger.Row, FrameStatePolicy.Frame> frameForRow;

    ScoreboardView(Context context, Typeface serifFace, Typeface jetBrainsMono, int inkColor,
                   int successColor, int errorColor,
                   Function<ScoreboardLedger.Row, FrameStatePolicy.Frame> frameForRow) {
        super(context);
        serif = serifFace;
        mono = jetBrainsMono;
        ink = inkColor;
        success = successColor;
        error = errorColor;
        waitingStroke = 0xFF5C5C5C;
        setWillNotDraw(false);
        phoneQueueLabel = context.getString(R.string.scoreboard_phone_queue);
        this.frameForRow = frameForRow;
        sharedFrame = new FrameStateDrawable(getResources().getDisplayMetrics().density);
        sharedFrame.setPalette(successColor, errorColor, waitingStroke, inkColor);
    }

    void updatePalette(int inkColor, int successColor, int errorColor) {
        ink = inkColor;
        success = successColor;
        error = errorColor;
        sharedFrame.setPalette(successColor, errorColor, waitingStroke, inkColor);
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
        if (hasActiveRows && isShown()) scheduleFrame();
        else frameScheduled = false;
        requestLayout();
        invalidate();
    }

    void setRetriedLane(java.util.function.Predicate<String> retriedLane) {
        this.retriedLane = retriedLane;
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
            paint.setColor(row.state == ScoreboardLedger.State.DONE ? FrameStateDrawable.WHITE : ink);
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
        sharedFrame.setTextSize(textSizePx);
        sharedFrame.setRetried(retriedLane.test(row.pane));
        sharedFrame.draw(canvas, left, top, right, top + height, frameForRow.apply(row));
    }

    void setReducedMotion(boolean off) { reducedMotion = off; invalidate(); }

    private void scheduleFrame() {
        if (frameScheduled || !isAttachedToWindow()) return;
        frameScheduled = true;
        postOnAnimation(() -> {
            frameScheduled = false;
            long now = android.os.SystemClock.elapsedRealtime();
            if (displayRows != null) for (int i = 0; i < displayRows.rows.size(); i++) {
                ScoreboardLedger.Row row = displayRows.rows.get(i);
                if (row.state == ScoreboardLedger.State.WORKING) {
                    sharedFrame.setAnimatedAlpha(FrameStatePolicy.breathingAlpha(now));
                    invalidate((int) getPaddingLeft(), (int) rowTops[i],
                            getWidth() - getPaddingRight(), (int) (rowTops[i] + rowHeights[i]));
                }
            }
            if (hasActiveRows && isShown() && !reducedMotion
                    && ValueAnimator.areAnimatorsEnabled()) scheduleFrame();
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (displayRows != null && isShown()) for (ScoreboardLedger.Row row : displayRows.rows) {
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
