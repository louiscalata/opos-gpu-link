package os.opos.launcher;

public final class RearrangeTransitionGuardTest {
    public static void main(String[] args) throws Exception {
        // Host tests cannot load MainActivity, so guard the fix by source: arrangeArticles() must
        // clear the answer groups with their LayoutTransition suspended. A plain removeAllViews()
        // leaves each card in the group's disappearing list, and when that animation ends the
        // group nulls the card's parent after it was re-added. The next accessibility traversal
        // then crashes the app ("parameter must be a descendant of this view").
        String source = java.nio.file.Files.readString(java.nio.file.Paths.get(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        String body = method(source, "private void arrangeArticles()");
        for (String group : new String[]{"answers", "leftColumn", "rightColumn", "columns"}) {
            if (body.contains(group + ".removeAllViews()")) {
                throw new AssertionError("arrangeArticles must not call " + group + ".removeAllViews()");
            }
            if (!body.contains("removeAllViewsNow(" + group + ")")) {
                throw new AssertionError("arrangeArticles must clear " + group + " with removeAllViewsNow");
            }
        }
        String helper = method(source, "private static void removeAllViewsNow(ViewGroup group)");
        int off = helper.indexOf("setLayoutTransition(null)");
        int clear = helper.indexOf("removeAllViews()");
        int restore = helper.indexOf("setLayoutTransition(transition)");
        if (off < 0 || clear < off || restore < clear) {
            throw new AssertionError("removeAllViewsNow must drop the transition, clear, then restore it");
        }
        System.out.println("RearrangeTransitionGuardTest: OK");
    }

    private static String method(String source, String signature) {
        int start = source.indexOf(signature);
        if (start < 0) throw new AssertionError(signature + " not found");
        int end = source.indexOf("\n    }\n", start);
        return source.substring(start, end);
    }
}
