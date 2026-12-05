package android.text;

import android.graphics.Paint;

public final class StaticLayout {
    private final int lines;
    private final CharSequence text;
    private final Paint paint;
    private final float extra;
    private StaticLayout(int lines, CharSequence text, Paint paint, float extra) {
        this.lines = lines;
        this.text = text;
        this.paint = paint;
        this.extra = extra;
    }
    public Paint getPaint() { return paint; }
    public CharSequence getText() { return text; }
    public int getHeight() { return lines * paint.getFontMetricsInt(null) + Math.round((lines - 1) * extra); }
    public void draw(android.graphics.Canvas canvas) { canvas.drawText(text.toString(), 0, 0, paint); }
    public int getLineCount() { return lines; }

    public static final class Builder {
        private final int lines;
        private final CharSequence text;
        private final Paint paint;
        private float extra;
        private int maxLines = Integer.MAX_VALUE;
        private Builder(int lines, CharSequence text, Paint paint) {
            this.lines = lines;
            this.text = text;
            this.paint = paint;
        }
        public Builder setAlignment(Layout.Alignment alignment) { return this; }
        public Builder setTextDirection(Object direction) { return this; }
        public Builder setLineSpacing(float extra, float multiplier) { this.extra = extra; return this; }
        public static Builder obtain(CharSequence text, int start, int end, Paint paint, int width) {
            CharSequence value = text.subSequence(start, end);
            int count = 0;
            for (String line : value.toString().split("\\n", -1)) {
                count += Math.max(1, (int) Math.ceil(paint.getTextWidth(line) / Math.max(1, width)));
            }
            return new Builder(count, value, paint);
        }
        public Builder setBreakStrategy(int strategy) { return this; }
        public Builder setHyphenationFrequency(int frequency) { return this; }
        public Builder setMaxLines(int lines) { maxLines = lines; return this; }
        public Builder setEllipsize(TextUtils.TruncateAt where) { return this; }
        public Builder setEllipsizedWidth(int width) { return this; }
        public StaticLayout build() {
            return new StaticLayout(Math.min(lines, maxLines), text, paint, extra);
        }
    }
}
