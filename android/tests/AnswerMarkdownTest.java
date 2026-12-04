package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.style.TypefaceSpan;

public final class AnswerMarkdownTest {
    public static void main(String[] args) {
        Context context = new Context();
        Typography typography = new Typography(context);
        Typeface mono = typography.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM);
        Typeface bold = typography.face(TypeConfig.emphasisFace(TypeConfig.body().face));
        Typeface italic = typography.face(TypeConfig.italicFace(TypeConfig.body().face));
        check(italic, face(typography, "**bold *italic* text**", "italic", false));
        check(bold, face(typography, "**bold `code` text**", "bold", false));
        check(mono, face(typography, "**bold `code` text**", "code", false));
        check(mono, face(typography, "# Heading with `code`", "code", false));
        for (String raw : new String[] {"***both***", "**outer _both_ end**",
                "*outer **both** end*"}) {
            check(context.getResources().getFont(R.font.noto_serif_bold_italic),
                    face(typography, raw, "both", true));
        }
        check(bold, face(typography, "**outer _both_ end**", "outer", true));
        check(mono, face(typography, "***both `code`***", "code", true));
    }

    private static Typeface face(Typography typography, String raw, String word, boolean answer) {
        TextPaint paint = new TextPaint(0);
        SpannableStringBuilder text = (SpannableStringBuilder) AnswerMarkdown.render(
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
