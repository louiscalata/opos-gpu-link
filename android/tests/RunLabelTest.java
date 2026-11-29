package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Checks timing-card headings and wording in Android resources. */
public final class RunLabelTest {
    private static final Pattern NON_CODE = Pattern.compile(
            "\"\"\"(?:\\\\.|(?!\"\"\").)*\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|/\\*.*?\\*/|//[^\\n]*",
            Pattern.DOTALL);

    public static void main(String[] args) throws Exception {
        equal("THIS RUN", TestStrings.string("run_label"));
        try (Stream<Path> files = Files.walk(Path.of("app/src/main/res"))) {
            for (Path f : files.filter(f -> f.toString().endsWith(".xml")).toList()) {
                if (Files.readString(f).toLowerCase(Locale.ROOT).contains("tonight")) {
                    throw new AssertionError(f + " still says \"tonight\"");
                }
            }
        }

        equal(0, count(NON_CODE.matcher("// R.string.run_label\n\"R.string.run_label\" "
                + "\"\"\"\nR.string.run_label\n\"\"\"").replaceAll(" "),
                "R\\.string\\.run_label"));
        String activity = sourceCode(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        headingOnCard(activity, "private void setupNewspaper()",
                "private void stackLargeFontHeader()", "box");
        headingOnCard(activity, "private void showBackIssue(",
                "private void refreshHistoryIssue(", "savedBox");

        String waiting = TestStrings.string("timing_waiting").replace("\\n", "\n");
        equal("Mac\u00a0waiting\nPhone\u00a0waiting", ComputerWords.apply(waiting, "Mac"));
        equal("MacBook\u00a0waiting\nPhone\u00a0waiting", ComputerWords.apply(waiting, "MacBook"));

        StringBuilder code = new StringBuilder();
        try (Stream<Path> files = Files.walk(Path.of("app/src/main/java"))) {
            for (Path f : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                code.append(sourceCode(f)).append('\n');
            }
        }
        int uses = count(code.toString(), "R\\.string\\.timing_waiting\\b");
        if (uses == 0) throw new AssertionError("timing_waiting is not used");
        if (count(code.toString(), "\\bpcWords\\s*\\(\\s*R\\.string\\.timing_waiting\\b") != uses) {
            throw new AssertionError("timing_waiting reaches the screen without pcWords()");
        }
        System.out.println("RunLabelTest: OK");
    }

    private static void headingOnCard(String activity, String start, String end, String factory) {
        String method = between(activity, start, end);
        Matcher kickers = Pattern.compile(
                "\\b(\\w+)\\s*=\\s*labelText\\s*\\(\\s*getString\\s*\\("
                        + "\\s*R\\.string\\.run_label\\s*\\)\\s*\\)")
                .matcher(method);
        if (!kickers.find()) throw new AssertionError(start + " has no run heading");
        String kicker = kickers.group(1);
        int beforeKicker = kickers.start();
        if (kickers.find()) throw new AssertionError(start + " has two run headings");

        Matcher cards = Pattern.compile("\\b(\\w+)\\s*=\\s*" + factory + "\\s*\\(\\s*\\)\\s*;")
                .matcher(method.substring(0, beforeKicker));
        String card = null;
        while (cards.find()) card = cards.group(1);
        if (card == null) throw new AssertionError(start + " has no timing card");
        equal(1, count(method, "\\b" + card + "\\s*\\.\\s*addView\\s*\\(\\s*" + kicker
                + "\\b\\s*(?:,[^;]*)?\\)\\s*;"));
        String setterScope = "box".equals(factory) ? activity : method;
        equal(0, count(setterScope, "\\b" + kicker + "\\s*\\.\\s*setText\\s*\\("));
        equal(0, count(setterScope, "\\bsetIfChanged\\s*\\(\\s*" + kicker + "\\b"));
    }

    private static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        int to = text.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Missing method boundary " + start);
        return text.substring(from, to);
    }

    private static String sourceCode(Path path) throws Exception {
        return NON_CODE.matcher(Files.readString(path)).replaceAll(" ");
    }

    private static int count(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
