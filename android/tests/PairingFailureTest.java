package os.opos.launcher;

public final class PairingFailureTest {
    public static void main(String[] args) {
        PairingFailure failure = new PairingFailure();
        check(failure.errorLine(""), "");

        failure.ended("Pairing expired");
        for (int poll = 0; poll < 3; poll++) check(failure.errorLine(""), "Pairing expired");
        failure.ended("");
        check(failure.errorLine(""), "Pairing expired");

        failure.retried(true);
        check(failure.errorLine(""), "Pairing expired");
        check(failure.errorLine("Checking the answer"), "Checking the answer");
        check(failure.errorLine(""), "Pairing expired");

        failure.retried(false);
        check(failure.errorLine(""), "");

        failure.ended("Code did not match");
        failure.clear();
        check(failure.errorLine(""), "");
        check(failure.text(), "");
        System.out.println("PairingFailureTest: OK");
    }

    private static void check(String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected \"" + expected + "\" but got \"" + actual + "\"");
        }
    }
}
