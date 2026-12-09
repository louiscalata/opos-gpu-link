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
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/** Text-only ledger renderer. Supply the bundled JetBrains Mono face and theme colors. */
final class ScoreboardView extends ViewGroup {
    interface RowClickListener {
        void onRowClick(String pane);
    }

    record RowRetry(String label, boolean enabled) {}

    private Map<String, RowRetry> rowRetries = Collections.emptyMap();
    private RowClickListener rowRetryListener;
    private StaticLayout[] retryLabels = new StaticLayout[0];
    private int[] retryWidths = new int[0];

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ScoreboardLedger.DisplayRows displayRows;
    private ScoreboardLedger.DisplayRows measuredRows;
    private boolean offline;
    private final Runnable animationTick = this::animateFrame;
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
    private final View fastestTarget;
    private final View longestTarget;
    private StaticLayout fastestLayout;
    private StaticLayout longestLayout;
    private int summaryWidth;
    private int summaryHeight;
    private int summaryBoxHeight;
    private boolean stackSummary;
    private boolean compact;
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
        waitingStroke = DesignTokens.active == null ? 0xFF5C5C5C
                : UiPalette.argb(DesignTokens.active.hairline);
        setWillNotDraw(false);
        phoneQueueLabel = context.getString(R.string.scoreboard_phone_queue);
        this.frameForRow = frameForRow;
        fastestTarget = addSummaryTarget();
        longestTarget = addSummaryTarget();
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
        ScoreboardLedger.DisplayRows previous = displayRows;
        displayRows = rows;
        while (rowTargetCount() > 2 * rows.rows.size()) {
            int last = rowTargetCount() - 1;
            getChildAt(last).cancelPendingInputEvents();
            removeViewAt(last);
        }
        while (rowTargetCount() < 2 * rows.rows.size()) {
            int index = rowTargetCount() / 2;
            addRowTargets(index, rows.jumpTarget(index));
        }
        for (int i = 0; i < rows.rows.size(); i++) {
            String pane = rows.jumpTarget(i);
            if (previous != null && i < previous.rows.size() && !pane.equals(previous.jumpTarget(i))) {
                rowTarget(i).cancelPendingInputEvents();
                retryTarget(i).cancelPendingInputEvents();
                removeViewAt(2 * i + 1);
                removeViewAt(2 * i);
                addRowTargets(i, pane);
            }
        }
        updateRowDescriptions();
        updateRetryTargets();
        hasActiveRows = false;
        for (ScoreboardLedger.Row row : rows.rows) hasActiveRows |= FrameStatePolicy.laneState(row.state) == FrameStatePolicy.State.ANSWERING;
        if (hasActiveRows) scheduleFrame();
        else stopFrame();
        requestLayout();
        invalidate();
    }

    private void addRowTargets(int index, String pane) {
        addTarget(2 * index)
                .setOnClickListener(view -> {
                    if (rowClickListener != null && index < displayRows.rows.size() && rowTarget(index) == view) {
                        rowClickListener.onRowClick(pane);
                    }
                });
        Button retry = addTarget(2 * index);
        retry.setOnClickListener(view -> {
            RowRetry action = rowRetries.get(pane);
            if (!offline && index < rowTargetCount() / 2 && retryTarget(index) == view
                    && rowRetryListener != null
                    && action != null && action.enabled()) {
                rowRetryListener.onRowClick(pane);
            }
        });
    }

    private Button addTarget(int index) {
        Button target = new Button(getContext());
        target.setBackground(null);
        addView(target, index, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return target;
    }

    private View addSummaryTarget() {
        View target = new View(getContext()) {
            @Override public CharSequence getAccessibilityClassName() {
                return isClickable() ? Button.class.getName() : super.getAccessibilityClassName();
            }
        };
        target.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        target.setScreenReaderFocusable(true);
        target.setVisibility(GONE);
        addView(target, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        return target;
    }

    private void clickSummary(boolean fastest) {
        if (DesignTokens.active == null || displayRows == null || rowClickListener == null) return;
        ScoreboardLedger.Row row = fastest ? displayRows.fastest : displayRows.longest;
        if (row != null) rowClickListener.onRowClick(row.pane);
    }

    private int rowTargetCount() { return getChildCount() - 2; }

    private View retryTarget(int row) { return getChildAt(2 * row); }

    private View rowTarget(int row) { return getChildAt(2 * row + 1); }

    void setRowRetryListener(RowClickListener listener) {
        rowRetryListener = listener;
    }

    void setRowRetries(Map<String, RowRetry> retries) {
        if (rowRetries.equals(retries)) return;
        rowRetries = new HashMap<>(retries);
        updateRetryTargets();
        requestLayout();
        invalidate();
    }

    private void updateRetryTargets() {
        if (displayRows == null) return;
        for (int i = 0; i < displayRows.rows.size(); i++) {
            RowRetry action = rowRetries.get(displayRows.jumpTarget(i));
            View target = retryTarget(i);
            target.setContentDescription(action == null ? null : getContext().getString(
                    R.string.lane_retry_description, displayRows.rows.get(i).model));
            target.setVisibility(action == null ? GONE : VISIBLE);
            target.setEnabled(!offline && action != null && action.enabled());
        }
    }

    void setOffline(boolean value) {
        if (offline == value) return;
        offline = value;
        updateRowDescriptions();
        updateRetryTargets();
        if (offline) stopFrame();
        else scheduleFrame();
        requestLayout();
        invalidate();
    }

    private boolean stale(ScoreboardLedger.Row row) {
        return offline && switch (row.state) {
            case WORKING, WARMING, QUEUED -> true;
            default -> false;
        };
    }

    private void updateRowDescriptions() {
        if (displayRows == null) return;
        boolean announcePhoneQueue = showsPhoneQueue();
        for (int i = 0; i < displayRows.rows.size(); i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            String description = stale(row) ? row.model + ", " + row.where + ", "
                    + getContext().getString(R.string.stale_snapshot) : row.accessibilityLabel;
            if (row.state == ScoreboardLedger.State.PAUSED) description += ", " + pausePrompt.apply(row.pane);
            if (announcePhoneQueue && row.isQueuedPhone()) description += ", " + phoneQueueLabel;
            rowTarget(i).setContentDescription(description);
        }
    }

    void setPausePrompt(Function<String, String> prompt) { pausePrompt = prompt; }

    void setRetriedLane(java.util.function.Predicate<String> retriedLane) {
        this.retriedLane = retriedLane;
    }

    void setPhoneLaneQueued(boolean queued) {
        if (phoneLaneQueued != queued) {
            phoneLaneQueued = queued;
            updateRowDescriptions();
        }
        requestLayout();
        invalidate();
    }

    private boolean showsPhoneQueue() {
        return !offline && phoneLaneQueued && displayRows != null && !displayRows.rows.isEmpty();
    }

    void setRowClickListener(RowClickListener listener) {
        rowClickListener = listener;
    }

    void setCompact(boolean value) {
        if (compact == value) return;
        compact = value;
        requestLayout();
        invalidate();
    }

    static String comparisonByline(Context context, String place, String elapsed, String words) {
        return elapsed.isEmpty()
                ? context.getString(R.string.answer_comparison_byline_untimed, place, words)
                : context.getString(R.string.answer_comparison_byline, place, elapsed, words);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        textSizePx = 12f * scaled;
        rowHeightPx = Math.max(48f * density, textSizePx * 2.4f);
        int rows = displayRows == null ? 0 : displayRows.rows.size();
        float width = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        float gap = 8f * density;
        int contentWidth = Math.max(1, (int) (width - 2 * gap - textSizePx));
        rowTops = new float[rows];
        frameHeights = new float[rows];
        rowHeights = new float[rows];
        retryLabels = new StaticLayout[rows];
        retryWidths = new int[rows];
        names = new StaticLayout[rows];
        details = new StaticLayout[rows];
        recovery = new StaticLayout[rows];
        Typeface serif = typography.face(TypeConfig.body().face);
        sharedFrame.setReaderMarks(typography.readerEnabled());
        waitingLayout = showsPhoneQueue()
                ? textLayout(phoneQueueLabel, serif, textSizePx, Math.max(1, (int) width), true) : null;
        float top = getPaddingTop();
        float rowGap = DesignTokens.active == null || compact ? 0 : Space.S * density;
        for (int i = 0; i < rows; i++) {
            if (i > 0) top += rowGap;
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            RowRetry action = rowRetries.get(row.pane);
            if (action != null) {
                TextPaint labelPaint = textPaint(serif, textSizePx, true);
                retryWidths[i] = LedgerRetryPolicy.width(contentWidth,
                        Layout.getDesiredWidth(action.label(), labelPaint), gap, density);
                retryLabels[i] = textLayout(action.label(), labelPaint, textSizePx,
                        Math.max(1, retryWidths[i] - (int) (2 * gap)));
            }
            int rowTextWidth = Math.max(1, contentWidth
                    - (int) Math.ceil(LedgerRetryPolicy.textOffset(retryWidths[i], gap)));
            names[i] = textLayout(row.model, serif, textSizePx, rowTextWidth, true);
            String place = row.state == ScoreboardLedger.State.DONE
                    ? row.where : row.where + " · " + row.state.word();
            CharSequence metadata = place;
            String elapsed = row.bylineElapsedText();
            if (!elapsed.isEmpty() || row.words > 0) {
                String words = getResources().getQuantityString(
                        R.plurals.answer_comparison_words, row.words, row.words);
                metadata = typography.metricText(comparisonByline(getContext(), place, elapsed, words),
                        elapsed, words);
            }
            if (stale(row)) metadata = getContext().getString(R.string.stale_snapshot);
            details[i] = textLayout(metadata, typography.readerEnabled() ? serif : mono, textSizePx * .9f, rowTextWidth, true);
            rowTops[i] = top;
            frameHeights[i] = Math.max(rowHeightPx,
                    names[i].getHeight() + details[i].getHeight() + 2 * gap);
            if (action != null) {
                frameHeights[i] = Math.max(frameHeights[i], retryLabels[i].getHeight() + 2 * gap);
                retryTarget(i).measure(MeasureSpec.makeMeasureSpec(retryWidths[i], MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.round(top + frameHeights[i]) - Math.round(top),
                                MeasureSpec.EXACTLY));
            }
            rowHeights[i] = frameHeights[i];
            if (row.state == ScoreboardLedger.State.PAUSED) {
                recovery[i] = textLayout(pausePrompt.apply(row.pane), serif, textSizePx, contentWidth, false);
                rowHeights[i] += recovery[i].getHeight() + 2 * gap;
            }
            int rowTargetWidth = (int) width - retryEnd(i, gap);
            rowTarget(i).measure(MeasureSpec.makeMeasureSpec(Math.max(0, rowTargetWidth),
                    MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(
                    Math.round(top + rowHeights[i]) - Math.round(top), MeasureSpec.EXACTLY));
            top += rowHeights[i];
        }
        measuredRows = displayRows;
        measureSummary(width, gap);
        float height = top + getPaddingBottom() + summaryHeight
                + (waitingLayout == null ? 0 : waitingLayout.getHeight() + 2 * gap);
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec),
                resolveSize((int) Math.ceil(height), heightMeasureSpec));
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        if (measuredRows != displayRows) return;
        int footer = getPaddingTop();
        float gap = 8f * getResources().getDisplayMetrics().density;
        for (int i = 0; i < rowTops.length; i++) {
            int x = getPaddingLeft();
            int y = Math.round(rowTops[i]);
            View retry = retryTarget(i);
            if (retryWidths[i] > 0) {
                int retryLeft = x + (int) gap;
                retry.layout(retryLeft, y, retryLeft + retryWidths[i], y + retry.getMeasuredHeight());
            }
            View row = rowTarget(i);
            row.layout(x + retryEnd(i, gap), y, getWidth() - getPaddingRight(),
                    y + row.getMeasuredHeight());
            footer = Math.round(rowTops[i] + rowHeights[i]);
        }
        int x = getPaddingLeft();
        layoutSummaryTarget(fastestTarget, x, footer, gap);
        layoutSummaryTarget(longestTarget,
                fastestLayout == null || stackSummary ? x : x + summaryWidth + (int) gap,
                footer + (stackSummary ? summaryBoxHeight : 0), gap);
    }

    private int retryEnd(int row, float gap) {
        return retryWidths[row] == 0 ? 0 : (int) gap + retryWidths[row];
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (displayRows == null || measuredRows != displayRows) return;
        float density = getResources().getDisplayMetrics().density;
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float footerTop = getPaddingTop();
        for (int i = 0; i < rowTops.length; i++) {
            ScoreboardLedger.Row row = displayRows.rows.get(i);
            float top = rowTops[i];
            float height = frameHeights[i];
            drawRowFrame(canvas, row, left, right, top, height);
            float gap = 8f * density;
            float start = left + gap;
            float textTop = top + (height - names[i].getHeight() - details[i].getHeight()) / 2f;
            int color = row.state == ScoreboardLedger.State.DONE && DesignTokens.active == null
                    ? FrameStateDrawable.WHITE : ink;
            if (retryLabels[i] != null) {
                drawRetry(canvas, retryLabels[i], retryTarget(i), top, height, gap, color);
            }
            float textStart = start + LedgerRetryPolicy.textOffset(retryWidths[i], gap);
            drawTextLayout(canvas, names[i], textStart, textTop, color);
            drawTextLayout(canvas, details[i], textStart, textTop + names[i].getHeight(), color);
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

    private void drawRetry(Canvas canvas, StaticLayout label, View target,
                           float top, float height, float gap, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        float density = getResources().getDisplayMetrics().density;
        float halfStroke = density / 2f;
        paint.setStrokeWidth(density);
        if (!target.isEnabled()) paint.setAlpha(180);
        float inset = gap / 2;
        canvas.drawRect(target.getLeft() + halfStroke, top + inset,
                target.getRight() - halfStroke, top + height - inset, paint);
        drawTextLayout(canvas, label, target.getLeft() + gap,
                top + (height - label.getHeight()) / 2f, paint.getColor());
    }

    private void measureSummary(float width, float gap) {
        ScoreboardLedger.Row fastest = displayRows == null ? null : displayRows.fastest;
        ScoreboardLedger.Row longest = displayRows == null ? null : displayRows.longest;
        boolean compactSummary = compact && DesignTokens.active != null;
        boolean both = fastest != null && longest != null;
        float columnWidth = (width - gap) / 2;
        stackSummary = !compactSummary && both && NewspaperLayoutDecision.stackReaderSummaries(
                typography.readerEnabled(), columnWidth - 2 * gap, textSizePx);
        summaryWidth = (int) (both && !stackSummary ? columnWidth : width);
        int textWidth = Math.max(1, (int) (summaryWidth - 2 * gap));
        fastestLayout = fastest == null ? null : compactSummary
                ? compactSummaryLayout(R.string.ledger_fastest_inline,
                        R.string.reader_ledger_fastest_inline, R.string.ledger_fastest_block,
                        R.string.reader_ledger_fastest_block, fastest.model,
                        fastest.elapsedText(), textWidth)
                : summaryLayout(R.string.ledger_fastest_block,
                        R.string.reader_ledger_fastest_block, fastest.model,
                        fastest.elapsedText(), textWidth);
        String words = longest == null ? "" : getResources().getQuantityString(
                R.plurals.answer_comparison_words, longest.words, longest.words);
        longestLayout = longest == null ? null : compactSummary
                ? compactSummaryLayout(R.string.ledger_longest_inline,
                        R.string.reader_ledger_longest_inline, R.string.ledger_longest_block,
                        R.string.reader_ledger_longest_block, longest.model, words, textWidth)
                : summaryLayout(R.string.ledger_longest_block,
                        R.string.reader_ledger_longest_block, longest.model, words, textWidth);
        int fastestHeight = fastestLayout == null ? 0 : fastestLayout.getHeight();
        int longestHeight = longestLayout == null ? 0 : longestLayout.getHeight();
        int textHeight = Math.max(fastestHeight, longestHeight);
        boolean actionableSummary = textHeight > 0 && DesignTokens.active != null;
        int targetMinimum = actionableSummary
                ? (int) Math.ceil(48f * getResources().getDisplayMetrics().density
                        + (compactSummary ? 0 : gap)) : 0;
        summaryBoxHeight = textHeight == 0 ? 0 : compactSummary
                ? Math.max(targetMinimum, (int) Math.ceil(textHeight + 2 * gap))
                : Math.max(targetMinimum, (int) Math.ceil(textHeight + 3 * gap));
        summaryHeight = stackSummary ? 2 * summaryBoxHeight : summaryBoxHeight;
        CharSequence fastestDescription = fastestLayout == null ? null : compactSummary
                ? summaryText(R.string.ledger_fastest_inline,
                        R.string.reader_ledger_fastest_inline, fastest.model,
                        fastest.elapsedText()) : fastestLayout.getText();
        CharSequence longestDescription = longestLayout == null ? null : compactSummary
                ? summaryText(R.string.ledger_longest_inline,
                        R.string.reader_ledger_longest_inline, longest.model, words)
                : longestLayout.getText();
        measureSummaryTarget(fastestTarget, fastestLayout, fastestDescription,
                gap, compactSummary, true);
        measureSummaryTarget(longestTarget, longestLayout, longestDescription,
                gap, compactSummary, false);
    }

    private void measureSummaryTarget(View target, StaticLayout text, CharSequence description,
                                      float gap, boolean compactSummary, boolean fastest) {
        target.setVisibility(text == null ? GONE : VISIBLE);
        target.setContentDescription(description);
        boolean actionable = text != null && DesignTokens.active != null;
        target.setOnClickListener(actionable ? view -> clickSummary(fastest) : null);
        target.setClickable(actionable);
        target.setFocusable(actionable);
        if (text != null) {
            target.measure(MeasureSpec.makeMeasureSpec(summaryWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(summaryBoxHeight
                            - (compactSummary ? 0 : (int) gap), MeasureSpec.EXACTLY));
        }
    }

    private void layoutSummaryTarget(View target, int x, int y, float gap) {
        if (target.getVisibility() != VISIBLE) return;
        int inset = compact && DesignTokens.active != null ? 0 : (int) gap;
        target.layout(x, y + inset, x + summaryWidth, y + summaryBoxHeight);
    }

    private void drawSummary(Canvas canvas, StaticLayout text, float x, float top, float gap) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(ink);
        float density = getResources().getDisplayMetrics().density;
        float halfStroke = density / 2f;
        paint.setStrokeWidth(density);
        DesignTokens look = DesignTokens.active;
        if (look != null) {
            float radius = look.radiusDp * density;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiPalette.argb(look.raised));
            canvas.drawRoundRect(x, top + gap, x + summaryWidth, top + summaryBoxHeight,
                    radius, radius, paint);
        } else {
            canvas.drawRect(x + halfStroke, top + gap + halfStroke,
                    x + summaryWidth - halfStroke, top + summaryBoxHeight - halfStroke, paint);
        }
        drawTextLayout(canvas, text, x + gap, top + 2 * gap, ink);
    }

    private StaticLayout compactSummaryLayout(int standardInline, int readerInline,
                                              int standardBlock, int readerBlock,
                                              String model, String metric, int width) {
        boolean enabled = typography.readerEnabled();
        TextPaint paint = textPaint(typography.face(TypeConfig.body().face), textSizePx, true);
        String summary = getContext().getString(enabled ? readerInline : standardInline,
                model, metric);
        String fitted = fitSummaryModel(summary, model, metric, width, paint);
        boolean singleLine = fitted != null;
        if (!singleLine) {
            summary = getContext().getString(enabled ? readerBlock : standardBlock, model, metric);
            fitted = fitSummaryModel(summary, model, metric, width, paint);
        }
        if (fitted == null) fitted = summary;
        return summaryLayout(typography.metricText(fitted, metric), paint, width, singleLine);
    }

    private String fitSummaryModel(String summary, String model, String metric,
                                   int width, TextPaint paint) {
        int modelStart = summary.indexOf(model);
        if (modelStart < 0) return null;
        String prefix = summary.substring(0, modelStart);
        String suffix = summary.substring(modelStart + model.length());
        int lineStart = prefix.lastIndexOf('\n') + 1;
        float available = width - Layout.getDesiredWidth(prefix.substring(lineStart), paint)
                - Layout.getDesiredWidth(typography.metricText(suffix, metric), paint);
        String fittedModel = ellipsizeModel(model, available, paint);
        return fittedModel == null ? null : prefix + fittedModel + suffix;
    }

    private static String ellipsizeModel(String model, float available, TextPaint paint) {
        if (Layout.getDesiredWidth(model, paint) <= available) return model;
        String ellipsis = "\u2026";
        if (Layout.getDesiredWidth(ellipsis, paint) > available) return null;
        int end = model.length();
        while (end > 0
                && Layout.getDesiredWidth(model.substring(0, end) + ellipsis, paint) > available) {
            end--;
        }
        return model.substring(0, end) + ellipsis;
    }

    private StaticLayout summaryLayout(int standard, int reader, String model, String metric,
                                       int width) {
        TextPaint paint = textPaint(typography.face(TypeConfig.body().face), textSizePx, true);
        return summaryLayout(summaryText(standard, reader, model, metric), paint, width, false);
    }

    private CharSequence summaryText(int standard, int reader, String model, String metric) {
        String summary = getContext().getString(typography.readerEnabled() ? reader : standard,
                model, metric);
        return typography.metricText(summary, metric);
    }

    private StaticLayout summaryLayout(CharSequence text, TextPaint paint, int width,
                                       boolean singleLine) {
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width);
        if (singleLine) builder.setMaxLines(1);
        if (typography.readerEnabled()) {
            builder.setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(android.text.TextDirectionHeuristics.LTR)
                    .setLineSpacing(Math.round(textSizePx * TypeConfig.READER_LEADING)
                            - paint.getFontMetricsInt(null), 1f);
        }
        return builder.build();
    }

    private TextPaint textPaint(Typeface face, float size, boolean label) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(face);
        paint.setTextSize(size);
        if (typography.readerEnabled()) {
            paint.setLetterSpacing(label ? TypeConfig.READER_LABEL_TRACKING : TypeConfig.READER_BODY_TRACKING);
        }
        return paint;
    }

    private StaticLayout textLayout(CharSequence text, Typeface face, float size, int width, boolean label) {
        return textLayout(text, textPaint(face, size, label), size, width);
    }

    private StaticLayout textLayout(CharSequence text, TextPaint paint, float size, int width) {
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width);
        if (typography.readerEnabled()) {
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
        FrameStatePolicy.Frame frame = stale(row)
                ? FrameStatePolicy.resolve(FrameStatePolicy.State.STOPPED, true, false, 0, 0)
                : frameForRow.apply(row);
        sharedFrame.setFrame(frame);
        sharedFrame.draw(canvas, left, top, right, top + height, frame);
    }

    void setReducedMotion(boolean off) {
        reducedMotion = off;
        if (off) stopFrame();
        else scheduleFrame();
        invalidate();
    }

    private void scheduleFrame() {
        if (frameScheduled || offline || !hasActiveRows || !isAttachedToWindow()
                || !isShown() || getWindowVisibility() != VISIBLE || reducedMotion || !ValueAnimator.areAnimatorsEnabled()) return;
        frameScheduled = true;
        postOnAnimation(animationTick);
    }

    private void animateFrame() {
        frameScheduled = false;
        invalidate();
        scheduleFrame();
    }

    private void stopFrame() {
        if (animationTick != null) removeCallbacks(animationTick);
        frameScheduled = false;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        scheduleFrame();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) scheduleFrame();
        else stopFrame();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) scheduleFrame();
        else stopFrame();
    }

    @Override protected void onDetachedFromWindow() {
        stopFrame();
        super.onDetachedFromWindow();
    }

}
