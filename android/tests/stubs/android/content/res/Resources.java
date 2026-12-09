package android.content.res;

import android.graphics.Typeface;
import android.util.DisplayMetrics;

public class Resources {
    private final java.util.Map<Integer, Typeface> fonts = new java.util.HashMap<>();

    private final DisplayMetrics metrics = new DisplayMetrics();
    public DisplayMetrics getDisplayMetrics() { return metrics; }
    public String getQuantityString(int id, int quantity, Object... args) { return quantity + " words"; }
    public Typeface getFont(int id) { return fonts.computeIfAbsent(id, key -> new Typeface()); }
}
