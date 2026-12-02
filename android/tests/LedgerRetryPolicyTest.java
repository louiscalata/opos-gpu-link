package os.opos.launcher;

final class LedgerRetryPolicyTest {
    public static void main(String[] args) {
        LaneHealth health = new LaneHealth();
        LaneHealth.Verdict stopped = health.observe("phone", "a", "cancelled", "", 0, "Q", true, 0);
        LaneHealth.Verdict error = health.observe("phone", "b", "failed", "", 0, "Q", true, 0);
        LaneHealth.Verdict garbled = health.observe("phone", "c", "done", "garbled", 5, "Q", true, 0);
        LaneHealth.Verdict working = health.observe("phone", "d", "answering", "", 5, "Q", true, 0);
        LaneHealth.Verdict stuck = health.observe("phone", "d", "answering", "", 5, "Q", true,
                LaneHealth.STALL_ANSWERING_MS);
        LaneHealth.Verdict done = health.observe("phone", "d", "done", "", 5, "Q", true, 30_000);

        DeviceProfile.Kind outer = DeviceProfile.identify(555, 925, 2.25f,
                DeviceProfile.Posture.CLOSED, "").kind;
        for (LaneHealth.Verdict retry : new LaneHealth.Verdict[]{stopped, error, garbled, stuck}) {
            check(LedgerRetryPolicy.show(outer, false, false, true, retry.retryVisible),
                    "Fold outer offers " + retry.status);
            check(LedgerRetryPolicy.show(DeviceProfile.Kind.FLIP6_COVER, true, false, true,
                    retry.retryVisible), "Flip cover offers " + retry.status);
        }
        check(!LedgerRetryPolicy.show(outer, false, false, true, working.retryVisible),
                "Working lane has no Retry");
        check(!LedgerRetryPolicy.show(outer, false, false, true, done.retryVisible),
                "Completed lane has no Retry");
        check(!LedgerRetryPolicy.show(DeviceProfile.Kind.FLIP6_INNER, false, true, true, true),
                "Flip inner keeps Retry on the visible card");
        check(!LedgerRetryPolicy.show(DeviceProfile.Kind.FOLD8_INNER, false, false, true, true),
                "Fold inner can open the card from the row");
        check(LedgerRetryPolicy.show(DeviceProfile.Kind.FOLD8_INNER, false, false, false, true),
                "Fold inner provides Retry when the row cannot open a card");
        check(LedgerRetryPolicy.show(DeviceProfile.Kind.GENERIC, true, false, true, true),
                "Generic cover mode also hides cards");

        float density = 2.25f;
        float gap = 8 * density;
        float contentWidth = 500 * density;
        int minimumWidth = LedgerRetryPolicy.width(contentWidth, 15 * density, gap, density);
        check(minimumWidth >= 48 * density, "Minimum target width");
        int stoppedWidth = LedgerRetryPolicy.width(contentWidth, 42 * density * 1.5f, gap, density);
        check(stoppedWidth >= (42 * 1.5f + 16) * density, "Stopped label fits at 1.5x");
        check(LedgerRetryPolicy.textOffset(stoppedWidth, gap) == stoppedWidth + gap,
                "Row text starts after Retry and a gap");
        int longLabelWidth = LedgerRetryPolicy.width(contentWidth, 190 * density * 1.5f, gap, density);
        check(longLabelWidth < contentWidth / 2, "Long labels leave room for row text");
        check(LedgerRetryPolicy.textOffset(0, gap) == 0, "Other rows keep their text origin");
        System.out.println("LedgerRetryPolicyTest: OK");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
