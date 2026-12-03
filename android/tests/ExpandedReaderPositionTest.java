package os.opos.launcher;

public final class ExpandedReaderPositionTest {
    public static void main(String[] args) {
        ExpandedReaderPosition saved = new ExpandedReaderPosition("g1", "old", 230, true, false, true);
        check(saved.matches("old") && !saved.matches("replacement") && !saved.matches(null));
        check(saved.wantedScrollY(true) == 230 && saved.wantedScrollY(false) == 230);
        ExpandedReaderPosition following = new ExpandedReaderPosition("phone", "live", 470, false, true, false);
        check(following.wantedScrollY(true) == Integer.MAX_VALUE && following.wantedScrollY(false) == 470);
        check(!new ExpandedReaderPosition("unknown", "old", 15, true, false, false).matches("old"));
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
