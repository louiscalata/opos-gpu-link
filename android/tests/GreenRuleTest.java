package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Keep green on success, with other live states in ink. */
public final class GreenRuleTest {
    public static void main(String[] args) throws Exception {
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            for (int status = 0; status <= 6; status++) {
                for (String color : new String[] {HeatMeter.textColor(status, palette),
                        HeatMeter.chipColor(status, palette)}) {
                    check(color == null || color.equals(palette.ink()) || color.equals(palette.paper()),
                            "heat status " + status + " is ink or paper, never red or green");
                }
            }
            check(palette.colorForTone(UiPalette.tone("Done")).equals(palette.ok()),
                    "Done keeps success green");
        }

        // MainActivity is Android-only, so host tests inspect the display wiring here.
        String activity = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        check(activity.contains("heatMeter.setTextColor(parseHex(HeatMeter.textColor(status, palette)));")
                        && activity.contains("String chip = HeatMeter.chipColor(status, palette);")
                        && activity.contains("heatMeter.setBackgroundColor(chip == null ? Color.TRANSPARENT : parseHex(chip));"),
                "heat meter uses its tested colours");
        System.out.println("GreenRuleTest: OK");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
