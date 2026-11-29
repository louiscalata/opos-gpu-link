package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit that the dialog repaint keeps back-issue tones; colors still need a phone check. */
public final class BackIssueToneWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        require(method(source, "private static void keepTone("),
                "view.setTag(R.id.keeps_tone, Boolean.TRUE);");
        require(method(source, "private void recolorChrome("),
                "view.getTag(R.id.keeps_tone) == null");
        require(method(source, "private LinearLayout savedArticle("), "keepTone(stateView)");
        require(method(source, "private void showBackIssue("), "keepTone(linked)");
        String rows = method(source, "private void fillTonightRows(");
        require(rows, "keepTone(note)");
        require(rows, "keepTone(label)");
        require(rows, "keepTone(value)");
        System.out.println("BackIssueToneWiringTest: OK");
    }

    private static String method(String source, String signature) {
        int from = source.indexOf(signature);
        if (from < 0) throw new AssertionError("Method missing: " + signature);
        int depth = 0;
        for (int i = source.indexOf('{', from); i >= 0 && i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return source.substring(from, i + 1);
        }
        throw new AssertionError("Method not closed: " + signature);
    }

    private static void require(String source, String text) {
        if (!source.contains(text)) throw new AssertionError("Missing " + text);
    }
}
