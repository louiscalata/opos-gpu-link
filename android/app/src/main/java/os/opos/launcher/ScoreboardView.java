package os.opos.launcher;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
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
    private final Typography typography;
    private final Typeface mono;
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
    private float[] frameHeights = new float[0];
    private float[] rowHeights = new float[0];
    private StaticLayout[] names = new StaticLayout[0];
    private StaticLayout[] details = new StaticLayout[0];
    private StaticLayout[] recovery = new StaticLayout[0];
    private StaticLayout waitingLayout;
    private StaticLayout fastestLayout;
    private StaticLayout longestLayout;
    private int summaryWidth;
    private int summaryHeight;
    private int summaryBoxHeight;
    private boolean stackSummary;
    private boolean phoneLaneQueued;
    private final String phoneQueueLabel;
    private Function<String, String> pausePrompt = pane -> "";
    private java.util.function.Predicate<String> retriedLane = pane -> false;
    private final FrameStateDrawable sharedFrame;
    private final Function<ScoreboardLedger.Row, FrameStatePolicy.Frame> frameForRow;

    ScoreboardView(Context context, Typography typography, Typeface jetBrainsMono, int inkColor,
                   int successColor, int errorColor,
                   Function<ScoreboardLedger.Row, FrameStatePolicy.Frame> frameForRow) {
        super(context);
        this.typography = typography;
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
            ScoreboardLedger.Row row = rows.rows.get(i);
            String description = row.accessibilityLabel;
            if (row.state == ScoreboardLedger.State.PAUSED) description += ", " + pausePrompt.apply(row.pane);
            getChildAt(i).setContentDescription(description);
        }
        hasActiveRows = false;
        for (ScoreboardLedger.Row row : rows.rows) hasActiveRows |= FrameStatePolicy.laneState(row.state) == FrameStatePolicy.State.ANSWERING;
        if (hasActiveRows && isShown()) scheduleFrame();
        else frameScheduled = false;
        requestLayout();
        invalidate();
    }

    void setPausePrompt(Function<String, String> prompt) { pausePrompt = prompt; }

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
        boolean waitingLine = phoneLaneQueued && rows > 0;
        float width = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        float gap = 8f * density;
        int contentWidth = Math.max(1, (int) (width - 2 * gap - textSizePx));
        rowTops = new float[rows];
        frameHeights = new float[rows];
        rowHeights = new float[rows];
        names = new StaticLayout[rows];
        details = new StaticLayout[rows];
        recovery = new StaticLayout[rows];
        Typeface serif = typography.face(TypeConfig.body().face);
        sharedFrame.setReaderMarks(typography.readerEnabled());
        waitingLayout = waitingLine
                ? textLayout(phoneQueueLabel, serif, textSizePx, Math.max(1, (int) width), true) : null;
        float top = getPaddingTop();
        for (int i = 0; i < rows; i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            names[i] = textLayout(row.model, serif, textSizePx, contentWidth, true);
            CharSequence metadata = row.where;
            if (row.elapsedMs != null || row.words > 0) {
                String words = getResources().getQuantityString(R.plurals.answer_comparison_words,
                        row.words, row.words);
                metadata = getContext().getString(R.string.answer_comparison_byline,
                        row.where, row.elapsedText(), words);
                metadata = typography.metricText(metadata.toString(), row.elapsedText(), words);
            }
            details[i] = textLayout(metadata, typography.readerEnabled() ? serif : mono, textSizePx * .9f, contentWidth, true);
            rowTops[i] = top;
            frameHeights[i] = Math.max(rowHeightPx,
                    names[i].getHeight() + details[i].getHeight() + 2 * gap);
            rowHeights[i] = frameHeights[i];
            if (row.state == ScoreboardLedger.State.PAUSED) {
                recovery[i] = textLayout(pausePrompt.apply(row.pane), serif, textSizePx, contentWidth, false);
                rowHeights[i] += recovery[i].getHeight() + 2 * gap;
            }
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(Math.max(0, (int) width),
                    MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(
                    Math.round(top + rowHeights[i]) - Math.round(top), MeasureSpec.EXACTLY));
            top += rowHeights[i];
        }
        measureSummary(width, gap);
        float height = top + getPaddingBottom() + summaryHeight
                + (waitingLayout == null ? 0 : waitingLayout.getHeight() + 2 * gap);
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
        float density = getResources().getDisplayMetrics().density;
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float footerTop = getPaddingTop();
        for (int i = 0; i < rowTops.length; i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            float top = rowTops[i];
            float height = frameHeights[i];
            drawRowFrame(canvas, row, left, right, top, height);
            float start = left + 8f * density;
            float textTop = top + (height - names[i].getHeight() - details[i].getHeight()) / 2f;
            int color = row.state == ScoreboardLedger.State.DONE ? FrameStateDrawable.WHITE : ink;
            drawTextLayout(canvas, names[i], start, textTop, color);
            drawTextLayout(canvas, details[i], start, textTop + names[i].getHeight(), color);
            if (recovery[i] != null) {
                drawTextLayout(canvas, recovery[i], start, top + height + 8f * density, ink);
            }
            footerTop = top + rowHeights[i];
        }
        float gap = 8f * density;
        if (fastestLayout != null) drawSummary(canvas, fastestLayout, left, footerTop, gap);
        if (longestLayout != null) {
            float x = fastestLayout == null || stackSummary ? left : left + summaryWidth + gap;
            drawSummary(canvas, longestLayout, x,
                    footerTop + (stackSummary ? summaryBoxHeight : 0), gap);
        }
        if (waitingLayout != null) {
            drawTextLayout(canvas, waitingLayout, left, footerTop + summaryHeight + gap, ink);
        }
    }

    private void measureSummary(float width, float gap) {
        ScoreboardLedger.Row fastest = displayRows == null ? null : displayRows.fastest;
        ScoreboardLedger.Row longest = displayRows == null ? null : displayRows.longest;
        boolean both = fastest != null && longest != null;
        float columnWidth = (width - gap) / 2;
        stackSummary = both && NewspaperLayoutDecision.stackReaderSummaries(
                typography.readerEnabled(), columnWidth - 2 * gap, textSizePx);
        summaryWidth = (int) (both && !stackSummary ? columnWidth : width);
        int textWidth = Math.max(1, (int) (summaryWidth - 2 * gap));
        fastestLayout = fastest == null ? null : summaryLayout(R.string.ledger_fastest_block,
                R.string.reader_ledger_fastest_block, fastest.model, fastest.elapsedText(), textWidth);
        String words = longest == null ? "" : getResources().getQuantityString(
                R.plurals.answer_comparison_words, longest.words, longest.words);
        longestLayout = longest == null ? null : summaryLayout(R.string.ledger_longest_block,
                R.string.reader_ledger_longest_block, longest.model, words, textWidth);
        int fastestHeight = fastestLayout == null ? 0 : fastestLayout.getHeight();
        int longestHeight = longestLayout == null ? 0 : longestLayout.getHeight();
        int textHeight = Math.max(fastestHeight, longestHeight);
        summaryBoxHeight = textHeight == 0 ? 0 : (int) Math.ceil(textHeight + 3 * gap);
        summaryHeight = stackSummary ? 2 * summaryBoxHeight : summaryBoxHeight;
    }

    private void drawSummary(Canvas canvas, StaticLayout text, float x, float top, float gap) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(ink);
        paint.setStrokeWidth(1f);
        canvas.drawRect(x + .5f, top + gap + .5f, x + summaryWidth - .5f,
                top + summaryBoxHeight - .5f, paint);
        drawTextLayout(canvas, text, x + gap, top + 2 * gap, ink);
    }

    private StaticLayout summaryLayout(int standard, int reader, String model, String metric, int width) {
        boolean enabled = typography.readerEnabled();
        String summary = getContext().getString(enabled ? reader : standard, model, metric);
        return textLayout(typography.metricText(summary, metric),
                typography.face(TypeConfig.body().face), textSizePx, width, true);
    }

    private StaticLayout textLayout(CharSequence text, Typeface face, float size, int width, boolean label) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(face);
        paint.setTextSize(size);
        boolean reader = typography.readerEnabled();
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width);
        if (reader) {
            paint.setLetterSpacing(label ? TypeConfig.READER_LABEL_TRACKING : TypeConfig.READER_BODY_TRACKING);
            builder.setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(android.text.TextDirectionHeuristics.LTR)
                    .setLineSpacing(Math.round(size * TypeConfig.READER_LEADING)
                            - paint.getFontMetricsInt(null), 1f);
        }
        return builder.build();
    }

    private static void drawTextLayout(Canvas canvas, StaticLayout text, float x, float y, int color) {
        text.getPaint().setColor(color);
        int save = canvas.save();
        canvas.translate(x, y);
        text.draw(canvas);
        canvas.restoreToCount(save);
    }

    private void drawRowFrame(Canvas canvas, ScoreboardLedger.Row row,
                              float left, float right, float top, float height) {
        sharedFrame.setTextSize(textSizePx);
        sharedFrame.setRetried(retriedLane.test(row.pane));
        FrameStatePolicy.Frame frame = frameForRow.apply(row);
        sharedFrame.setFrame(frame);
        sharedFrame.draw(canvas, left, top, right, top + height, frame);
    }

    void setReducedMotion(boolean off) {
        reducedMotion = off;
        if (hasActiveRows && isShown()) scheduleFrame();
        invalidate();
    }

    private void scheduleFrame() {
        if (frameScheduled || !isAttachedToWindow() || reducedMotion
                || !ValueAnimator.areAnimatorsEnabled()) return;
        frameScheduled = true;
        postOnAnimation(() -> {
            frameScheduled = false;
            invalidate();
            if (hasActiveRows && isShown() && !reducedMotion
                    && ValueAnimator.areAnimatorsEnabled()) scheduleFrame();
        });
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (displayRows != null && isShown()) for (ScoreboardLedger.Row row : displayRows.rows) {
            if (FrameStatePolicy.laneState(row.state) == FrameStatePolicy.State.ANSWERING) { scheduleFrame(); break; }
        }
    }

    @Override protected void onDetachedFromWindow() {
        frameScheduled = false;
        super.onDetachedFromWindow();
    }

}
