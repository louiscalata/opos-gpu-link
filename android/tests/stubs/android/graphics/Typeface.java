package android.graphics;

public class Typeface {
    public static final Typeface DEFAULT_BOLD = new Typeface();
    public static final Typeface MONOSPACE = new Typeface();
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static Typeface create(String family, int style) { return new Typeface(); }
    private int weight = 400;
    public static Typeface create(Typeface family, int style) {
        Typeface typeface = new Typeface();
        typeface.weight = style == BOLD ? 700 : family.getWeight();
        return typeface;
    }
    public boolean isItalic() { return false; }
    public int getWeight() { return weight; }
    public boolean isBold() { return weight >= 700; }
}
