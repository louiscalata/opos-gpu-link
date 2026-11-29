package os.opos.launcher;

public final class NotesCompactTest {
    public static void main(String[] args) {
        check(NotesCompact.empty(null));
        check(NotesCompact.empty(""));
        check(NotesCompact.empty("  \n "));
        check(!NotesCompact.empty("buy cables"));
        check(!NotesCompact.drawFillerRules(""));
        check(NotesCompact.drawFillerRules("a note"));
        check(NotesCompact.EDITOR_MIN_DP <= 48);
        check(NotesCompact.EDITOR_MIN_DP >= 32);
        equal("Tap to add a note", NotesCompact.EMPTY_HINT);
        System.out.println("NotesCompactTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
