package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ModelToggleWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("TextView toggle = bodyText", source.indexOf("void addModelRow("));
        int end = source.indexOf("private String issueDate(", start);
        if (start < 0 || end < 0) throw new AssertionError("Missing Model Selection toggle");
        String toggle = source.substring(start, end);
        if (!toggle.contains("getString(on ? R.string.model_toggle_on : R.string.model_toggle_off)")
                || !toggle.contains("palette.selectionText(on)")
                || !"On".equals(TestStrings.string("model_toggle_on"))
                || !"Off".equals(TestStrings.string("model_toggle_off"))) {
            throw new AssertionError("Show the Model Selection state with the matching selection ink");
        }
        if (!toggle.contains("toggle.setTag(R.id.model_toggle_selected, on)")
                || !toggle.contains("info.setCheckable(true)")
                || !toggle.contains("info.setChecked(Boolean.TRUE.equals(host.getTag(R.id.model_toggle_selected)))")
                || !toggle.contains("event.setChecked(Boolean.TRUE.equals(host.getTag(R.id.model_toggle_selected)))")) {
            throw new AssertionError("Expose the same checked state to accessibility");
        }
        System.out.println("ModelToggleWiringTest: OK");
    }
}
