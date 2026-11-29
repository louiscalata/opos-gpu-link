package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Keep green on success and live work, not on heat or the fastest line. */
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
        String tonight = between(activity, "private void fillTonightRows(",
                "List<TonightRows.Row> rows = TonightRows.parse(timing);");
        check(tonight.contains("tonightLeader.setTextColor(parseHex(palette.ink()));"),
                "fastest line uses ink");
        check(!tonight.contains("palette.ok()"), "fastest line never uses success green");
        check(activity.contains("heatMeter.setTextColor(parseHex(HeatMeter.textColor(status, palette)));")
                        && activity.contains("String chip = HeatMeter.chipColor(status, palette);")
                        && activity.contains("heatMeter.setBackgroundColor(chip == null ? Color.TRANSPARENT : parseHex(chip));"),
                "heat meter uses its tested colours");
        String working = between(activity, "private void setWorkingText(",
                "/** Shows or hides one lane's working line;");
        check(working.contains("int green = parseHex(palette.ok());")
                        && working.contains("spans.bullet = new AlphaColorSpan(green);"),
                "live working bullet keeps success green");
        // setWorkingText styles only what WorkingIndicator.styling returns: the line is
        // normalised (null to "") before any span is computed or the text is built.
        int plan = working.indexOf("WorkingIndicator.Styling plan = WorkingIndicator.styling(line);");
        check(plan >= 0 && plan < working.indexOf("new SpannableString(plan.text)"),
                "setWorkingText normalises its line before styling");
        for (String raw : new String[] {"new SpannableString(line)", "WorkingIndicator.bulletEnd(",
                "WorkingIndicator.dotSpans(", "spans.line = line;"}) {
            check(!working.contains(raw), "setWorkingText uses the normalised plan, not " + raw);
        }
        System.out.println("GreenRuleTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from);
        if (from < 0 || to < 0) throw new AssertionError("fastest line wiring missing");
        return source.substring(from, to);
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
