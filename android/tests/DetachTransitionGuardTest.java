package os.opos.launcher;

public final class DetachTransitionGuardTest {
    public static void main(String[] args) throws Exception {
        // Host tests cannot load MainActivity, so guard the fix by source: detach() must end the
        // parent's LayoutTransition, or re-adding the stopped lane's Retry throws on device.
        String source = java.nio.file.Files.readString(java.nio.file.Paths.get(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("private static void detach(View view)");
        if (start < 0) throw new AssertionError("detach(View) not found");
        int end = source.indexOf("\n    }\n", start);
        String body = source.substring(start, end);
        if (!body.contains("endViewTransition(view)")) {
            throw new AssertionError("detach must call endViewTransition");
        }
        System.out.println("DetachTransitionGuardTest: OK");
    }
}
