package os.opos.launcher;

import java.util.Locale;
import java.util.regex.Pattern;

public final class CodeCopyStringsTest {
    public static void main(String[] args) throws Exception {
        Pattern pc = Pattern.compile("\\bPCs?\\b");
        for (String name : new String[] {
                "code_copy", "code_copied", "code_copy_failed", "code_clip_label",
                "code_copy_one_description", "code_copy_nth_description"
        }) {
            String text = TestStrings.string(name);
            if (text.trim().isEmpty() || pc.matcher(text).find()) {
                throw new AssertionError("Unexpected text for " + name);
            }
        }
        check("Copy code block that starts with print(1)", "code_copy_one_description", "print(1)");
        check("Copy code block 2 of 3, starts with ls -la", "code_copy_nth_description", 2, 3, "ls -la");
        System.out.println("CodeCopyStringsTest: OK");
    }

    private static void check(String expected, String name, Object... args) throws Exception {
        String actual = String.format(Locale.ROOT, TestStrings.string(name), args);
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
