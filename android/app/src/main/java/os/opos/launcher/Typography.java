package os.opos.launcher;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** The bundled faces and the page's repeatable text roles. */
final class Typography {
    final Typeface displayBlack;
    final Typeface subheadBold;
    final Typeface subheadSemibold;
    final Typeface smTextRegular;
    final Typeface smTextBold;
    final Typeface textRegular;
    final Typeface textSemibold;
    final Typeface textItalic;
    final Typeface interRegular;
    final Typeface interMedium;
    final Typeface interSemibold;
    final Typeface jetbrainsMonoMedium;
    final Typeface newsreader72Semibold;
    final Typeface newsreader16Regular;
    final Typeface newsreader16Italic;
    private final Typeface notoSerif;
    private final Typeface notoSerifBold;
    private final Typeface notoSerifItalic;
    final Typeface notoSerifBoldItalic;
    final Typeface metrics;
    private final Resources resources;
    private Typeface readerRegular;
    private Typeface readerBold;
    private UiSettings.ReaderFont readerFont;
    private boolean cover;
    private TypeChoice choice = TypeChoice.defaults();

    Typography(Context context) {
        resources = context.getResources();
        // A redesign look uses one family (Inter) plus JetBrains Mono for numbers.
        boolean one = DesignTokens.active != null;
        interRegular = resources.getFont(R.font.inter_regular);
        interMedium = resources.getFont(R.font.inter_medium);
        interSemibold = resources.getFont(R.font.inter_semibold);
        jetbrainsMonoMedium = resources.getFont(R.font.jetbrains_mono_medium);
        notoSerif = one ? interRegular : resources.getFont(R.font.noto_serif_regular);
        notoSerifBold = one ? interSemibold : resources.getFont(R.font.noto_serif_bold);
        notoSerifItalic = one ? interRegular : resources.getFont(R.font.noto_serif_italic);
        notoSerifBoldItalic = one ? interSemibold : resources.getFont(R.font.noto_serif_bold_italic);
        metrics = one ? jetbrainsMonoMedium : resources.getFont(R.font.liberation_mono_regular);
        displayBlack = one ? interSemibold : resources.getFont(R.font.source_serif_display_black);
        subheadBold = one ? interSemibold : resources.getFont(R.font.source_serif_subhead_bold);
        subheadSemibold = one ? interSemibold : resources.getFont(R.font.source_serif_subhead_semibold);
        smTextRegular = one ? interRegular : resources.getFont(R.font.source_serif_smtext_regular);
        smTextBold = one ? interSemibold : resources.getFont(R.font.source_serif_smtext_bold);
        textRegular = one ? interRegular : resources.getFont(R.font.source_serif_text_regular);
        textSemibold = one ? interSemibold : resources.getFont(R.font.source_serif_text_semibold);
        textItalic = one ? interRegular : resources.getFont(R.font.source_serif_text_italic);
        newsreader72Semibold = one ? interSemibold : resources.getFont(R.font.newsreader_72pt_semibold);
        newsreader16Regular = one ? interRegular : resources.getFont(R.font.newsreader_16pt_regular);
        newsreader16Italic = one ? interRegular : resources.getFont(R.font.newsreader_16pt_italic);
    }

    void useReader(UiSettings settings) {
        UiSettings.ReaderFont font = settings.readerMode() ? settings.readerFont() : null;
        if (font == readerFont) return;
        readerFont = font;
        if (font == UiSettings.ReaderFont.MONO) {
            readerRegular = metrics;
            readerBold = resources.getFont(R.font.liberation_mono_bold);
            return;
        }
        readerRegular = font == null ? null : resources.getFont(font == UiSettings.ReaderFont.ATKINSON
                ? R.font.atkinson_hyperlegible_regular : R.font.opendyslexic_regular);
        readerBold = font == null ? null : resources.getFont(font == UiSettings.ReaderFont.ATKINSON
                ? R.font.atkinson_hyperlegible_bold : R.font.opendyslexic_bold);
    }

    boolean readerEnabled() {
        return readerFont != null;
    }

    Typeface readerTypeface(Typeface original) {
        if (!readerEnabled() || original == metrics || original == jetbrainsMonoMedium
                || original == Typeface.MONOSPACE) return original;
        if (original == readerBold || (original != null && !original.isItalic()
                && (original.getWeight() >= 600 || original == subheadSemibold
                    || original == textSemibold || original == interSemibold
                    || original == newsreader72Semibold))) return readerBold;
        return readerRegular;
    }

    CharSequence metricText(String text, String... values) {
        if (!readerEnabled()) return text;
        SpannableString styled = new SpannableString(text);
        for (String value : values) {
            int start = value.isEmpty() ? -1 : text.lastIndexOf(value);
            if (start >= 0) styled.setSpan(new TypefaceSpan(metrics), start, start + value.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return styled;
    }

    Typeface face(String id) {
        if (readerEnabled()) {
            switch (TypeConfig.readerFace(id)) {
                case REGULAR: return readerRegular;
                case BOLD: return readerBold;
                default: break;
            }
        }
        return standardFace(id);
    }

    void useCover(boolean coverMode) {
        cover = coverMode;
    }

    void useChoice(TypeChoice typeChoice) {
        choice = typeChoice == null ? TypeChoice.defaults() : typeChoice;
    }

    TypeChoice choice() {
        return choice;
    }

    int headingSp() { return choice.header().size(cover); }
    int labelSp() { return choice.subheader().size(cover); }
    int bodySp() { return choice.body().size(cover); }

    void defaults(View root) {
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            Typeface current = text.getTypeface();
            text.setTypeface(current != null && current.isBold() ? notoSerifBold : notoSerif);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) defaults(group.getChildAt(i));
        }
    }

    void display(TextView text, int sizeSp) {
        text.setTag(R.id.reader_label, Boolean.TRUE);
        text.setTypeface(displayBlack);
        text.setTextSize(sizeSp);
        text.setLineSpacing(0, 1f);
        text.setLetterSpacing(-0.01f);
        text.setAllCaps(false);
    }

    void headline(TextView text, int sizeSp) {
        apply(text, choice.header(), sizeSp, choice.header().allCaps, choice.header().face);
    }

    void kicker(TextView text) {
        TypeConfig.Role role = choice.subheader();
        apply(text, role, role.size(cover), role.allCaps, role.face);
    }

    void state(TextView text) {
        TypeConfig.Role role = choice.subheader();
        // Whole-line mono is too wide for a 165 dp column. Use the subheader
        // face with tnum; S8 is already mono. numeralFace remains available
        // for a tok/s span.
        apply(text, role, role.size(cover), false, role.face);
        tabular(text);
    }

    void dateline(TextView text) {
        state(text);
        text.setLetterSpacing(TypeConfig.S5_CAPS_TRACKING);
    }

    void byline(TextView text) {
        TypeConfig.Role role = choice.subheader();
        String bylineFace = role.face;
        if ("S6".equals(role.id)) bylineFace = TypeConfig.FACE_NEWSREADER_16_ITALIC;
        else if ("S5".equals(role.id)) bylineFace = TypeConfig.FACE_NOTO_SERIF_ITALIC;
        else if ("S7".equals(role.id)) bylineFace = TypeConfig.FACE_TEXT_ITALIC;
        apply(text, role, role.size(cover), false, bylineFace);
    }

    /** Body-size action text for Retry and related controls; never forced to caps. */
    void retry(TextView text) {
        TypeConfig.Role role = choice.body();
        apply(text, role, role.size(cover), false, role.face);
        text.setTag(R.id.reader_label, Boolean.TRUE);
    }

    void body(TextView text, int sizeSp) {
        apply(text, choice.body(), sizeSp, false, choice.body().face);
        text.setIncludeFontPadding(true);
        text.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY);
        // Rag-right newspaper body: no hyphenation.
        text.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
    }

    void tabular(TextView text) {
        text.setFontFeatureSettings("tnum");
    }

    /**
     * Role lineHeight is a typographic multiple of the em size (baseline
     * distance / sizeSp). {@code setLineSpacing(0, m)} would instead multiply
     * the font's own metrics, so 1.35 can land near 1.9 em.
     */
    void applyLineHeight(TextView text, int sizeSp, float lineHeight) {
        int px = Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                sizeSp * lineHeight,
                text.getResources().getDisplayMetrics()));
        text.setLineHeight(Math.max(px, 1));
    }


    private void apply(TextView text, TypeConfig.Role role, int sizeSp, boolean allCaps, String faceId) {
        text.setTag(R.id.reader_label, role == choice.body() ? null : Boolean.TRUE);
        text.setTypeface(standardFace(faceId));
        text.setTextSize(sizeSp);
        applyLineHeight(text, sizeSp, role.lineHeight);
        text.setLetterSpacing(role.letterSpacing);
        text.setAllCaps(allCaps);
        if (role.tabular) tabular(text);
        else text.setFontFeatureSettings(null);
    }

    private Typeface standardFace(String id) {
        if (id == null) return textRegular;
        switch (id) {
            case TypeConfig.FACE_NOTO_SERIF: return notoSerif;
            case TypeConfig.FACE_NOTO_SERIF_BOLD: return notoSerifBold;
            case TypeConfig.FACE_NOTO_SERIF_ITALIC: return notoSerifItalic;
            case TypeConfig.FACE_LIBERATION_MONO: return metrics;
            case TypeConfig.FACE_DISPLAY_BLACK: return displayBlack;
            case TypeConfig.FACE_SUBHEAD_BOLD: return subheadBold;
            case TypeConfig.FACE_SUBHEAD_SEMIBOLD: return subheadSemibold;
            case TypeConfig.FACE_SM_TEXT_BOLD: return smTextBold;
            case TypeConfig.FACE_SM_TEXT_REGULAR: return smTextRegular;
            case TypeConfig.FACE_TEXT_SEMIBOLD: return textSemibold;
            case TypeConfig.FACE_TEXT_ITALIC: return textItalic;
            case TypeConfig.FACE_INTER_REGULAR: return interRegular;
            case TypeConfig.FACE_INTER_MEDIUM: return interMedium;
            case TypeConfig.FACE_INTER_SEMIBOLD: return interSemibold;
            case TypeConfig.FACE_JETBRAINS_MONO_MEDIUM: return jetbrainsMonoMedium;
            case TypeConfig.FACE_NEWSREADER_72_SEMIBOLD: return newsreader72Semibold;
            case TypeConfig.FACE_NEWSREADER_16_REGULAR: return newsreader16Regular;
            case TypeConfig.FACE_NEWSREADER_16_ITALIC: return newsreader16Italic;
            case TypeConfig.FACE_TEXT_REGULAR:
            default:
                return textRegular;
        }
    }
}
