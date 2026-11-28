package os.opos.launcher;

import java.util.Map;

public final class ForgetActionTest {
    public static void main(String[] args) {
        Map<String, String> bound = ForgetAction.body("0123456789abcdef", null);
        equal(2, bound.size());
        equal("forget", bound.get("action"));
        equal("0123456789abcdef", bound.get("expect"));
        check(!bound.containsKey("proof"));
        Map<String, String> proven = ForgetAction.body("3bdde51499026e60",
                "802c6324baeb5af849a83e6f12a8b3c8083369850acb7f2f6109e25ba7e03cb5");
        equal(3, proven.size());
        equal("forget", proven.get("action"));
        equal("3bdde51499026e60", proven.get("expect"));
        equal("802c6324baeb5af849a83e6f12a8b3c8083369850acb7f2f6109e25ba7e03cb5",
                proven.get("proof"));
        check(!ForgetAction.body("0123456789abcdef", "").containsKey("proof"));
        // expect is mandatory: without a shown pc id nothing is sent, even with a proof.
        check(ForgetAction.body("", "ab") == null);
        check(ForgetAction.body(null, null) == null);
        check(ForgetAction.body("unavailable", "ab") == null);
        check(ForgetAction.canConfirm("Stage PC", "0123456789abcdef",
                "Stage PC", "0123456789abcdef"));
        check(!ForgetAction.canConfirm("Stage PC", "0123456789abcdef",
                "Stage PC", "fedcba9876543210"));
        check(!ForgetAction.canConfirm("Stage PC", "0123456789abcdef",
                null, ""));
        check(ForgetAction.canConfirm("Legacy PC", "", "Legacy PC", ""));
        check(!ForgetAction.canConfirm("Legacy PC", "", "Other PC", ""));
        check(!ForgetAction.canConfirm("Legacy PC", "", "Legacy PC",
                "0123456789abcdef"));
        System.out.println("ForgetActionTest: OK");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
