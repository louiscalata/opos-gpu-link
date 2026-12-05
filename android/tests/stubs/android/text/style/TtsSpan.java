package android.text.style;

public final class TtsSpan {
    public static final String TYPE_DIGITS = "android.type.digits";

    private final String digits;
    private TtsSpan(String digits) { this.digits = digits; }
    public String getType() { return TYPE_DIGITS; }
    public Args getArgs() { return new Args(digits); }

    public static final String ARG_DIGITS = "android.arg.digits";
    public static final class Args {
        private final String digits;
        private Args(String digits) { this.digits = digits; }
        public String getString(String key) { return ARG_DIGITS.equals(key) ? digits : null; }
    }

    public static final class DigitsBuilder {
        private final String digits;
        public DigitsBuilder(String digits) { this.digits = digits; }
        public TtsSpan build() { return new TtsSpan(digits); }
    }
}
