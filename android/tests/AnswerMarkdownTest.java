package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.style.TypefaceSpan;
import java.util.HashMap;
import java.util.Map;

public final class AnswerMarkdownTest {
    public static void main(String[] args) {
        if (args.length == 0 || "unchanged".equals(args[0])) unchangedFaces();
        if (args.length == 0 || "reader".equals(args[0])) readerFaces();
        if (args.length == 0 || "alternate".equals(args[0])) alternateBodyFaces();
    }

    private static void unchangedFaces() {
        Context context = new Context();
        Typography typography = new Typography(context);
        Typeface mono = typography.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM);
        Typeface bold = typography.face(TypeConfig.emphasisFace(TypeConfig.body().face));
        Typeface italic = typography.face(TypeConfig.italicFace(TypeConfig.body().face));
        check(italic, face(typography, "**bold *italic* text**", "italic", false));
        check(bold, face(typography, "**bold `code` text**", "bold", false));
        check(mono, face(typography, "**bold `code` text**", "code", false));
        check(mono, face(typography, "# Heading with `code`", "code", false));
        answerFaces(typography, bold, italic,
                context.getResources().getFont(R.font.noto_serif_bold_italic));
        check(bold, face(typography, "**outer _both_ end**", "outer", true));
        check(mono, face(typography, "***both `code`***", "code", true));
    }

    private static void readerFaces() {
        UiSettings settings = new UiSettings(new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();

            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }

            @Override public void put(String key, String value) {
                values.put(key, value);
            }
        });
        settings.setReaderMode(true);
        Context context = new Context();
        Typography typography = new Typography(context);
        for (UiSettings.ReaderFont font : UiSettings.ReaderFont.values()) {
            settings.setReaderFont(font);
            typography.useReader(settings);
            Typeface bold = typography.face(TypeConfig.FACE_NOTO_SERIF_BOLD);
            Typeface regular = typography.face(TypeConfig.FACE_NOTO_SERIF);
            answerFaces(typography, bold, regular, bold);
        }
    }

    private static void alternateBodyFaces() {
        Typography typography = new Typography(new Context());
        TypeConfig.Role defaultBody = TypeConfig.body();
        try {
            for (TypeConfig.Role role : new TypeConfig.Role[] {
                    TypeConfig.body("B1"), TypeConfig.body("B4"),
                    TypeConfig.body("B6"), TypeConfig.body("B7")}) {
                TypeConfig.BODIES.put(defaultBody.id, role);
                Typeface bold = typography.face(TypeConfig.emphasisFace(role.face));
                Typeface italic = typography.face(TypeConfig.italicFace(role.face));
                answerFaces(typography, bold, italic, bold);
                check(italic, face(typography, "**bold *italic* text**", "italic", false));
            }
        } finally {
            TypeConfig.BODIES.put(defaultBody.id, defaultBody);
        }
    }

    private static void answerFaces(Typography typography, Typeface bold, Typeface italic,
                                    Typeface combined) {
        check(bold, face(typography, "**bold**", "bold", true));
        check(italic, face(typography, "*italic*", "italic", true));
        for (String raw : new String[] {"***both***", "**outer _both_ end**",
                "*outer **both** end*"}) {
            check(combined, face(typography, raw, "both", true));
        }
    }

    private static Typeface face(Typography typography, String raw, String word, boolean answer) {
        TextPaint paint = new TextPaint(0);
        Typeface base = typography.face(typography.choice().body().face);
        paint.setTypeface(base);
        SpannableStringBuilder text = (SpannableStringBuilder) AnswerMarkdown.render(
                raw, paint, typography, answer, false);
        int offset = text.toString().indexOf(word);
        if (offset < 0) throw new AssertionError("Missing " + word + " in " + text);
        for (TypefaceSpan span : text.getSpans(offset, offset + word.length(), TypefaceSpan.class)) {
            span.updateMeasureState(paint);
        }
        Typeface measured = paint.getTypeface();
        paint.setTypeface(base);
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
