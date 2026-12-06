package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ReaderActivityGuardTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        String licenses = method(source, "void showFontLicenses(", "String appVersionName(");
        Matcher resources = Pattern.compile("R\\.raw\\.(ofl_\\w+)").matcher(licenses);
        HashSet<String> names = new HashSet<>();
        while (resources.find()) {
            String name = resources.group(1);
            check(names.add(name), "Duplicate font license " + name);
            String file = Files.readString(Path.of("app/src/main/res/raw", name + ".txt"));
            check(!file.isBlank(), "Empty font license " + name);
        }
        check(names.size() == 8, "Expected eight font licenses");
        String notice = method(source, "void showTextNotice(", "void saveAnswerInNotebook(");
        check(notice.contains("if (anchor == null || !anchor.isAttachedToWindow()) {\n"
                + "            Toast.makeText(this, message, duration).show();"), "Detached notice fallback");
        check(notice.contains("WindowInsets.Type.ime() | WindowInsets.Type.systemBars()"), "IME inset");
        check(notice.contains("getRecommendedTimeoutMillis"), "Accessible notice timeout");
        String editor = method(source, "void showNoteEditorError(", "void saveActiveNote(");
        check(editor.contains("noteEditorForm.indexOfChild(notes) + 1"), "Inline note error");
        check(editor.contains("noteEditorError.setVisibility(View.GONE)"), "Clear the note error on edit");
        String rebuild = method(source, "void rebuildInfo(", "void applyReaderPreference(")
                .replaceAll("\\s+", "");
        check(rebuild.contains("oldError==null"), "Missing original error row");
        check(rebuild.contains("if(newError!=null)"), "Missing rebuilt error row");
        String preference = method(source, "void applyReaderPreference(", "void showFontLicenses(");
        check(preference.contains("if (reveal == null) return;"), "Missing reveal target");
        System.out.println("ReaderActivityGuardTest: OK");
    }

    private static String method(String source, String start, String next) {
        return source.substring(source.indexOf(start), source.indexOf(next, source.indexOf(start)));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
