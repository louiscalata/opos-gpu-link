package os.opos.launcher;

import android.content.Context;
import android.text.Layout;
import android.text.Spanned;
import android.text.StaticLayout;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.widget.TextView;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/** Fits the question before its measured height positions the answers below it. */
public final class QuestionHeadlineView extends TextView {
    private IntConsumer applyType;
    private int baseSp, floorSp, minLines, maxLines, minHeightPx;
    private int fittedWidth = -1;
    private boolean needsFit = true;

    QuestionHeadlineView(Context context) {
        this(context, null);
    }

    public QuestionHeadlineView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    boolean setHeadline(String formatted, Supplier<CharSequence> styleText) {
        if (formatted.contentEquals(getText()) && getText() instanceof Spanned) return false;
        setText(styleText.get());
        return true;
    }

    void configure(int baseSp, int floorSp, int minLines, int maxLines, int minHeightPx,
                   IntConsumer applyType) {
        this.baseSp = baseSp;
        this.floorSp = floorSp;
        this.minLines = minLines;
        this.maxLines = maxLines;
        this.minHeightPx = minHeightPx;
        this.applyType = applyType;
        setAutoSizeTextTypeWithDefaults(AUTO_SIZE_TEXT_TYPE_NONE);
        setIncludeFontPadding(true);
        setSingleLine(false);
        setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY);
        setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
        setEllipsize(null);
        // maxLines is a fitting target. Even at the minimum size, show the entire question.
        needsFit = true;
        requestLayout();
    }

    @Override protected void onTextChanged(CharSequence text, int start, int before, int count) {
        super.onTextChanged(text, start, before, count);
        if (applyType != null && !needsFit) {
            needsFit = true;
            requestLayout();
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = Math.max(0, MeasureSpec.getSize(widthMeasureSpec)
                - getPaddingLeft() - getPaddingRight());
        if (applyType != null && (needsFit || fittedWidth != width)) {
            needsFit = true;
            fit(width);
            fittedWidth = width;
            needsFit = false;
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private void fit(int width) {
        int sizeSp = baseSp;
        while (true) {
            applyType.accept(sizeSp);
            int lines = lineCount(getText(), width);
            int next = QuestionHeadline.shrinkSp(sizeSp, floorSp, lines, maxLines);
            if (next == sizeSp) break;
            sizeSp = next;
        }
        applyMinHeight(sizeSp);
    }

    private void applyMinHeight(int sizeSp) {
        var metrics = getResources().getDisplayMetrics();
        int linePx = Math.max(Math.round(20 * metrics.density), Math.max(getLineHeight(),
                Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                        sizeSp * QuestionHeadline.LEADING, metrics))));
        int min = Math.max(minHeightPx, linePx * minLines);
        setMinHeight(min);
        setMinimumHeight(min);
    }

    private int lineCount(CharSequence text, int width) {
        if (text.length() == 0 || width <= 0) return 1;
        return StaticLayout.Builder.obtain(text, 0, text.length(), getPaint(), width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(getLineSpacingExtra(), getLineSpacingMultiplier())
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build().getLineCount();
    }
}
