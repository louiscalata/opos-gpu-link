package os.opos.launcher;

public final class WelcomePolicyTest {
    public static void main(String[] args) {
        check(WelcomePolicy.shouldShow(true, false, false));   // first run of a new phone
        check(!WelcomePolicy.shouldShow(true, true, false));   // already dismissed
        check(!WelcomePolicy.shouldShow(true, false, true));   // saved answers: not a first run
        check(!WelcomePolicy.shouldShow(false, false, false)); // layout rebuild, not a launch
        System.out.println("WelcomePolicyTest: OK");
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
