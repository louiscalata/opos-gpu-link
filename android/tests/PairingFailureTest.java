package os.opos.launcher;

public final class PairingFailureTest {
    public static void main(String[] args) {
        aLostReplyThatExpiresUnseenIsStillReported();
        PairingFailure failure = new PairingFailure();
        failure.observe("738414", 0, 0, false, false, "", "Pairing expired");
        check(failure.errorLine(""), "Pairing expired");
        failure.observe("", -1, 0, false, false, "", "");
        check(failure.errorLine(""), "Pairing expired");
        check(failure.errorLine("Checking the answer"), "Checking the answer");
        check(failure.errorLine("Checking the answer", "Retry failed"), "Checking the answer");
        check(failure.errorLine("", "Automatic retry failed"), "Pairing expired");

        failure.observe("738414", 2, 1500, false, false, "", "Pairing expired");
        check(failure.errorLine(""), "Pairing expired");

        failure.clear();
        failure.observe("738414", 20, 100, false, false,
                "Code did not match", "Pairing expired");
        check(failure.errorLine(""), "Code did not match");
        check(failure.errorLine("Answer pending"), "Answer pending");
        check(failure.errorLine("", "Automatic retry failed"), "Code did not match");
        failure.clear();
        check(failure.errorLine("", "Manual retry failed"), "Manual retry failed");

        failure.responseLost(true, "738414");
        failure.observe("738414", 10, 0, true, false,
                "Allow response was lost", "Pairing expired");
        check(failure.errorLine(""), "Allow response was lost");
        failure.observe("738414", 0, 0, false, false, "", "Pairing expired");
        check(failure.errorLine(""), "Allow response was lost");
        failure.observe("738414", -1, 0, false, true, "", "");
        check(failure.errorLine(""), "");

        failure.responseLost(false, "738414");
        failure.observe("738414", 10, 0, true, false,
                "Deny response was lost", "Pairing expired");
        check(failure.errorLine(""), "Deny response was lost");
        failure.observe("738414", -1, 0, false, false, "", "");
        check(failure.errorLine(""), "");

        failure.responseLost(true, "738414");
        failure.observe("111222", 50, 0, true, false, "", "Pairing expired");
        check(failure.errorLine(""), "");

        failure.responseLost(false, "738414");
        failure.observe("738414", 10, 0, true, false,
                "Deny response was lost", "Pairing expired");
        failure.clear(); // Manual retry or a new request clears retained state.
        check(failure.errorLine(""), "");

        check(PairingPrompt.oldRequest("That request is no longer waiting."));
        check(PairingPrompt.lapsed(1, 0));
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

    private static void aLostReplyThatExpiresUnseenIsStillReported() {
        PairingFailure failure = new PairingFailure();
        failure.responseLost(true, "123456");
        failure.observe("", 0, 2_000L, false, false, "Could not confirm.", "Request timed out.");
        check(failure.errorLine(""), "Request timed out.");
    }
}
