package android.text.style;

public interface LeadingMarginSpan {
    class Standard implements LeadingMarginSpan {
        public Standard(int margin) {}
        public Standard(int first, int rest) {}
    }
}
