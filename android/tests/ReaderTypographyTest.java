package os.opos.launcher;

import android.content.Context;
import android.graphics.Typeface;
import java.util.HashMap;
import java.util.Map;

final class ReaderTypographyTest {
    public static void main(String[] args) {
        UiSettings settings = new UiSettings(new UiSettings.Store() {
            private final Map<String, String> values = new HashMap<>();

            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }

            @Override public void put(String key, String value) {
                values.put(key, value);
            }
        });
        Typography type = new Typography(new Context());
        Typeface newspaper = type.face(TypeConfig.FACE_NOTO_SERIF);
        Typeface code = type.face(TypeConfig.FACE_JETBRAINS_MONO_MEDIUM);
        Typeface metrics = type.face(TypeConfig.FACE_LIBERATION_MONO);
        check(!type.readerEnabled());

        settings.setReaderMode(true);
        type.useReader(settings);
        check(type.readerEnabled());
        Typeface openDyslexic = assertReaderFaces(type);

        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        type.useReader(settings);
        check(assertReaderFaces(type) != openDyslexic);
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
        settings.setReaderMode(false);
        type.useReader(settings);
        check(!type.readerEnabled());
        check(type.face(TypeConfig.FACE_NOTO_SERIF) == newspaper);
        System.out.println("ReaderTypographyTest: OK");
    }

    private static Typeface assertReaderFaces(Typography type) {
        Typeface regular = type.face(TypeConfig.FACE_NOTO_SERIF);
        check(type.face(TypeConfig.FACE_NOTO_SERIF_ITALIC) == regular);
        check(type.face(TypeConfig.FACE_TEXT_ITALIC) == regular);
        check(type.face(TypeConfig.FACE_NEWSREADER_16_ITALIC) == regular);
        Typeface emphasis = type.face(TypeConfig.emphasisFace(TypeConfig.body().face));
        check(emphasis != regular);
        check(type.face(TypeConfig.header().face) == emphasis);
        return regular;
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
