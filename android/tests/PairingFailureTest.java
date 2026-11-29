package os.opos.launcher;

public final class PairingFailureTest {
    public static void main(String[] args) {
        PairingFailure failure = new PairingFailure();
        check(failure.errorLine(""), "");

        failure.ended(false, false, "", "Pairing expired");
        check(failure.errorLine(""), "Pairing expired");
        failure.ended(false, false, "", "");
        check(failure.errorLine(""), "Pairing expired");
        check(failure.errorLine("Checking the answer"), "Checking the answer");
        check(failure.errorLine(""), "Pairing expired");
        check(failure.retryErrorLine(""), "Pairing expired");
        check(failure.retryErrorLine("Retry failed"), "Pairing expired");

        failure.ended(false, false, "Code did not match", "Pairing expired");
        check(failure.errorLine(""), "Code did not match");
        failure.clear();
        check(failure.retryErrorLine(""), "");
        check(failure.retryErrorLine("Retry failed"), "Retry failed");

        String expiry = PairingPrompt.lapsed(1, 3000, true) ? "Pairing expired" : "";
        failure.ended(true, true, "Could not confirm pairing", expiry);
        check(failure.errorLine(""), "");
        failure.ended(true, false, "Could not confirm pairing", expiry);
        check(failure.errorLine(""), "Could not confirm pairing");
        failure.ended(false, true, "Could not confirm pairing", expiry);
        check(failure.errorLine(""), "Could not confirm pairing");
        System.out.println("PairingFailureTest: OK");
    }

    private static void check(String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected \"" + expected + "\" but got \"" + actual + "\"");
        }
    }
}
