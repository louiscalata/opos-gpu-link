package os.opos.launcher;

public final class LineSnapTest {
    public static void main(String[] args) {
        equal(24, LineSnap.snapTop(47, new int[]{0, 24, 49, 73}));
        equal(49, LineSnap.snapTop(72, new int[]{0, 24, 49, 73}));
        equal(73, LineSnap.snapTop(1000, new int[]{0, 24, 49, 73}));
        equal(0, LineSnap.snapTop(-1, new int[]{0, 24}));
        equal(0, LineSnap.snapTop(20, new int[0]));
        System.out.println("LineSnapTest: OK");
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
