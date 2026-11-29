package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit that every results height change runs the compact results step. */
public final class CoverResultsRevealWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));

        String listener = between(source, "resultsScroll.addOnLayoutChangeListener(",
                "view.post(coverResultsCheck);");
        require(listener, "if (bottom - top != oldBottom - oldTop) {");
        forbid(listener, "compactImeVisible");

        String ensure = between(source, "private void ensureCoverResultsArea() {",
                "\n    }\n");
        require(ensure, "\n        if (!compactLayout) return;\n");
        require(ensure, "CoverLayoutPolicy.resultsStep(compactImeVisible, resultsDp, titleShown)");
        System.out.println("CoverResultsRevealWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        if (from < 0) throw new AssertionError("Missing " + start);
        int to = source.indexOf(end, from + start.length());
        if (to < 0) throw new AssertionError("Missing end after " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }

    private static void forbid(String source, String text) {
        if (source.contains(text)) throw new AssertionError("Unexpected " + text);
    }
}
