package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

final class RewriteStitcher {
    private RewriteStitcher() {}

    static String join(RewriteRequest.Mode mode, RewriteRequest.Shape shape, List<String> outputs) {
        List<String> parts = new ArrayList<>();
        String previousHeading = "";
        for (String output : outputs) {
            String value = output == null ? "" : output;
            if (shape == RewriteRequest.Shape.STRUCTURED && !previousHeading.isEmpty()) {
                String[] lines = value.split("\\n", -1);
                if (lines.length > 0 && lines[0].trim().startsWith("## ")
                        && lines[0].trim().substring(3).trim().equalsIgnoreCase(previousHeading)) {
                    value = String.join("\n", java.util.Arrays.copyOfRange(lines, 1, lines.length));
                }
            }
            parts.add(value);
            for (String line : value.split("\\n")) {
                if (line.startsWith("## ")) previousHeading = line.substring(3).trim();
            }
        }
        return String.join("\n\n", parts);
    }
}
