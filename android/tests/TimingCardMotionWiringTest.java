package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit: the timing card, whose rows are rebuilt each refresh, gets no layout transition. */
public final class TimingCardMotionWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", " ");
        int from = source.indexOf("private void enableSmoothGrowth(ViewGroup group) {");
        int to = source.indexOf("new LayoutTransition()", from);
        if (from < 0 || to < 0) throw new AssertionError("enableSmoothGrowth boundary missing");
        if (!source.substring(from, to).contains(
                "if (!MotionPolicy.animateLayout(group == timingCard, reduceMotionEnabled)) {"
                        + " group.setLayoutTransition(null); return; }")) {
            throw new AssertionError("Timing card must not get a layout transition");
        }
        if (!source.contains("if (timingCard != null) enableSmoothGrowth(timingCard);")) {
            throw new AssertionError("Timing card must pass through enableSmoothGrowth");
        }
        System.out.println("TimingCardMotionWiringTest: OK");
    }
}
