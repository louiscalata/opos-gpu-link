package android.text;
public final class Layout {
    public enum Alignment { ALIGN_NORMAL }
    public static final int JUSTIFICATION_MODE_NONE = 0;
    public static final int JUSTIFICATION_MODE_INTER_WORD = 1;
    public static float getDesiredWidth(CharSequence text, TextPaint paint) {
        return paint.getTextWidth(text.toString());
    }
    public static final int BREAK_STRATEGY_HIGH_QUALITY = 1;
    public static final int HYPHENATION_FREQUENCY_NONE = 0;
}
