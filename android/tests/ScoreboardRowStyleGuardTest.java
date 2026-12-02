package os.opos.launcher;

public final class ScoreboardRowStyleGuardTest {
    public static void main(String[] args) throws Exception {
        // Host tests cannot load MainActivity, so guard by source: the tree-wide Button restyle
        // must leave the scoreboard's transparent row targets alone.
        String source = java.nio.file.Files.readString(java.nio.file.Paths.get(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("private void recolorChrome(");
        if (start < 0) throw new AssertionError("recolorChrome not found");
        int end = source.indexOf("styleChromeOutline(button);", start);
        String body = source.substring(start, end);
        if (!body.contains("getParent() instanceof ScoreboardView")) {
            throw new AssertionError("recolorChrome must skip ScoreboardView row buttons");
        }
        System.out.println("ScoreboardRowStyleGuardTest: OK");
    }
}
