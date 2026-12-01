package os.opos.launcher;

public final class OneLineMastheadPolicyTest {
    public static void main(String[] args) {
        equal(40, OneLineMastheadPolicy.heightDp(1f));
        equal(48, OneLineMastheadPolicy.heightDp(1.5f));
        equal(48, OneLineMastheadPolicy.heightDp(2f));
        equal("● Phone cool", OneLineMastheadPolicy.heat("Phone", "cool"));
        equal("● Galaxy Z Flip 6 warm", OneLineMastheadPolicy.heat("Galaxy Z Flip 6", "warm"));
        System.out.println("OneLineMastheadPolicyTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
