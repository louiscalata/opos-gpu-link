package android.text;

import java.util.ArrayList;
import java.util.List;

public final class SpannableStringBuilder implements Spanned {
    private record Range(Object span, int start, int end) {}
    private final List<Range> spans = new ArrayList<>();
    private final String text;

    public SpannableStringBuilder(String text) { this.text = text; }

    public void setSpan(Object span, int start, int end, int flags) {
        spans.add(new Range(span, start, end));
    }

    public <T> T[] getSpans(int start, int end, Class<T> type) {
        List<T> matches = new ArrayList<>();
        for (Range range : spans) {
            if (range.start < end && start < range.end && type.isInstance(range.span)) {
                matches.add(type.cast(range.span));
            }
        }
        @SuppressWarnings("unchecked")
        T[] result = (T[]) java.lang.reflect.Array.newInstance(type, matches.size());
        return matches.toArray(result);
    }
    public int length() { return text.length(); }
    public char charAt(int index) { return text.charAt(index); }
    public CharSequence subSequence(int start, int end) { return text.subSequence(start, end); }
    public String toString() { return text; }
}
