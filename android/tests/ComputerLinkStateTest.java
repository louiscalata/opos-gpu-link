package os.opos.launcher;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static os.opos.launcher.ComputerLinkState.Transport.USB;
import static os.opos.launcher.ComputerLinkState.Transport.WIFI;

public final class ComputerLinkStateTest {
    public static void main(String[] args) throws Exception {
        WirelessLinkHealth health = new WirelessLinkHealth();
        checkUsbParity(health.snapshot());
        checkIdleWifiDropWithCable();

        long first = health.connected();
        check(health.claimAnswer(first, "gpu", "answer-1"));
        ComputerLinkState wifi = new ComputerLinkState(false, false, health.snapshot());
        equal(WIFI, wifi.preferredTransport());
        check(RetryControls.transportEnabled("gpu", wifi, true, true, false, false));
        check(!RetryControls.transportEnabled("gpu", wifi, false, true, false, false));
        check(!PcPausePolicy.paused("gpu", "answering", "answer-1", wifi));
        equal("Streaming", DeviceLayoutPolicy.snapshotState(wifi.linkSignal(),
                wifi.preferredTransport() != null, false, false, true).status);
        equal(R.string.device_link_wifi_connected,
                DeviceLayoutPolicy.linkLabel(DeviceLayoutPolicy.LinkState.CONNECTED, true));
        equal(SettingsPcState.Connection.CONNECTED,
                SettingsPcState.from(false, false, false, false, "", "",
                        SettingsPcState.Connection.DISCONNECTED, true, wifi.wifiSelected()).connection);

        ComputerLinkState both = new ComputerLinkState(true, true, health.snapshot());
        equal(USB, both.preferredTransport());
        ComputerLinkState attachedWithWifiOnly = new ComputerLinkState(true, false, health.snapshot());
        equal(WIFI, attachedWithWifiOnly.preferredTransport());
        check(!ComputerLinkState.usbPreferred(true, false));
        equal(WIFI, new ComputerLinkState(null, true, health.snapshot()).preferredTransport());
        check(!PcPausePolicy.paused("gpu", "answering", "answer-1", both));
        check(!PcPausePolicy.paused("gpu", "answering", "answer-1", wifi));
        equal(null, LinkBanner.pausedTransport(wifi, true, null));

        checkUsbAnswerKeepsItsTransport(health.snapshot());

        health.disconnected(first);
        checkUsbParity(health.snapshot());
        ComputerLinkState warming = new ComputerLinkState(true, false, health.snapshot());
        equal(null, warming.preferredTransport());
        check(warming.gpuCanQueue(true, true));
        check(!warming.gpuCanQueue(true, false));
        check(warming.retryAllowed());
        equal(null, warming.pauseTransport("gpu", "usb-answer"));
        equal(WIFI, warming.pauseTransport("gpu", "answer-1"));
        ComputerLinkState dropped = new ComputerLinkState(false, false, health.snapshot());
        check(PcPausePolicy.paused("gpu", "answering", "answer-1", dropped));
        check(!PcPausePolicy.paused("gpu", "done", "answer-1", dropped));
        check(!PcPausePolicy.paused("phone", "answering", "answer-1", dropped));
        check(!RetryControls.transportEnabled("gpu", dropped, true, true, false, false));
        check(RetryControls.transportEnabled("phone", dropped, true, true, false, false));
        check(PcPausePolicy.wifiPaused("gpu", "answering", "answer-1", dropped));
        equal(WIFI, LinkBanner.pausedTransport(dropped, true,
                dropped.pauseTransport("gpu", "answer-1")));
        equal(R.string.wifi_drop_recovery, PcPausePolicy.wifiRecoveryPrompt());
        equal("The Wi-Fi link dropped. Retry, or connect the USB cable.",
                TestStrings.string("wifi_drop_recovery"));
        equal("partial text", PcPausePolicy.textToDisplay(
                "gpu", "answering", true, "partial text", ""));

        ComputerLinkState fallback = new ComputerLinkState(true, true, health.snapshot());
        equal(USB, fallback.preferredTransport());
        check(PcPausePolicy.wifiPaused("gpu", "answering", "answer-1", fallback));
        check(RetryControls.transportEnabled("gpu", fallback, true, true, false, false));

        long next = health.connected();
        health.disconnected(first);
        check(!health.claimAnswer(first, "gpu", "late"));
        check(!health.claimAnswer(next, "gpu", "answer-1"));
        ComputerLinkState reconnected = new ComputerLinkState(false, false, health.snapshot());
        check(PcPausePolicy.wifiPaused("gpu", "answering", "answer-1", reconnected));
        check(RetryControls.transportEnabled("gpu", reconnected, true, true, false, false));
        check(health.claimAnswer(next, "gpu", "answer-2"));
        check(health.claimAnswer(next, "g1", "answer-1"));
        check(!health.claimAnswer(next, "gpu", "answer-1"));
        WirelessLinkHealth.Snapshot latest = health.snapshot();
        check(latest.interrupted("gpu", "answer-1"));
        check(!latest.interrupted("g1", "answer-1"));
        check(!latest.interrupted("gpu", "answer-2"));
        ComputerLinkState afterNewClaim = new ComputerLinkState(false, false, latest);
        check(PcPausePolicy.wifiPaused("gpu", "answering", "answer-1", afterNewClaim));
        check(!PcPausePolicy.paused("gpu", "answering", "answer-2", afterNewClaim));
        System.out.println("ComputerLinkStateTest: OK");
    }

    private static void checkIdleWifiDropWithCable() {
        WirelessLinkHealth health = new WirelessLinkHealth();
        long epoch = health.connected();
        ComputerLinkState wifi = new ComputerLinkState(true, false, health.snapshot());
        equal(SettingsPcState.Connection.CONNECTED, wifi.wirelessConnection(true, false));

        health.disconnected(epoch);
        ComputerLinkState dropped = new ComputerLinkState(true, false, health.snapshot());
        equal(SettingsPcState.Connection.DISCONNECTED, dropped.wirelessConnection(true, false));

        ComputerLinkState usb = new ComputerLinkState(true, true, health.snapshot());
        equal(SettingsPcState.Connection.CONNECTED, usb.wirelessConnection(true, false));
    }

    private static void checkUsbAnswerKeepsItsTransport(WirelessLinkHealth.Snapshot wifi) {
        String id = "usb-answer";
        ComputerLinkState both = new ComputerLinkState(true, true, wifi);
        equal(USB, both.answerTransport("gpu", id));
        equal(Boolean.TRUE, both.answerSignal("gpu", id));
        check(!PcPausePolicy.paused("g1", "answering", id, both));

        ComputerLinkState unplugged = new ComputerLinkState(false, false, wifi);
        equal(WIFI, unplugged.preferredTransport());
        equal(Boolean.TRUE, unplugged.linkSignal());
        equal(USB, unplugged.answerTransport("gpu", id));
        equal(Boolean.FALSE, unplugged.answerSignal("gpu", id));
        equal(USB, unplugged.pauseTransport("gpu", id));
        check(PcPausePolicy.paused("g1", "answering", id, unplugged));
        check(!PcPausePolicy.wifiPaused("g1", "answering", id, unplugged));
        equal(USB, LinkBanner.pausedTransport(unplugged, true,
                unplugged.pauseTransport("gpu", id)));
        check(!PcPausePolicy.paused("gpu", "answering", "answer-1", unplugged));
        AnswerTimingPolicy timing = new AnswerTimingPolicy();
        timing.observe("gpu", "answering", id, both.answerSignal("gpu", id), 0);
        check(!timing.interrupted(id));
        timing.observe("gpu", "answering", id, unplugged.answerSignal("gpu", id), 10);
        check(timing.interrupted(id));
        equal(10L, timing.pauseMs(id, 20));

        LaneHealth laneHealth = new LaneHealth();
        laneHealth.observeCable(false, 0);
        equal(LaneHealth.Status.PAUSED, laneHealth.observe("gpu", id, "answering",
                null, 0, "", "Question", true, 0, unplugged).status);
    }

    private static void checkUsbParity(WirelessLinkHealth.Snapshot absent) {
        for (Boolean cable : Arrays.asList(null, false, true)) {
            for (boolean healthy : new boolean[]{false, true}) {
                ComputerLinkState link = new ComputerLinkState(cable, healthy, absent);
                equal(Boolean.TRUE.equals(cable) && healthy ? USB : null,
                        link.preferredTransport());
                equal(cable, link.linkSignal());
                equal(PcPausePolicy.visiblePanes(List.of("gpu", "phone"), List.of("phone"), cable),
                        PcPausePolicy.visiblePanes(List.of("gpu", "phone"), List.of("phone"),
                                link.linkSignal()));
                for (boolean visible : new boolean[]{false, true}) {
                    equal(LinkBanner.showBanner(cable, visible) ? USB : null,
                            LinkBanner.pausedTransport(link, visible, null));
                }
                for (String pane : List.of("phone", "gpu", "g1")) {
                    for (String state : List.of("waiting", "queued", "loading", "answering",
                            "paused", "done", "failed", "cancelled", "")) {
                        equal(PcPausePolicy.paused(pane, state, cable),
                                PcPausePolicy.paused(pane, state, "usb-parity-answer", link));
                    }
                    for (int flags = 0; flags < 16; flags++) {
                        boolean ready = (flags & 1) != 0;
                        boolean reachable = (flags & 2) != 0;
                        boolean acting = (flags & 4) != 0;
                        boolean quitting = (flags & 8) != 0;
                        equal(RetryControls.laneEnabled(pane, cable, ready, reachable, acting, quitting),
                                RetryControls.transportEnabled(pane, link, ready, reachable, acting, quitting));
                    }
                }
            }
        }
    }

    private static void check(boolean condition) {
        equal(true, condition);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
