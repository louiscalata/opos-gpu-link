package os.opos.launcher;

import java.util.Locale;
import java.util.regex.Pattern;

public final class CodeCopyStringsTest {
    public static void main(String[] args) throws Exception {
        Pattern pc = Pattern.compile("\\bPCs?\\b");
        for (String name : new String[] {
                "code_copy", "code_copy_many", "code_copied", "code_copy_failed", "code_copy_choose",
                "code_copy_row", "code_clip_label", "code_copy_one_description",
                "code_copy_many_description"
        }) {
            String text = TestStrings.string(name);
            if (text.trim().isEmpty() || pc.matcher(text).find()) {
                throw new AssertionError("Unexpected text for " + name);
            }
        }
        check("Copy code (3 blocks)", "code_copy_many", 3);
        check("Block 2: ls -la", "code_copy_row", 2, "ls -la");
        check("Copy code block that starts with print(1)", "code_copy_one_description", "print(1)");
        check("Copy code (2 blocks), choose one", "code_copy_many_description", 2);
        System.out.println("CodeCopyStringsTest: OK");
    }

    private static void check(String expected, String name, Object... args) throws Exception {
        String actual = String.format(Locale.ROOT, TestStrings.string(name), args);
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
