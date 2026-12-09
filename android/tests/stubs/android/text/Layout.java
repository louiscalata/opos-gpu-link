package android.text;
public final class Layout {
    private final int lineHeight;
    private final int[] lineStarts;

    public Layout(int lineHeight, int... lineStarts) {
        this.lineHeight = lineHeight;
        this.lineStarts = lineStarts;
    }

    public int getLineCount() { return lineStarts.length; }
    public int getLineTop(int line) { return line * lineHeight; }
    public int getLineStart(int line) { return lineStarts[line]; }
    public int getLineForVertical(int y) { return Math.max(0, Math.min(y / lineHeight, getLineCount() - 1)); }
    public int getLineForOffset(int offset) {
        int line = getLineCount() - 1;
        while (line > 0 && lineStarts[line] > offset) line--;
        return line;
    }

    public enum Alignment { ALIGN_NORMAL }
    public static final int JUSTIFICATION_MODE_NONE = 0;
    public static final int JUSTIFICATION_MODE_INTER_WORD = 1;
    public static float getDesiredWidth(CharSequence text, TextPaint paint) {
        return paint.getTextWidth(text.toString());
    }
    public static final int BREAK_STRATEGY_HIGH_QUALITY = 1;
    public static final int HYPHENATION_FREQUENCY_NONE = 0;
}
