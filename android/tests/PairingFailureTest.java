package os.opos.launcher;

public final class PairingFailureTest {
    public static void main(String[] args) {
        PairingFailure failure = new PairingFailure();
        check(failure.errorLine(""), "");

        failure.ended("Pairing expired");
        check(failure.errorLine(""), "Pairing expired");
        failure.ended("");
        check(failure.errorLine(""), "Pairing expired");
        check(failure.errorLine("Checking the answer"), "Checking the answer");
        check(failure.errorLine(""), "Pairing expired");

        failure.ended("Code did not match");
        check(failure.errorLine(""), "Code did not match");
        failure.clear();
        check(failure.errorLine(""), "");
        System.out.println("PairingFailureTest: OK");
    }

    private static void check(String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected \"" + expected + "\" but got \"" + actual + "\"");
        }
    }
}
