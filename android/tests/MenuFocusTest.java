package os.opos.launcher;

public final class MenuFocusTest {
    public static void main(String[] args) {
        eq(-1, MenuFocus.childToRestore(new boolean[0], new boolean[0]));
        eq(-1, MenuFocus.childToRestore(new boolean[] {false, false}, new boolean[] {false, false}));
        eq(2, MenuFocus.childToRestore(new boolean[] {false, false, true}, new boolean[] {false, false, false}));
        eq(1, MenuFocus.childToRestore(new boolean[] {false, false, false}, new boolean[] {false, true, false}));
        // TalkBack's position wins over input focus when both exist.
        eq(2, MenuFocus.childToRestore(new boolean[] {false, false, true}, new boolean[] {true, false, false}));
        System.out.println("MenuFocusTest: OK");
    }

    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
