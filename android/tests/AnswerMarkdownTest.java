package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.TextPaint;
import android.text.style.TypefaceSpan;

public final class AnswerMarkdownTest {
    public static void main(String[] args) {
        Typography typography = new Typography(new Context());
        Typeface mono = typography.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM);
        Typeface bold = typography.face(TypeConfig.emphasisFace(TypeConfig.body().face));
        Typeface italic = typography.face(TypeConfig.italicFace(TypeConfig.body().face));
        check(italic, face(typography, "**bold *italic* text**", "italic", false));
        check(bold, face(typography, "**bold `code` text**", "bold", false));
        check(mono, face(typography, "**bold `code` text**", "code", false));
        check(mono, face(typography, "# Heading with `code`", "code", false));
    }

    private static Typeface face(Typography typography, String raw, String word, boolean answer) {
        TextPaint paint = new TextPaint(0);
        SpannableString text = (SpannableString) AnswerMarkdown.render(
                raw, paint, typography, answer, false);
        int offset = text.toString().indexOf(word);
        if (offset < 0) throw new AssertionError("Missing " + word + " in " + text);
        for (TypefaceSpan span : text.getSpans(offset, offset + word.length(), TypefaceSpan.class)) {
            span.updateMeasureState(paint);
        }
        Typeface measured = paint.getTypeface();
        paint.setTypeface(null);
        for (TypefaceSpan span : text.getSpans(offset, offset + word.length(), TypefaceSpan.class)) {
            span.updateDrawState(paint);
        }
        check(measured, paint.getTypeface());
        return measured;
    }

    private static void check(Typeface expected, Typeface actual) {
        if (expected != actual) throw new AssertionError("Unexpected face for Markdown range");
    }
}
