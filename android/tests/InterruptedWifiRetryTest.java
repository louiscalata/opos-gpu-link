package os.opos.launcher;

public final class InterruptedWifiRetryTest {
    public static void main(String[] args) {
        checkRetryAfterDrop(false);
        checkRetryAfterDrop(true);
        System.out.println("InterruptedWifiRetryTest: OK");
    }

    private static void checkRetryAfterDrop(boolean reconnectWifi) {
        WirelessLinkHealth health = new WirelessLinkHealth();
        long session = health.connected();
        check(health.claimAnswer(session, "gpu", "interrupted"), "initial Wi-Fi claim");
        LaneHealth lane = new LaneHealth();
        ComputerLinkState link = new ComputerLinkState(false, false, health.snapshot());
        lane.observeCable(false, 0);
        check(lane.observe("gpu", "interrupted", "answering", null, 5,
                "Hello", "Question", true, 0, link).status == LaneHealth.Status.WORKING,
                "healthy Wi-Fi should stream");

        health.disconnected(session);
        link = new ComputerLinkState(false, false, health.snapshot());
        LaneHealth.Verdict paused = lane.observe("gpu", "interrupted", "answering", null, 5,
                "Hello", "Question", false, 1, link);
        check(paused.status == LaneHealth.Status.PAUSED && !paused.autoRetryDue, "drop pauses");
        failed(lane, link, "interrupted", false, 2);

        if (reconnectWifi) {
            long next = health.connected();
            check(health.claimAnswer(next, "gpu", "fresh"), "fresh Wi-Fi answer");
        }
        link = new ComputerLinkState(!reconnectWifi, !reconnectWifi, health.snapshot());
        lane.observeCable(!reconnectWifi, 3);
        long due = 3 + LaneHealth.FAILED_AUTO_DELAY_MS;
        LaneHealth.Verdict verdict = failed(lane, link, "interrupted", true, due);
        check(verdict.status == LaneHealth.Status.FAILED, "interrupted answer now renders as failed");
        check(verdict.retryVisible, "failure offers explicit Retry");
        check(RetryControls.transportEnabled("gpu", link, true, true, false, false),
                "recovered link enables explicit Retry");
        check(!verdict.autoRetryDue, "interrupted failure must not schedule automatic Retry");
        check(!RetryControls.allowsSubmission("gpu", "interrupted", true, link),
                "automatic Retry must be blocked at submission even if previously scheduled");
        check(RetryControls.allowsSubmission("gpu", "interrupted", false, link),
                "explicit Retry may submit");

        failed(lane, link, "fresh", true, due + 1);
        check(failed(lane, link, "fresh", true, due + 1 + LaneHealth.FAILED_AUTO_DELAY_MS).autoRetryDue,
                "transient failure on a fresh answer remains eligible for automatic Retry");
        check(RetryControls.allowsSubmission("gpu", "fresh", true, link),
                "automatic Retry may submit for a fresh answer");
    }

    private static LaneHealth.Verdict failed(LaneHealth lane, ComputerLinkState link,
                                            String id, boolean ready, long now) {
        return lane.observe("gpu", id, "failed", "stream_error", 5,
                "Hello", "Question", ready, now, link);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
