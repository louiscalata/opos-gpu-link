package os.opos.launcher;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.LeadingMarginSpan;
import android.text.style.TypefaceSpan;

/** Converts the text-only parser's ranges to framework spans. */
final class AnswerMarkdown {
    private AnswerMarkdown() {}

    static CharSequence render(String raw, TextPaint paint, Typography typography,
                               boolean answer, boolean provisional) {
        return render(raw, paint, typography, answer, provisional, true);
    }

    static CharSequence render(String raw, TextPaint paint, Typography typography,
                               boolean answer, boolean provisional, boolean answerStart) {
        AnswerMarkdownParser.Result parsed = AnswerMarkdownParser.parse(raw, answer, provisional, answerStart);
        SpannableStringBuilder styled = new SpannableStringBuilder(parsed.text);
        String bodyFace = (answer ? typography.choice().body() : TypeConfig.body()).face;
        Typeface bold = typography.face(TypeConfig.emphasisFace(bodyFace));
        Typeface italic = typography.face(TypeConfig.italicFace(bodyFace));
        Typeface combined = !typography.readerEnabled() && TypeConfig.FACE_NOTO_SERIF.equals(bodyFace)
                ? typography.notoSerifBoldItalic : bold;
        for (int i = parsed.marks.size() - 1; i >= 0; i--) {
            AnswerMarkdownParser.Mark mark = parsed.marks.get(i);
            Object span;
            switch (MarkdownFace.forMark(mark.kind)) {
                case MarkdownFace.BOLD:
                    span = answer
                            ? new EmphasisSpan(bold, italic, combined)
                            : new TypefaceSpan(bold);
                    break;
                case MarkdownFace.ITALIC:
                    span = answer
                            ? new EmphasisSpan(italic, bold, combined)
                            : new TypefaceSpan(italic);
                    break;
                case MarkdownFace.MONOSPACE:
                    span = new TypefaceSpan(typography.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM));
                    break;
                default:
                    continue;
            }
            styled.setSpan(span, mark.start, mark.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (AnswerMarkdownParser.ListItem item : parsed.lists) {
            // Preserve a child's hierarchy when its text wraps on a narrow screen.
            float literalIndent = paint.measureText(item.prefix.substring(0, item.indent));
            float markerWidth = paint.measureText(item.prefix.substring(item.indent));
            AnswerMarkdownLayout.Margins margins = AnswerMarkdownLayout.list(
                    literalIndent, markerWidth, paint.measureText("    "), item.depth);
            styled.setSpan(new LeadingMarginSpan.Standard(margins.first, margins.rest),
                    item.start, item.end, Spanned.SPAN_PARAGRAPH);
        }
        int quoteIndent = AnswerMarkdownLayout.quote(paint.measureText("  "));
        for (AnswerMarkdownParser.Quote quote : parsed.quotes) {
            styled.setSpan(new LeadingMarginSpan.Standard(quoteIndent),
                    quote.start, quote.end, Spanned.SPAN_PARAGRAPH);
        }
        return styled;
    }

    private static final class EmphasisSpan extends TypefaceSpan {
        private final Typeface other;
        private final Typeface combined;

        EmphasisSpan(Typeface face, Typeface other, Typeface combined) {
            super(face);
            this.other = other;
            this.combined = combined;
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            updateMeasureState(paint);
        }

        @Override
        public void updateMeasureState(TextPaint paint) {
            Typeface current = paint.getTypeface();
            if (current == other || current == combined) {
                paint.setTypeface(combined);
            } else {
                super.updateMeasureState(paint);
            }
        }
    }
}
