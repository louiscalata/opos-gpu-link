package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit that the dialog repaint keeps back-issue tones; colors still need a phone check. */
public final class BackIssueToneWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String recolor = between(source, "private void recolorChrome(",
                "private static void keepTone(");
        require(recolor, "view.getTag(R.id.keeps_tone) == null");
        require(between(source, "private LinearLayout savedArticle(",
                "private void showBackIssue("), "keepTone(stateView)");
        require(between(source, "private void showBackIssue(",
                "private void refreshHistoryIssue("), "keepTone(linked)");
        String rows = between(source, "private void fillTonightRows(", "line.addView(label,");
        require(rows, "keepTone(note)");
        require(rows, "keepTone(label)");
        require(rows, "keepTone(value)");
        System.out.println("BackIssueToneWiringTest: OK");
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
