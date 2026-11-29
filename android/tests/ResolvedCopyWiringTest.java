package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit of where MainActivity fills in the device band and heat meter resources. */
public final class ResolvedCopyWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", " ");
        String setup = between(source, "private void setupDeviceBand(",
                "private void applyDeviceBandMode(");
        require(setup, "getString(DeviceLayoutPolicy.description(deviceLinkState), "
                + "devicePhoneName.getText().toString(), "
                + "ComputerWords.title(ComputerWords.current()))");
        String render = between(source, "private void renderDeviceBand(",
                "styleDeviceBand();");
        require(render, "getString(DeviceLayoutPolicy.description(deviceLinkState), "
                + "devicePhoneName.getText().toString(), name)");

        String heat = between(source, "private void showHeat(", "private void showBattery(");
        int guard = heat.indexOf("if (!HeatMeter.known(status)) {");
        int hidden = heat.indexOf("return;", guard);
        int word = heat.indexOf("HeatMeter.word(status,");
        if (guard < 0 || hidden < 0 || word < hidden) {
            throw new AssertionError("Unknown heat status is formatted before it is hidden");
        }
        require(heat, "boolean compactHeat = coverMode || compactLayout;");
        require(heat, "setIfChanged(heatMeter, getString(HeatMeter.label(compactHeat), word));");
        require(heat, "heatMeter.setContentDescription(getString(R.string.heat_description, word));");
        System.out.println("ResolvedCopyWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }
}
