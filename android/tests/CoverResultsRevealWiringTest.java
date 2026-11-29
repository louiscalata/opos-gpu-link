package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit that compact result cards are revealed after the keyboard hides. */
public final class CoverResultsRevealWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));

        String listener = between(source, "resultsScroll.addOnLayoutChangeListener(",
                "view.post(coverResultsCheck);");
        forbid(listener, "compactImeVisible");

        String ensure = between(source, "private void ensureCoverResultsArea()",
                "private void applyComposerState()");
        String guard = ensure.substring(0, ensure.indexOf('\n'));
        String body = ensure.substring(guard.length());
        String early = body.substring(0, body.indexOf('\n', 1));
        forbid(early, "compactImeVisible");
        String imeOpen = "if (compactImeVisible) {";
        int imeBlockEnd = blockEnd(body, body.indexOf(imeOpen) + imeOpen.length() - 1);
        if (body.indexOf("revealVisible(false)", imeBlockEnd) < 0) {
            throw new AssertionError("Results reveal runs only while the keyboard is open");
        }
        System.out.println("CoverResultsRevealWiringTest: OK");
    }

    private static int blockEnd(String source, int open) {
        if (open < 0 || source.charAt(open) != '{') throw new AssertionError("Missing keyboard block");
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            if (c == '}' && --depth == 0) return i;
        }
        throw new AssertionError("Unclosed keyboard block");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void forbid(String source, String text) {
        if (source.contains(text)) throw new AssertionError("Unexpected " + text);
    }
}
