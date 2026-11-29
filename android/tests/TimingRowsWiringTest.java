package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit that the live timing rows are updated in place between snapshots. */
public final class TimingRowsWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", " ");
        String set = between(source, "private void setTimingRows(String timing, List<",
                "private void fillTimingRows(");
        if (set.contains("lanes == runLanes")) {
            throw new AssertionError("Timing rows still compare a new lane list by identity");
        }
        String fill = between(source, "private void fillTimingRows(",
                "private TextView addTimingNote(");
        require(fill, "boolean rebuild = !shape.equals(container.getTag(R.id.timing_rows_shape))"
                + " || container.getChildCount() != TimingRows.viewCount(rows, rowLanes);",
                "Rows must rebuild when the shape tag or the child count does not match");
        String rebuild = between(fill, "if (rebuild) {", "}");
        require(rebuild, "container.removeAllViews();", "A shape change must clear the rows");
        require(rebuild, "container.setTag(R.id.timing_rows_shape, shape);",
                "A shape change must store the new shape");
        if (fill.indexOf("removeAllViews") != fill.lastIndexOf("removeAllViews")) {
            throw new AssertionError("Timing rows are cleared outside the shape-change branch");
        }
        String reused = after(fill, "if (TimingRows.focusable(lane)) {");
        require(reused, "TimingRows.description(row, lane, line.isAccessibilityFocused());",
                "A focused row must not change its description on every word");
        require(reused, "line.setContentDescription(description);",
                "Reused rows must update their description");
        require(reused, "bar.setVisibility(hasBar ? View.VISIBLE : View.GONE);",
                "Reused rows must update their words bar");
        require(source, "runRows.setTag(R.id.timing_rows_shape, null); fillTimingRows(runRows,",
                "A type size change must rebuild the rows");
        System.out.println("TimingRowsWiringTest: OK");
    }

    private static String between(String source, String start, String end) {
        String rest = after(source, start);
        int to = rest.indexOf(end);
        if (to < 0) throw new AssertionError("Missing end of section after " + start + ": " + end);
        return rest.substring(0, to);
    }

    private static String after(String source, String start) {
        int from = source.indexOf(start);
        if (from < 0) throw new AssertionError("Missing section start: " + start);
        return source.substring(from + start.length());
    }

    private static void require(String source, String text, String why) {
        if (!source.contains(text)) throw new AssertionError(why + "; missing: " + text);
    }
}
