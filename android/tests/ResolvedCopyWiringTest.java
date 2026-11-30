package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ResolvedCopyWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", " ");
        for (var field : R.string.class.getDeclaredFields()) {
            TestStrings.string(field.getName());
        }
        String setup = between(source, "private void setupDeviceBand(",
                "private void applyDeviceBandMode(");
        require(setup, "DeviceLayoutPolicy.phoneName(configuredName, Build.MODEL, "
                + "getString(R.string.device_phone_name))");
        require(setup, "deviceBand.setContentDescription(getString(DeviceLayoutPolicy.description(deviceLinkState), "
                + "devicePhoneName.getText().toString(), "
                + "ComputerWords.title(ComputerWords.current())));");
        String render = between(source, "private void renderDeviceBand(",
                "private void styleDeviceBand(");
        require(render, "deviceLinkState = DeviceLayoutPolicy.linkState(cableConnected, linkConnected, "
                + "hasVisibleStreamingPcAnswer(), pausedAfterFreshSnapshot, errorState);");
        require(source, "return ShownLanes.streaming(shown, answerField(snapshot, shown, \"state\"), displayed);");
        require(render, "setIfChanged(deviceLink, getString(DeviceLayoutPolicy.linkLabel(deviceLinkState)));");
        require(render, "String description = getString(DeviceLayoutPolicy.description(deviceLinkState), "
                + "devicePhoneName.getText().toString(), name);");
        require(render, "deviceBand.setContentDescription(description);");

        String heat = between(source, "private void showHeat(", "private void showBattery(");
        int guard = heat.indexOf("if (!HeatMeter.known(status)) {");
        int hidden = heat.indexOf("return;", guard);
        int word = heat.indexOf("getString(HeatMeter.word(status))");
        if (guard < 0 || hidden < 0 || word < hidden) {
            throw new AssertionError("Unknown heat status is formatted before it is hidden");
        }
        require(heat, "boolean compactHeat = coverMode || compactLayout;");
        require(heat, "setIfChanged(heatMeter, getString(HeatMeter.label(compactHeat), word));");
        require(heat, "heatMeter.setContentDescription(getString(R.string.heat_description, word));");
        require(source, "optionRow(getString(UiSettings.themeCaption(id)),");
        require(source, "optionRow(getString(DesignLab.caption(id)),");
        require(source, "notes.setHint(R.string.notes_empty_hint);");
        require(source, "ClipData.newPlainText(getString(R.string.save_to_notes), block);");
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
