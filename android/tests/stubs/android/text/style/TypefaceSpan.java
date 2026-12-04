package android.text.style;

import android.graphics.Typeface;
import android.text.TextPaint;

public class TypefaceSpan {
    private final Typeface face;

    public TypefaceSpan(Typeface face) { this.face = face; }
    public void updateDrawState(TextPaint paint) { paint.setTypeface(face); }
    public void updateMeasureState(TextPaint paint) { paint.setTypeface(face); }
}
