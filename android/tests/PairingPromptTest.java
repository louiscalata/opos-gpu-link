package os.opos.launcher;

public final class PairingPromptTest {
    public static void main(String[] args) {
        equal("738 414", PairingPrompt.formatCode("738414"));
        equal("738 414", PairingPrompt.formatCode("738 414"));
        equal("000 000", PairingPrompt.formatCode("000000"));
        equal("", PairingPrompt.formatCode(null));
        equal("", PairingPrompt.formatCode(""));
        equal("12", PairingPrompt.formatCode("12"));
        equal("abcdef", PairingPrompt.formatCode("abcdef"));
        check(PairingPrompt.validCode("738414"));
        check(PairingPrompt.validCode("738 414"));
        check(!PairingPrompt.validCode("73841"));
        check(!PairingPrompt.validCode(null));
        check(PairingPrompt.oldRequest("That request is no longer waiting."));
        check(!PairingPrompt.oldRequest("GPU Link is off."));
        check(!PairingPrompt.oldRequest(null));
        // The SEC-01 refusal and the rotated-challenge reply are not an expired request.
        check(!PairingPrompt.oldRequest(AppControl.REFUSAL));
        check(!PairingPrompt.oldRequest("Allow or forget a computer in the OPOS app."));
        check(!PairingPrompt.oldRequest(AppControl.STALE));
        equal(R.string.pairing_reopen_no_change,
                PairingPrompt.actionRefusalResource("reopen", "pairing_reopen_no_change"));
        equal(0, PairingPrompt.actionRefusalResource("forget", "pairing_reopen_no_change"));
        equal(0, PairingPrompt.actionRefusalResource("reopen", ""));
        equal(0, PairingPrompt.actionRefusalResource("reopen", "unknown_error"));
        check(PairingPrompt.newRequest(false, "738 414", "738 414", 60, 59));
        check(PairingPrompt.newRequest(true, "738 414", "111 222", 60, 59));
        check(PairingPrompt.newRequest(true, "738 414", "738 414", 20, 60));
        check(!PairingPrompt.newRequest(true, "738 414", "738 414", 60, 59));
        equal("7 3 8, 4 1 4", PairingPrompt.spokenCode("738 414"));
        equal("", PairingPrompt.spokenCode("null"));

        equal(-1, PairingPrompt.reportedSeconds(false, 60));
        equal(-1, PairingPrompt.reportedSeconds(false, 0));
        equal(0, PairingPrompt.reportedSeconds(true, -3));
        equal(60, PairingPrompt.reportedSeconds(true, 90));
        equal(45, PairingPrompt.reportedSeconds(true, 45));
        check(!PairingPrompt.hasCountdown(-1));
        check(PairingPrompt.hasCountdown(0));
        check(PairingPrompt.expired(0));
        check(!PairingPrompt.expired(-1));
        check(!PairingPrompt.expired(1));
        check(PairingPrompt.lapsed(1, 0));
        check(!PairingPrompt.lapsed(2, 0));
        check(PairingPrompt.lapsed(0, 0));
        check(!PairingPrompt.lapsed(3, 0));
        check(!PairingPrompt.lapsed(3, 1000));
        check(PairingPrompt.lapsed(2, 1000));
        check(PairingPrompt.lapsed(30, 60_000));
        check(!PairingPrompt.lapsed(30, 1000));
        check(!PairingPrompt.lapsed(-1, 60_000));
        int lastReportedSeconds = 2;
        long observedAtMs = 1000;
        long nowMs = 2500;
        check(PairingPrompt.lapsed(lastReportedSeconds, nowMs - observedAtMs));
        check(PairingPrompt.lapsed(0, 0));
        boolean replacedExpiredRequest = PairingPrompt.newRequest(true, "738 414", "111 222", 0, 60);
        check(replacedExpiredRequest);
        check(!PairingPrompt.timedOut(60, 0, 500, replacedExpiredRequest));
        check(PairingPrompt.timedOut(1, 2, 1000, false));
        check(PairingPrompt.timedOut(0, -1, 0, true));

        equal("45 s left", PairingPrompt.countdownText(45, "%d s left", "Expired"));
        equal("1 s left", PairingPrompt.countdownText(1, "%d s left", "Expired"));
        equal("Expired", PairingPrompt.countdownText(0, "%d s left", "Expired"));
        equal("", PairingPrompt.countdownText(-1, "%d s left", "Expired"));

        equal(-1, PairingPrompt.secondsFromField(false, false, 60));
        equal(-1, PairingPrompt.secondsFromField(true, true, 60));
        equal(-1, PairingPrompt.secondsFromField(true, false, null));
        equal(-1, PairingPrompt.secondsFromField(true, false, "soon"));
        equal(45, PairingPrompt.secondsFromField(true, false, 45));
        equal(45, PairingPrompt.secondsFromField(true, false, Integer.valueOf(45)));
        equal(12, PairingPrompt.secondsFromField(true, false, "12"));
        equal(0, PairingPrompt.secondsFromField(true, false, -3));

        equal("738 414 · 45 s left",
                PairingPrompt.headsUpLine("738 414", 45, "%d s left", "Expired"));
        equal("738 414 · Expired",
                PairingPrompt.headsUpLine("738 414", 0, "%d s left", "Expired"));
        equal("738 414", PairingPrompt.headsUpLine("738 414", -1, "%d s left", "Expired"));
        equal("45 s left", PairingPrompt.headsUpLine("", 45, "%d s left", "Expired"));

        check(PairingPrompt.codeSizeSp(false) > PairingPrompt.codeSizeSp(true));
        check(PairingPrompt.codeSizeSp(false) >= 48);
        check(PairingPrompt.allowMinHeightDp(false) > PairingPrompt.denyMinHeightDp(false));
        // Side by side on the cover, so the two buttons share one height.
        check(PairingPrompt.allowMinHeightDp(true) == PairingPrompt.denyMinHeightDp(true));
        check(PairingPrompt.allowMinHeightDp(true) >= 48);
        check(PairingPrompt.denyMinHeightDp(true) >= 48);
        check(PairingPrompt.paddingDp(false) > PairingPrompt.paddingDp(true));

        check(PairingPrompt.showModal(true));
        check(!PairingPrompt.showModal(false));
        check(PairingPrompt.showClosedBanner(false, true));
        check(!PairingPrompt.showClosedBanner(true, true));
        check(!PairingPrompt.showClosedBanner(false, false));

        // Cover code at 36sp should fit "738 414" on the Flip cover (~374 dp).
        // 7 glyphs * 0.7 em is a conservative width for tabular figures.
        double coverCodeDp = 7 * 0.7 * PairingPrompt.codeSizeSp(true);
        check(coverCodeDp < 374);
        // Every pairing button is a 48 dp touch target, inner and cover.
        check(PairingPrompt.denyMinHeightDp(true) >= 48 && PairingPrompt.denyMinHeightDp(false) >= 48);
        check(PairingPrompt.allowMinHeightDp(true) >= 48);
        // Cover: buttons in one row and tight gaps so the disclosure clears the buttons.
        check(PairingPrompt.actionsSideBySide(true) && !PairingPrompt.actionsSideBySide(false));
        check(PairingPrompt.gapDp(true) < PairingPrompt.gapDp(false));

        System.out.println("PairingPromptTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
