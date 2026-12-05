package android.text.style;

public final class TtsSpan {
    public final String digits;

    private TtsSpan(String digits) { this.digits = digits; }

    public static final class DigitsBuilder {
        private final String digits;
        public DigitsBuilder(String digits) { this.digits = digits; }
        public TtsSpan build() { return new TtsSpan(digits); }
    }
}
