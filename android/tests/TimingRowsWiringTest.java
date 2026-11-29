package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit that the live timing rows are updated in place between snapshots. */
public final class TimingRowsWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String set = between(source, "private void setTonightTiming(String timing, List<",
                "private void fillTonightRows(");
        if (set.contains("lanes == tonightLanes")) {
            throw new AssertionError("Timing rows still compare a new lane list by identity");
        }
        String fill = between(source, "private void fillTonightRows(",
                "private TextView addTimingNote(");
        require(fill, "boolean rebuild = !shape.equals(container.getTag(R.id.timing_rows_shape));");
        String rebuild = between(fill, "if (rebuild) {", "}");
        require(rebuild, "container.removeAllViews();");
        require(rebuild, "container.setTag(R.id.timing_rows_shape, shape);");
        if (fill.indexOf("removeAllViews") != fill.lastIndexOf("removeAllViews")) {
            throw new AssertionError("Timing rows are cleared outside the shape-change branch");
        }
        String reused = fill.substring(fill.indexOf("if (TonightRows.focusable(lane)) {"));
        require(reused, "line.setContentDescription(description);");
        require(reused, "bar.setVisibility(hasBar ? View.VISIBLE : View.GONE);");
        require(source, "tonightRows.setTag(R.id.timing_rows_shape, null);\n"
                + "            fillTonightRows(tonightRows,");
        System.out.println("TimingRowsWiringTest: OK");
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
