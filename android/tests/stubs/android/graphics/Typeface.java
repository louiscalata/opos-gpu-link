package android.graphics;

public class Typeface {
    public static final Typeface DEFAULT_BOLD = new Typeface();
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static Typeface create(String family, int style) { return new Typeface(); }
    public boolean isBold() { return false; }
}
