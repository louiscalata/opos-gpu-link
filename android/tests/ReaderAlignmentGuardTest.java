package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

final class ReaderAlignmentGuardTest {
    public static void main(String[] args) throws Exception {
        // ReaderTextStyle uses the Android view tree, which the host suite cannot load.
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/ReaderTextStyle.java"));
        if (!source.contains("== Gravity.CENTER_HORIZONTAL || alignment == View.TEXT_ALIGNMENT_CENTER")
                || !source.contains("appliedGravity = centered || masthead ? gravity")
                || !source.contains("appliedAlignment = centered || masthead ? alignment")
                || !source.contains("text.setGravity(appliedGravity)")
                || !source.contains("text.setTextAlignment(appliedAlignment)")) {
            throw new AssertionError("Reader styling must preserve centered button and tab text");
        }
        System.out.println("ReaderAlignmentGuardTest: OK");
    }
}
