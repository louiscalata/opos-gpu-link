package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The timing card is named for the run on screen, and its waiting rows name the computer. */
public final class RunLabelTest {
    public static void main(String[] args) throws Exception {
        String strings = Files.readString(Path.of("app/src/main/res/values/strings.xml"));
        equal("THIS RUN", string(strings, "run_label"));
        if (strings.toLowerCase(Locale.ROOT).contains("tonight")) {
            throw new AssertionError("strings.xml still says TONIGHT");
        }

        String activity = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        equal(2, count(activity,
                "\\w+Kicker = labelText\\(getString\\(R\\.string\\.run_label\\)\\)"));
        equal(1, count(activity, "timingCard\\.addView\\(tonightKicker\\)"));
        equal(1, count(activity, "timing\\.addView\\(timingKicker\\)"));

        StringBuilder code = new StringBuilder();
        try (Stream<Path> files = Files.walk(Path.of("app/src/main/java"))) {
            for (Path f : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                code.append(Files.readString(f));
            }
        }
        int uses = count(code.toString(), "R\\.string\\.run_waiting\\b");
        if (uses == 0) throw new AssertionError("run_waiting is not used");
        if (count(code.toString(), "pcWords\\(\\s*R\\.string\\.run_waiting\\b") != uses) {
            throw new AssertionError("\"PC waiting\" reaches the screen without pcWords()");
        }
        System.out.println("RunLabelTest: OK");
    }

    private static String string(String strings, String name) {
        Matcher m = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>")
                .matcher(strings);
        if (!m.find()) throw new AssertionError("Missing string " + name);
        return m.group(1);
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
