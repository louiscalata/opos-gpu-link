package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The timing card is named for the run on screen, and its waiting rows name the computer. */
public final class RunLabelTest {
    public static void main(String[] args) throws Exception {
        String strings = Files.readString(Path.of("app/src/main/res/values/strings.xml"));
        equal("THIS RUN", string(strings, "run_label"));
        if (strings.contains("TONIGHT") || strings.contains("Tonight")) {
            throw new AssertionError("strings.xml still says TONIGHT");
        }
        if (strings.contains("name=\"tonight_")) {
            throw new AssertionError("strings.xml still has tonight_ keys");
        }

        String activity = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        Matcher uses = Pattern.compile("R\\.string\\.run_waiting").matcher(activity);
        int count = 0;
        while (uses.find()) {
            count++;
            if (!activity.startsWith("pcWords(", uses.start() - "pcWords(".length())) {
                throw new AssertionError("\"PC waiting\" reaches the screen without pcWords()");
            }
        }
        if (count == 0) throw new AssertionError("run_waiting is not used");
        System.out.println("RunLabelTest: OK");
    }

    private static String string(String strings, String name) {
        Matcher m = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        if (!m.find()) throw new AssertionError("Missing string " + name);
        return m.group(1);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
