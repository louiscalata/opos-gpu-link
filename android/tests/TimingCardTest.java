package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Pins the timing card heading to its card, and the waiting copy to Mac wording. */
public final class TimingCardTest {
    private static final Pattern NON_CODE = Pattern.compile(
            "\"\"\"(?:\\\\.|(?!\"\"\").)*\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|/\\*.*?\\*/|//[^\\n]*",
            Pattern.DOTALL);
    private static final Pattern RETIRED_HEADING = Pattern.compile(
            "\\btonight\\b", Pattern.CASE_INSENSITIVE);

    public static void main(String[] args) throws Exception {
        equal("THIS RUN", TestStrings.string("timing_label"));
        retiredHeadingIsGone();
        sourceCodeDropsCommentsAndLiterals();

        String activity = sourceCode(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String live = method(activity, "private void setupNewspaper()");
        headingOnCard(activity, live, "timingCard", "box");
        rejects(() -> headingOnCard(activity, live
                .replace("timingKicker = labelText(",
                        "notesCard = box(); timingKicker = labelText(")
                .replace("timingCard.addView(timingKicker)", "notesCard.addView(timingKicker)"),
                "timingCard", "box"));
        rejects(() -> headingOnCard(activity, live.replace("timingCard.addView(timingKicker);",
                "timingCard.addView(timingKicker); notesCard.addView(timingKicker);"),
                "timingCard", "box"));

        String saved = method(activity, "private void showBackIssue(");
        headingOnCard(activity, saved, "timing", "savedBox");
        rejects(() -> headingOnCard(activity, saved
                .replace("TextView savedTimingKicker", "LinearLayout other = savedBox(); "
                        + "TextView savedTimingKicker")
                .replace("timing.addView(savedTimingKicker)", "other.addView(savedTimingKicker)"),
                "timing", "savedBox"));
        savedCardLeavesLiveCardAlone(saved);
        rejects(() -> savedCardLeavesLiveCardAlone(
                saved.replace("timing.addView(savedTimingCount)", "timing.addView(timingCount)")));

        waitingCopyNamesTheMac();
        System.out.println("TimingCardTest: OK");
    }

    private static void retiredHeadingIsGone() throws Exception {
        try (Stream<Path> files = Files.walk(Path.of("app/src/main/res"))) {
            for (Path f : files.filter(f -> f.toString().endsWith(".xml")).toList()) {
                if (saysTonight(Files.readString(f))) {
                    throw new AssertionError(f + " still says \"tonight\"");
                }
            }
        }
        equal(true, saysTonight("<string name=\"a\">Tonight</string>"));
        equal(false, saysTonight("<!-- tonight --><string name=\"a\">Overnight</string>"));
    }

    private static boolean saysTonight(String xml) {
        return RETIRED_HEADING.matcher(xml.replaceAll("(?s)<!--.*?-->", " ")).find();
    }

    private static void sourceCodeDropsCommentsAndLiterals() {
        equal(0, count(NON_CODE.matcher("// R.string.timing_label\n\"R.string.timing_label\" "
                + "\"\"\"\nR.string.timing_label\n\"\"\"").replaceAll(" "),
                "R\\.string\\.timing_label"));
    }

    private static void headingOnCard(String activity, String method, String card, String factory) {
        Matcher kickers = Pattern.compile(
                "\\b(\\w+)\\s*=\\s*labelText\\s*\\(\\s*getString\\s*\\("
                        + "\\s*R\\.string\\.timing_label\\s*\\)\\s*\\)")
                .matcher(method);
        if (!kickers.find()) throw new AssertionError(card + " has no heading");
        String kicker = kickers.group(1);
        if (kickers.find()) throw new AssertionError(card + " has two headings");

        equal(1, count(method, "\\b" + card + "\\s*=\\s*" + factory + "\\s*\\(\\s*\\)\\s*;"));
        equal(1, count(method, "(?<![\\w.])" + card + "\\s*\\.\\s*addView\\s*\\(\\s*" + kicker
                + "\\b\\s*(?:,[^;]*)?\\)\\s*;"));
        equal(1, count(method, "\\.\\s*addView\\s*\\(\\s*" + kicker + "\\b"));
        equal(0, count(activity, "\\b" + kicker + "\\s*\\.\\s*setText\\s*\\("));
        equal(0, count(activity, "\\bsetIfChanged\\s*\\(\\s*" + kicker + "\\b"));
    }

    private static void savedCardLeavesLiveCardAlone(String saved) {
        equal(0, count(saved, "\\btiming(?:Kicker|Count|Card)\\b"));
    }

    private static void waitingCopyNamesTheMac() throws Exception {
        String waiting = TestStrings.string("timing_waiting").replace("\\n", "\n");
        equal("Mac waiting\nPhone waiting", ComputerWords.apply(waiting, "Mac"));
        equal("MacBook waiting\nPhone waiting", ComputerWords.apply(waiting, "MacBook"));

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
    }

    private static String method(String code, String signature) {
        int from = code.indexOf(signature);
        if (from < 0) throw new AssertionError("Missing method " + signature);
        int depth = 0;
        for (int i = code.indexOf('{', from); i >= 0 && i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return code.substring(from, i + 1);
        }
        throw new AssertionError("Unclosed method " + signature);
    }

    private static String sourceCode(Path path) throws Exception {
        return NON_CODE.matcher(Files.readString(path)).replaceAll(" ");
    }

    private static void rejects(Runnable check) {
        try {
            check.run();
        } catch (AssertionError expected) {
            return;
        }
        throw new AssertionError("A broken timing card was accepted");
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
