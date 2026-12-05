package android.text;

public final class SpannableString implements Spanned {
    private final String text;
    private Object span;
    private int spanStart;
    private int spanEnd;
    private int spanFlags;

    public SpannableString(String text) { this.text = text; }

    public void setSpan(Object span, int start, int end, int flags) {
        this.span = span;
        this.spanStart = start;
        this.spanEnd = end;
        this.spanFlags = flags;
    }
    @SuppressWarnings("unchecked")
    public <T> T[] getSpans(int start, int end, Class<T> type) {
        T[] result = (T[]) java.lang.reflect.Array.newInstance(type, type.isInstance(span) && spanStart < end && spanEnd > start ? 1 : 0);
        if (result.length != 0) result[0] = type.cast(span);
        return result;
    }
    public int getSpanStart(Object target) { return target == span ? spanStart : -1; }
    public int getSpanEnd(Object target) { return target == span ? spanEnd : -1; }
    public int getSpanFlags(Object target) { return target == span ? spanFlags : 0; }
    public int length() { return text.length(); }
    public char charAt(int index) { return text.charAt(index); }
    public CharSequence subSequence(int start, int end) { return text.subSequence(start, end); }
    public String toString() { return text; }
}
