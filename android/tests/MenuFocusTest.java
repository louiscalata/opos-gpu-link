package os.opos.launcher;

public final class MenuFocusTest {
    public static void main(String[] args) throws Exception {
        eq(-1, MenuFocus.childToRestore(new boolean[0], new boolean[0]));
        eq(-1, MenuFocus.childToRestore(new boolean[] {false, false}, new boolean[] {false, false}));
        eq(2, MenuFocus.childToRestore(new boolean[] {false, false, true}, new boolean[] {false, false, false}));
        eq(1, MenuFocus.childToRestore(new boolean[] {false, false, false}, new boolean[] {false, true, false}));
        // TalkBack's position wins over input focus when both exist.
        eq(2, MenuFocus.childToRestore(new boolean[] {false, false, true}, new boolean[] {true, false, false}));
        // MainActivity is Android-only: check that the focused row is read before the old menu
        // window is dismissed and restored after the new one is shown.
        String source = java.nio.file.Files.readString(java.nio.file.Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int sync = source.indexOf("private void syncMenuPopup()");
        int read = source.indexOf("menuFocusedChild(content)", sync);
        int dismiss = source.indexOf("popup.dismiss();", sync);
        int show = source.indexOf("showMenuPopup(content,", sync);
        int restore = source.indexOf("restoreMenuFocus(content, focusedChild)", sync);
        if (!(sync >= 0 && read > sync && read < dismiss && dismiss < show && show < restore)) {
            throw new AssertionError("menu focus must be read, then dismissed, shown, restored");
        }
        System.out.println("MenuFocusTest: OK");
    }

    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
