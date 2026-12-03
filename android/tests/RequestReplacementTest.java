package os.opos.launcher;

public final class RequestReplacementTest {
    public static void main(String[] args) {
        check(RequestReplacement.allNewer(102, 100_900, false));
        check(!RequestReplacement.allNewer(101, 100_900, false));
        check(!RequestReplacement.allNewer(0, 100_900, false));
        check(!RequestReplacement.allNewer(102, 0, false));
        check(!RequestReplacement.allNewer(Double.POSITIVE_INFINITY, 100_900, false));
        check(RequestReplacement.allNewer(100, 100_900, true));
        check(!RequestReplacement.allNewer(99, 100_900, true));
        check(!RequestReplacement.allNewer(0, 100_900, true));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
