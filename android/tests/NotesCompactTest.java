package os.opos.launcher;

public final class NotesCompactTest {
    public static void main(String[] args) throws Exception {
        check(NotesCompact.empty(null));
        check(NotesCompact.empty(""));
        check(NotesCompact.empty("  \n "));
        check(!NotesCompact.empty("buy cables"));
        check(!NotesCompact.drawFillerRules(""));
        check(NotesCompact.drawFillerRules("a note"));
        equal("Tap to add a note", TestStrings.string("notes_empty_hint"));
        System.out.println("NotesCompactTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
