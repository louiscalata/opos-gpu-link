package android.text;

public final class SpannableString implements Spanned {
    private final String text;
    private Object span;

    public SpannableString(String text) { this.text = text; }

    public void setSpan(Object span, int start, int end, int flags) { this.span = span; }
    public Object getSpan() { return span; }
    public int length() { return text.length(); }
    public char charAt(int index) { return text.charAt(index); }
    public CharSequence subSequence(int start, int end) { return text.subSequence(start, end); }
    public String toString() { return text; }
}
