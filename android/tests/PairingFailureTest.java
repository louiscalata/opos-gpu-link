package os.opos.launcher;

public final class PairingFailureTest {
    public static void main(String[] args) {
        PairingFailure failure = new PairingFailure();
        check(failure.errorLine(""), "");

        failure.ended(false, "", "Pairing expired");
        check(failure.errorLine(""), "Pairing expired");
        failure.ended(false, "", "");
        check(failure.errorLine(""), "Pairing expired");
        check(failure.errorLine("Checking the answer"), "Checking the answer");
        check(failure.errorLine("Checking the answer", "Retry failed"), "Checking the answer");
        check(failure.errorLine("No answer appeared", "Retry failed"), "No answer appeared");
        check(failure.errorLine("", ""), "Pairing expired");
        check(failure.errorLine("", "Retry failed"), "Pairing expired");

        failure.clear();
        check(failure.errorLine("", "Retry failed"), "Retry failed");

        check(PairingPrompt.oldRequest("That request is no longer waiting."));
        check(PairingPrompt.lapsed(1, 0));
        failure.ended(false, "Code did not match or timed out", "Pairing expired");
        check(failure.errorLine(""), "Code did not match or timed out");
        failure.ended(false, "", "");
        check(failure.errorLine(""), "Code did not match or timed out");

        failure.clear();
        failure.ended(false, "Code did not match", "Pairing expired");
        check(failure.errorLine(""), "Code did not match");

        failure.clear();
        failure.responseLost(true);
        failure.ended(false, "", "Pairing expired");
        check(failure.errorLine(""), "");
        failure.ended(false, "", "Pairing expired");
        check(failure.errorLine(""), "");
        failure.ended(true, "", "");
        check(failure.errorLine(""), "");

        failure.responseLost(true);
        failure.ended(false, "", "");
        check(failure.errorLine(""), "");
        failure.ended(true, "", "");
        check(failure.errorLine(""), "");

        failure.responseLost(false);
        failure.ended(true, "", "");
        check(failure.errorLine(""), "");
        failure.responseLost(false);
        failure.ended(false, "", "");
        check(failure.errorLine(""), "");

        failure.clear();
        failure.ended(false, "Code mismatch", "Pairing expired");
        check(failure.errorLine(""), "Code mismatch");
        check(failure.errorLine("Answer pending"), "Answer pending");
        check(failure.errorLine("", "Automatic retry failed"), "Code mismatch");
        failure.clear();
        check(failure.errorLine("", "Manual retry failed"), "Manual retry failed");

        failure.ended(false, "Pairing expired", "");
        failure.clear(); // New request or manual retry.
        check(failure.errorLine(""), "");

        failure.responseLost(false);
        failure.ended(false, "", "");
        check(failure.errorLine(""), "");
        failure.responseLost(false);
        failure.ended(true, "", "");
        check(failure.errorLine("Could not confirm"), "Could not confirm");

        failure.responseLost(true);
        failure.ended(false, "Could not confirm", "");
        failure.clear();
        failure.ended(true, "", "");
        check(failure.errorLine(""), "");

        System.out.println("PairingFailureTest: OK");
    }

    private static void check(String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected \"" + expected + "\" but got \"" + actual + "\"");
        }
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
