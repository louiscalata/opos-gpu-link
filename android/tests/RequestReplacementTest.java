package os.opos.launcher;

public final class RequestReplacementTest {
    public static void main(String[] args) {
        check(RequestReplacement.allNewer(102, 100_900));
        check(!RequestReplacement.allNewer(101, 100_900));
        check(!RequestReplacement.allNewer(0, 100_900));
        check(!RequestReplacement.allNewer(102, 0));
        check(!RequestReplacement.allNewer(Double.POSITIVE_INFINITY, 100_900));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
