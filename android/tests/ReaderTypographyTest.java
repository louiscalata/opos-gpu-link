package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import java.util.HashMap;
import java.util.Map;

final class ReaderTypographyTest {
    public static void main(String[] args) {
        UiSettings.Store settingsStore = new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();

            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }

            @Override public void put(String key, String value) {
                values.put(key, value);
            }
        };
        UiSettings settings = new UiSettings(settingsStore);
        Context context = new Context();
        Typography type = new Typography(context);
        Typeface newspaper = type.face(TypeConfig.FACE_NOTO_SERIF);
        Typeface code = type.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM);
        Typeface metrics = type.face(TypeConfig.FACE_LIBERATION_MONO);
        check(!type.readerEnabled());

        settings.setReaderMode(true);
        type.useReader(settings);
        check(type.readerEnabled());
        assertReaderFaces(type, context, R.font.opendyslexic_regular, R.font.opendyslexic_bold);

        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        type.useReader(settings);
        UiSettings recreated = new UiSettings(settingsStore);
        type = new Typography(context);
        type.useReader(recreated);
        check(recreated.readerMode());
        check(recreated.readerFont() == UiSettings.ReaderFont.ATKINSON);
        assertReaderFaces(type, context, R.font.atkinson_hyperlegible_regular,
                R.font.atkinson_hyperlegible_bold);
        check(type.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM) == code);
        check(type.face(TypeConfig.FACE_LIBERATION_MONO) == metrics);
        check(type.readerTypeface(metrics) == metrics);
        check(TypeConfig.READER_BODY_TRACKING == 0.05f);
        check(TypeConfig.READER_LABEL_TRACKING == 0.02f);
        android.widget.TextView text = new android.widget.TextView(new Context());
        type.headline(text, type.headingSp());
        check(text.getTag(R.id.reader_label) != null);
        type.kicker(text);
        check(text.getTag(R.id.reader_label) != null);
        type.body(text, type.bodySp());
        check(text.getTag(R.id.reader_label) == null);
        check(TypeConfig.READER_LEADING == 1.6f);
        check(!TypeConfig.allCaps(true, TypeConfig.subheader().allCaps));
        check(TypeConfig.allCaps(false, TypeConfig.subheader().allCaps));
        settings.setReaderFont(UiSettings.ReaderFont.MONO);
        type.useReader(settings);
        assertReaderFaces(type, context, R.font.liberation_mono_regular, R.font.liberation_mono_bold);
        check(type.readerTypeface(type.textItalic) == metrics);
        Typeface monoBold = type.face(TypeConfig.header().face);
        check(type.readerTypeface(type.subheadSemibold) == monoBold);
        check(type.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM) == code);
        check(type.readerTypeface(metrics) == metrics);
        settings.setReaderMode(false);
        type.useReader(settings);
        check(!type.readerEnabled());
        check(type.face(TypeConfig.FACE_NOTO_SERIF) == newspaper);
        System.out.println("ReaderTypographyTest: OK");
    }

    private static void assertReaderFaces(Typography type, Context context, int regularId, int boldId) {
        Typeface regular = type.face(TypeConfig.FACE_NOTO_SERIF);
        check(type.face(TypeConfig.FACE_NOTO_SERIF_ITALIC) == regular);
        check(type.face(TypeConfig.FACE_TEXT_ITALIC) == regular);
        check(type.face(TypeConfig.FACE_NEWSREADER_16_ITALIC) == regular);
        Typeface emphasis = type.face(TypeConfig.emphasisFace(TypeConfig.body().face));
        check(regular == context.getResources().getFont(regularId));
        check(emphasis == context.getResources().getFont(boldId));
        check(type.face(TypeConfig.header().face) == emphasis);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
