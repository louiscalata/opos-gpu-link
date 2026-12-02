package android.text;

import android.graphics.Paint;

public final class StaticLayout {
    private final int lines;
    private StaticLayout(int lines) { this.lines = lines; }
    public int getLineCount() { return lines; }

    public static final class Builder {
        private final int lines;
        private Builder(int lines) { this.lines = lines; }
        public static Builder obtain(CharSequence text, int start, int end, Paint paint, int width) {
            float advance = paint.getTextWidth(text.subSequence(start, end).toString());
            return new Builder(Math.max(1, (int) Math.ceil(advance / width)));
        }
        public Builder setBreakStrategy(int strategy) { return this; }
        public Builder setHyphenationFrequency(int frequency) { return this; }
        public StaticLayout build() { return new StaticLayout(lines); }
    }
}
