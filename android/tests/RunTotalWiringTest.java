package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit: the run total keeps fixed bounds while the timing card animates size changes. */
public final class RunTotalWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        require(source, "if (timingCard != null) enableSmoothGrowth(timingCard);");
        require(source, "timingCard.addView(tonightCount, new LinearLayout.LayoutParams(\n"
                + "                LinearLayout.LayoutParams.MATCH_PARENT,");
        if (source.contains("timingCard.addView(tonightCount);")) {
            throw new AssertionError("Run total width follows its value inside an animated card");
        }
        System.out.println("RunTotalWiringTest: OK");
    }

    private static void require(String source, String expected) {
        if (!source.contains(expected)) throw new AssertionError("Missing: " + expected);
    }
}
