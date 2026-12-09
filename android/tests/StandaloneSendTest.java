package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class StandaloneSendTest {
    private static final List<String> PANES = List.of("phone", "gpu", "m1", "m2", "g1");
    private static final Map<String, Boolean> READY = Map.of(
            "phone", true, "gpu", true, "m1", true, "m2", true, "g1", true);

    public static void main(String[] args) {
        offlineSendKeepsSelection();
        connectedSendRequiresSelectedExtra();
        noSelectedOrReadyPhone();
        disconnectedWorkDoesNotHoldStop();
        missedHeartbeatKeepsComputerRoutingAndStop();
        failedOnlyUsesPhoneWhenOffline();
        System.out.println("StandaloneSendTest: OK");
    }

    private static void offlineSendKeepsSelection() {
        Map<String, Boolean> saved = new HashMap<>(Map.of(
                "lane_on_m1", true, "lane_on_m2", false, "lane_on_g1", true));
        Map<String, Boolean> before = Map.copyOf(saved);
        LaneSelection selection = selection(saved);
        List<String> disappeared = List.of("phone", "gpu", "m1", "m2");
        boolean neverPaired = LaneSelection.computerConnected(null, false, false);
        boolean waiting = LaneSelection.computerConnected(true, false, false);
        boolean unplugged = LaneSelection.computerConnected(false, false, true);
        boolean awaitingFreshSnapshot = LaneSelection.computerConnected(true, true, true);
        for (boolean connected : new boolean[]{neverPaired, waiting, unplugged, awaitingFreshSnapshot}) {
            equal(new LaneSelection.SendPlan(List.of("phone", "m1"), null, true),
                    selection.planSend(disappeared, READY, connected, false, pane -> true));
            equal(new LaneSelection.SendPlan(List.of("phone", "m1"), null, true),
                    selection.planSend(PANES, READY, connected, false, pane -> true));
        }
        equal(before, saved);
        boolean reconnected = LaneSelection.computerConnected(true, false, true);
        equal(new LaneSelection.SendPlan(List.of("phone", "gpu", "m1", "g1"), null, true),
                selection.planSend(PANES, READY, reconnected, false, pane -> true));
    }

    private static void connectedSendRequiresSelectedExtra() {
        LaneSelection selection = selection(new HashMap<>());
        selection.rememberComputerExtras(PANES);
        Map<String, Boolean> unavailable = new HashMap<>(READY);
        unavailable.put("g1", false);
        boolean connected = LaneSelection.computerConnected(null, false, true);
        equal(new LaneSelection.SendPlan(List.of(), "g1", true),
                selection.planSend(PANES, unavailable, connected, false, pane -> true));
        equal(new LaneSelection.SendPlan(List.of(), "g1", true),
                selection.planSend(List.of("phone", "gpu"), READY, connected, false, pane -> true));
        equal(new LaneSelection.SendPlan(List.of("phone", "m1", "m2"), null, true),
                selection.planSend(PANES, unavailable, false, false, pane -> true));
    }

    private static void noSelectedOrReadyPhone() {
        LaneSelection onlyComputer = selection(Map.of("lane_on_phone", false, "lane_on_g1", true));
        equal(new LaneSelection.SendPlan(List.of(), null, false),
                onlyComputer.planSend(PANES, READY, false, false, pane -> true));
        LaneSelection phoneNotReady = selection(Map.of("lane_on_phone", true, "lane_on_g1", true));
        equal(new LaneSelection.SendPlan(List.of(), null, true),
                phoneNotReady.planSend(PANES, Map.of("gpu", true), false, false, pane -> true));
    }

    private static void disconnectedWorkDoesNotHoldStop() {
        LaneSelection selection = selection(Map.of("lane_on_g1", true));
        List<String> shown = List.of("g1");
        Map<String, Boolean> computerWorking = Map.of("gpu", true, "g1", true);
        equal(true, selection.composerStop(shown, PANES, READY, computerWorking, true));
        equal(false, selection.composerStop(shown, PANES, READY, computerWorking, false));
        equal(List.of("phone"), LaneSelection.participatingPanes(List.of("g1", "phone"), false));
        equal(true, selection.composerStop(List.of("phone"), PANES, READY,
                Map.of("phone", true, "g1", true), false));
        equal(new LaneSelection.SendPlan(List.of("phone"), null, true),
                selection.planSend(PANES, READY, false, false, pane -> !computerWorking.containsKey(pane)));
    }

    private static void missedHeartbeatKeepsComputerRoutingAndStop() {
        LaneSelection selection = selection(new HashMap<>(Map.of("lane_on_g1", true)));
        Map<String, Boolean> open = Map.of("g1", true);
        long lastLive = 1000;
        long hold = 3500;
        boolean grace = PcHeartbeat.liveOrInGrace(true, false, lastLive, lastLive + hold - 1, hold);
        boolean connected = LaneSelection.computerConnected(true, false, grace);
        equal(List.of("phone", "gpu", "g1"),
                selection.planSend(PANES, READY, connected, false, pane -> true).panes());
        equal(List.of("g1"), LaneSelection.participatingPanes(List.of("g1"), connected));
        equal(true, selection.composerStop(List.of("g1"), PANES, READY, open, connected));

        boolean expired = PcHeartbeat.liveOrInGrace(true, false, lastLive, lastLive + hold, hold);
        for (boolean absent : new boolean[]{LaneSelection.computerConnected(true, false, expired),
                LaneSelection.computerConnected(false, false, grace)}) {
            equal(List.of("phone"),
                    selection.planSend(PANES, READY, absent, false, pane -> true).panes());
            equal(List.of(), LaneSelection.participatingPanes(List.of("g1"), absent));
            equal(false, selection.composerStop(List.of("g1"), PANES, READY, open, absent));
        }
    }

    private static void failedOnlyUsesPhoneWhenOffline() {
        LaneSelection selection = selection(Map.of("lane_on_m1", true, "lane_on_g1", true));
        equal(new LaneSelection.SendPlan(List.of("m1"), null, true),
                selection.planSend(PANES, READY, false, true, pane -> !"phone".equals(pane)));
        equal(new LaneSelection.SendPlan(List.of("m1"), null, true),
                selection.planSend(PANES, READY, true, true, "m1"::equals));
    }

    private static LaneSelection selection(Map<String, Boolean> saved) {
        return new LaneSelection(new LaneSelection.Store() {
            public boolean contains(String key) { return saved.containsKey(key); }
            public boolean get(String key, boolean fallback) { return saved.getOrDefault(key, fallback); }
            public void put(String key, boolean value) { saved.put(key, value); }
        });
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
