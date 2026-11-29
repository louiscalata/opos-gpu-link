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
        if (set.contains("lanes == timingLanes")) {
            throw new AssertionError("Timing rows still compare a new lane list by identity");
        }
        String fill = between(source, "private void fillTimingRows(",
                "private TextView addTimingNote(");
        require(fill, "boolean rebuild = !shape.equals(container.getTag(R.id.timing_rows_shape));",
                "Rows must rebuild when the shape changes");
        String rebuild = between(fill, "if (rebuild) {", "}");
        require(rebuild, "container.removeAllViews();", "A shape change must clear the rows");
        require(rebuild, "container.setTag(R.id.timing_rows_shape, shape);",
                "A shape change must store the new shape");
        if (fill.indexOf("removeAllViews") != fill.lastIndexOf("removeAllViews")) {
            throw new AssertionError("Timing rows are cleared outside the shape-change branch");
        }
        String reused = after(fill, "if (TimingRows.focusable(lane)) {");
        String tag = "line.setTag(R.id.timing_row_on_focus, RaceLine.rowDescription(row.label,"
                + " row.value, lane.words));";
        String afterTag = after(reused, tag);
        require(afterTag, "TimingRows.viewDescription(row, lane);",
                "Rows must take their view description from TimingRows");
        require(afterTag, "line.setContentDescription(description);",
                "Rows must store the latest count before updating the view description");
        require(between(source, "private LinearLayout addTimingLine(", "private TextView addTimingBar("),
                "CharSequence description = (CharSequence) host.getTag(R.id.timing_row_on_focus);"
                        + " if (description != null) info.setContentDescription(description);",
                "The accessibility node must use the tagged description when available");
        require(reused, "bar.setVisibility(hasBar ? View.VISIBLE : View.GONE);",
                "Reused rows must update their words bar");
        require(source, "included, article.words, pending, marker, interrupted, pane));",
                "Lanes must carry their pane so rows follow it");
        require(source, "timingRows.setTag(R.id.timing_rows_shape, null); fillTimingRows(timingRows,",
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
