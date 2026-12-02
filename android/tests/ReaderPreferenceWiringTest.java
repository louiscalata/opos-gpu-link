package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** MainActivity's Android window wiring is unavailable to host tests. */
final class ReaderPreferenceWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String controls = between(source, "private void populateInfo(", "private void applyReaderPreference(");
        require(controls, "uiSettings.setReaderMode(enabled);");
        require(controls, "uiSettings.setReaderFont(font);");
        if (controls.split("applyReaderPreference\\(dialog\\);", -1).length != 3) {
            throw new AssertionError("Both Reader mode controls must restyle the current activity");
        }
        String update = between(source, "private void applyReaderPreference(", "private String appVersionName(");
        require(update, "readerTextStyle.restore();");
        require(update, "applyUi();");
        require(update, "setMarkdownAnswer(pane.answer, raw);");
        String apply = between(source, "private void applyUi(", "private void applySystemBars(");
        require(apply, "typography.useReader(uiSettings);");
        require(apply, "readerTextStyle.apply(getWindow().getDecorView());");
        require(apply, "updateFrontPageScoreboard(");
        System.out.println("ReaderPreferenceWiringTest: OK");
    }

    private static String between(String text, String start, String end) {
        return text.substring(text.indexOf(start), text.indexOf(end));
    }

    private static void require(String text, String expected) {
        if (!text.contains(expected)) throw new AssertionError("Missing " + expected);
    }
}
