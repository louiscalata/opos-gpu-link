package os.opos.launcher;

public final class NotesSwipePolicyTest {
    public static void main(String[] args) {
        check(!NotesSwipePolicy.shouldDelete(100f, 20f, 0f, 80f));
        check(!NotesSwipePolicy.shouldDelete(100f, 20.5f, 0f, 80f));
        check(NotesSwipePolicy.shouldDelete(100f, 19f, 0f, 80f));
        check(!NotesSwipePolicy.shouldDelete(100f, 181f, 0f, 80f));
        check(!NotesSwipePolicy.shouldDelete(-1f, -200f, 0f, 80f));
        check(!NotesSwipePolicy.shouldDelete(100f, 19f, 90f, 80f));
        equal(80, NotesSwipePolicy.THRESHOLD_DP);
        System.out.println("NotesSwipePolicyTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
