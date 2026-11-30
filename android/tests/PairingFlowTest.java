package os.opos.launcher;

/** Exercises the phone's observed pairing lifecycle around Allow and Deny outcomes. */
public final class PairingFlowTest {
    public static void main(String[] args) {
        PairingFailure flow = new PairingFailure();
        flow.observe("738414", 30, 0, true, false, "", "Pairing expired");
        flow.responseLost(true, "738414");
        flow.observe("738414", 20, 0, true, false, "", "Pairing expired");
        check("", flow.errorLine(""));
        flow.observe("", -1, 0, false, false, "", "Pairing expired");
        check("", flow.errorLine(""));
        flow.observe("", -1, 0, false, true, "", "Pairing expired");
        check("", flow.errorLine(""));

        flow.observe("111222", 30, 0, true, true, "", "Pairing expired");
        flow.responseLost(false, "111222");
        flow.observe("111222", 10, 0, true, true, "", "Pairing expired");
        check("", flow.errorLine(""));
        flow.observe("", -1, 0, false, true, "", "Pairing expired");
        check("", flow.errorLine(""));
        flow.observe("", -1, 0, false, false, "", "Pairing expired");
        check("", flow.errorLine(""));

        flow.observe("333444", 1, 0, true, false, "", "Pairing expired");
        flow.observe("333444", 1, 1_500, false, false, "", "Pairing expired");
        check("Pairing expired", flow.errorLine(""));
        flow.observe("555666", 30, 0, true, false, "", "Pairing expired");
        check("", flow.errorLine(""));

        flow.observe("777888", 30, 0, true, false, "Code mismatch", "Pairing expired");
        check("Code mismatch", flow.errorLine(""));
        check("Answer pending", flow.errorLine("Answer pending"));
        check("Code mismatch", flow.errorLine("", "Automatic retry failed"));
        flow.observe("777888", 20, 0, true, false, "", "");
        check("Code mismatch", flow.errorLine("", "Manual retry failed"));
        flow.observe("", -1, 0, false, false, "", "");
        check("Code mismatch", flow.errorLine(""));
        flow.clear();
        check("Manual retry failed", flow.errorLine("", "Manual retry failed"));
        System.out.println("PairingFlowTest: OK");
    }

    private static void check(String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected \"" + expected + "\" but got \"" + actual + "\"");
        }
    }
}
