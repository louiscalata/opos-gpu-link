package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Host audit that the dialog repaint keeps back-issue colors. */
public final class BackIssueColorWiringTest {
    private static final Pattern COLORED = Pattern.compile(
            "(\\w+)\\.setTextColor\\(|applyTone\\((\\w+)\\)");
    private static final Pattern COMMENT = Pattern.compile("//[^\n]*|/\\*[\\s\\S]*?\\*/");
    private static final Set<String> LIVE_CARD_ONLY = Set.of("tonightLeader", "bar");

    public static void main(String[] args) throws Exception {
        String source = COMMENT.matcher(Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"))).replaceAll("");
        require(method(source, "private static void keepColor("),
                "view.setTag(R.id.keeps_color, Boolean.TRUE);");
        requireGuardedRepaint(method(source, "private void recolorChrome("));
        for (String signature : new String[]{
                "private void showBackIssue(", "private LinearLayout savedArticle(",
                "private void addThenVersusNow(", "private LinearLayout thenNowCard(",
                "private LinearLayout thenNowBlock(", "private void fillTonightRows("}) {
            requireColoredViewsKept(signature, method(source, signature));
        }
        System.out.println("BackIssueColorWiringTest: OK");
    }

    private static void requireGuardedRepaint(String body) {
        String paint = "((TextView) view).setTextColor(ink);";
        int call = body.indexOf(paint);
        if (call < 0 || body.indexOf(paint, call + 1) >= 0) {
            throw new AssertionError("recolorChrome must paint text views in one place");
        }
        int condition = body.lastIndexOf("if (view instanceof TextView", call);
        int open = body.indexOf(") {", condition);
        if (condition < 0 || open < 0 || !body.substring(open + 3, call).isBlank()
                || !body.substring(condition, open).contains("view.getTag(R.id.keeps_color) == null")) {
            throw new AssertionError("recolorChrome paints text views without the keeps_color check");
        }
        if (count(body, ".setTextColor(") != 3) {
            throw new AssertionError("recolorChrome sets a text color outside the field,"
                    + " notes tab and guarded text branches");
        }
    }

    private static void requireColoredViewsKept(String signature, String body) {
        Matcher colored = COLORED.matcher(body);
        while (colored.find()) {
            String view = colored.group(1) != null ? colored.group(1) : colored.group(2);
            if (LIVE_CARD_ONLY.contains(view)) continue;
            int colorings = count(body, view + ".setTextColor(") + count(body, "applyTone(" + view + ")");
            if (count(body, "keepColor(" + view + ")") < colorings) {
                throw new AssertionError(signature + " colors " + view + " without keepColor");
            }
        }
    }

    private static int count(String source, String text) {
        int found = 0;
        boolean name = Character.isJavaIdentifierStart(text.charAt(0));
        for (int i = source.indexOf(text); i >= 0; i = source.indexOf(text, i + 1)) {
            if (!name || i == 0 || !Character.isJavaIdentifierPart(source.charAt(i - 1))) found++;
        }
        return found;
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
