package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.HashMap;
import java.util.Map;

public final class ReaderTextStyleTest {
    public static void main(String[] args) {
        Context context = new Context();
        Typography typography = new Typography(context);
        UiSettings settings = new UiSettings(new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();
            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }
            @Override public void put(String key, String value) { values.put(key, value); }
        });
        settings.setReaderMode(true);
        typography.useReader(settings);
        ReaderTextStyle style = new ReaderTextStyle(typography);
        LinearLayout root = new LinearLayout(context);
        OneLineMasthead masthead = new OneLineMasthead(context, "Ready", "Phone", "",
                new UiPalette(UiPalette.Theme.DARK), 0.8f);
        TextView title = (TextView) masthead.getChildAt(0);
        TextView status = (TextView) masthead.getChildAt(1);
        TextView centered = new TextView(context);
        centered.setText("Centered label");
        centered.setTypeface(typography.metrics);
        centered.setAllCaps(true);
        centered.setGravity(Gravity.CENTER);
        centered.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        centered.setLetterSpacing(0.1f);
        centered.setLineSpacing(3f, 1.2f);
        centered.setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD);
        root.addView(centered);
        root.addView(masthead);

        Typeface originalTitleFace = title.getTypeface();
        int titleLines = title.getMaxLines();
        int statusLines = status.getMaxLines();
        title.setLineSpacing(2f, 1.1f);
        style.apply(root);
        equal(false, centered.isAllCaps());
        equal(Gravity.CENTER, centered.getGravity());
        equal(View.TEXT_ALIGNMENT_CENTER, centered.getTextAlignment());
        equal(TypeConfig.READER_LABEL_TRACKING, centered.getLetterSpacing());
        equal(context.getResources().getFont(R.font.opendyslexic_bold), title.getTypeface());
        equal(1, title.getMaxLines());
        equal(Integer.MAX_VALUE, status.getMaxLines());
        equal(Gravity.RIGHT | Gravity.CENTER_VERTICAL, status.getGravity());
        title.setTextSize(title.getTextSize() + 1f);
        style.apply(root);
        equal(2f, title.getLineSpacingExtra());
        equal(1.1f, title.getLineSpacingMultiplier());

        TextView body = new TextView(context);
        body.setTypeface(typography.textRegular);
        root.addView(body);
        settings.setReaderFont(UiSettings.ReaderFont.MONO);
        typography.useReader(settings);
        for (float size : new float[]{12.8f, 16f, 24f}) {
            body.setTextSize(size);
            style.apply(root);
            equal(typography.metrics, body.getTypeface());
            equal(typography.face(TypeConfig.header().face), title.getTypeface());
            equal(size, body.getTextSize());
            equal(1f, body.getLineSpacingMultiplier());
            equal((float) Math.round(size * TypeConfig.READER_LEADING),
                    body.getPaint().getFontMetricsInt(null) + body.getLineSpacingExtra());
        }

        style.restore();
        equal(typography.textRegular, body.getTypeface());
        equal(typography.metrics, centered.getTypeface());
        equal(true, centered.isAllCaps());
        equal(Gravity.CENTER, centered.getGravity());
        equal(View.TEXT_ALIGNMENT_CENTER, centered.getTextAlignment());
        equal(0.1f, centered.getLetterSpacing());
        equal(3f, centered.getLineSpacingExtra());
        equal(1.2f, centered.getLineSpacingMultiplier());
        equal(Layout.JUSTIFICATION_MODE_INTER_WORD, centered.getJustificationMode());
        equal(titleLines, title.getMaxLines());
        equal(statusLines, status.getMaxLines());
        equal(TextView.AUTO_SIZE_TEXT_TYPE_NONE, title.getAutoSizeTextType());
        equal(originalTitleFace, title.getTypeface());
        checkNotesFaces(context, typography, settings, style);
        System.out.println("ReaderTextStyleTest: OK");
    }

    private static void checkNotesFaces(Context context, Typography typography,
                                        UiSettings settings, ReaderTextStyle style) {
        for (boolean cover : new boolean[]{false, true}) {
            typography.useCover(cover);
            LinearLayout notes = new LinearLayout(context);
            TextView listTitle = new TextView(context);
            typography.headline(listTitle, typography.headingSp());
            TextView listPreview = new TextView(context);
            typography.body(listPreview, typography.bodySp());
            TextView editorTitle = new TextView(context);
            typography.headline(editorTitle, typography.headingSp());
            TextView editorBody = new TextView(context);
            typography.body(editorBody, typography.bodySp());
            for (TextView view : new TextView[]{listTitle, listPreview, editorTitle, editorBody}) {
                notes.addView(view);
            }
            for (UiSettings.ReaderFont font : UiSettings.ReaderFont.values()) {
                settings.setReaderFont(font);
                typography.useReader(settings);
                style.apply(notes);
                Typeface bold = typography.face(TypeConfig.header().face);
                Typeface regular = typography.face(TypeConfig.body().face);
                equal(bold, listTitle.getTypeface());
                equal(bold, editorTitle.getTypeface());
                equal(regular, listPreview.getTypeface());
                equal(regular, editorBody.getTypeface());
                if (font == UiSettings.ReaderFont.MONO) {
                    equal(context.getResources().getFont(R.font.liberation_mono_bold), bold);
                    equal(context.getResources().getFont(R.font.liberation_mono_regular), regular);
                }
            }
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
