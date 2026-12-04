package os.opos.launcher;

import android.content.Context;
import java.util.List;
import java.util.Map;

import static os.opos.launcher.DeviceLayoutPolicy.LinkState.*;

public final class StopDeviceBandTest {
    private static final long READY_GRACE_MS = 3500;
    private static final long STREAMING_AT = 6000;

    private record Snapshot(String pcState, boolean mainLive, boolean ready,
                            Map<String, String> rows) {}

    private static final Snapshot IDLE = new Snapshot("ready", true, true, Map.of());
    private static final Snapshot STOPPED = new Snapshot("busy", true, false,
            Map.of("gpu", "cancelled", "phone", "cancelled"));
    private static final Snapshot SILENT = new Snapshot("busy", false, false, STOPPED.rows);

    public static void main(String[] args) {
        Projection grace = new Projection();
        grace.expect("last ready before a short answer", CONNECTED, 1000, IDLE);
        grace.expect("short answer streaming", CONNECTED, 3500,
                working(Map.of("gpu", "answering")));
        grace.expect("Stop confirmation within ready grace", CONNECTED, 3600, STOPPED);
        grace.expect("busy heartbeat cannot stack after ready grace", WAITING, 5600, STOPPED);

        checkHealthyStop("mixed rows", Map.of("gpu", "answering", "phone", "answering"));
        checkHealthyStop("computer rows", Map.of("gpu", "answering"));
        checkHealthyStop("phone rows", Map.of("phone", "answering"));

        Projection done = streaming(Map.of("gpu", "answering"));
        done.expect("last row ends", CONNECTED, 6100,
                new Snapshot("busy", true, false, Map.of("gpu", "done")));
        done.expect("refresh after Done", CONNECTED, 8100, IDLE);

        Projection lost = streaming(Map.of("gpu", "answering"));
        lost.expect("Stop confirmation", CONNECTED, 6100, STOPPED);
        lost.expect("first ordinary refresh still reports busy", CONNECTED, 6110, STOPPED);
        lost.expect("same live bit after one idle interval", WAITING, 8110, STOPPED);
        lost.expect("service expires the heartbeat", WAITING, 10110, SILENT);

        Projection stalled = streaming(Map.of("gpu", "answering"));
        stalled.expect("busy Stop confirmation before a stalled request", CONNECTED, 6100, STOPPED);
        stalled.expireWithoutRefresh(8100, STOPPED);

        Projection stalledInGrace = new Projection();
        stalledInGrace.expect("ready before Stop", CONNECTED, 1000, IDLE);
        stalledInGrace.expect("busy Stop confirmation during grace", CONNECTED, 1100, STOPPED);
        stalledInGrace.expireWithoutRefresh(4500, STOPPED);

        Projection fold = streaming(Map.of("gpu", "answering"));
        fold.expect("Stop before folding", CONNECTED, 6100, STOPPED);
        Projection cover = fold.recreate();
        cover.expect("fold during the same busy window", CONNECTED, 7000, STOPPED);
        Projection inner = cover.recreate();
        inner.expect("unfold at the original deadline", WAITING, 8100, STOPPED);
        inner.recreate().expect("another fold leaves the expired band Waiting", WAITING, 8200, STOPPED);

        Projection expired = streaming(Map.of("gpu", "answering"));
        expired.expect("Stop confirmation before link loss", CONNECTED, 6100, STOPPED);
        expired.expect("heartbeat expires within the interval", WAITING, 6600, SILENT);

        for (Snapshot noProof : List.of(new Snapshot("loading", true, false, STOPPED.rows),
                SILENT)) {
            String scenario = noProof.mainLive ? "failed Stop" : "missing confirmation";
            Projection unanswered = new Projection();
            unanswered.expect("last ready", CONNECTED, 1000, IDLE);
            unanswered.expect(scenario + " within ready grace", CONNECTED, 4499, noProof);
            unanswered.expect(scenario + " at ready grace expiry", WAITING, 4500, noProof);
            unanswered.expect(scenario + " still silent", WAITING, 6500, noProof);
        }

        Projection loading = streaming(Map.of("gpu", "answering"));
        loading.expect("Stop confirmation before a model load", CONNECTED, 6100, STOPPED);
        loading.expect("real model load interrupts the hold", WAITING, 6200,
                new Snapshot("loading", true, false, STOPPED.rows));

        Projection pulled = streaming(Map.of("gpu", "answering"));
        pulled.cable = false;
        pulled.paused = true;
        pulled.expect("pull during Stop", PAUSED, 6050, STOPPED);
        pulled.paused = false;
        pulled.expect("pull after confirmation", CABLE_OUT, 6100, STOPPED);
        pulled.cable = true;
        pulled.accepted = false;
        pulled.expect("old confirmation after replug", WAITING, 6150, STOPPED);

        Projection waiting = new Projection();
        waiting.expect("Waiting before Stop", WAITING, 900, SILENT);
        waiting.expect("busy Stop confirmation while Waiting", WAITING, 1000, STOPPED);
        waiting.expect("heartbeat drops while Waiting", WAITING, 1020, SILENT);
        waiting.expect("busy heartbeat returns while Waiting", WAITING, 1040, STOPPED);
        waiting.paused = true;
        waiting.expect("Stop while Paused", PAUSED, 1100, STOPPED);
        waiting.error = true;
        waiting.expect("Stop while Error", ERROR, 1200, STOPPED);
        System.out.println("StopDeviceBandTest: OK");
    }

    private static void checkHealthyStop(String scenario, Map<String, String> rows) {
        boolean leadWorking = rows.containsKey("gpu");
        Snapshot confirmation = leadWorking ? STOPPED : IDLE;
        Context context = new Context() {
            @Override public String getString(int id) {
                return switch (id) {
                    case R.string.device_link_connected -> "USB-C Connected";
                    case R.string.device_link_waiting -> "USB-C Waiting";
                    case R.string.device_link_paused -> "USB-C Paused";
                    case R.string.device_link_error -> "USB-C Error";
                    default -> throw new AssertionError(id);
                };
            }
        };
        UiPalette palette = new UiPalette(UiPalette.Theme.LIGHT);
        for (boolean inner : new boolean[]{false, true}) {
            Projection projection = streaming(rows);
            DeviceBandLine band = new DeviceBandLine(context, "Phone", "Computer",
                    projection.visible, palette, 1.5f, inner);
            CharSequence description = band.getContentDescription();
            projection.expect(scenario + " Stop submitted", CONNECTED, 6050,
                    working(rows));
            projection.expect(scenario + " Stop confirmation", CONNECTED, 6060, confirmation);
            band.update("Phone", "Computer", projection.visible, palette, 1.5f);
            if (description != band.getContentDescription()) {
                throw new AssertionError("Healthy Stop rewrote the accessibility description");
            }
            projection.expect(scenario + " repeated Stop", CONNECTED, 6070, confirmation);
            projection.expect(scenario + " ordinary refresh", CONNECTED, 8060, IDLE);

            Projection retry = streaming(rows);
            retry.expect(scenario + " Stop before Retry", CONNECTED, 6060, confirmation);
            retry.expect(scenario + " Retry queued", CONNECTED, 6100,
                    new Snapshot(confirmation.pcState, true, confirmation.ready,
                            Map.of("gpu", "queued")));
            retry.expect(scenario + " Retry answering", CONNECTED, 6200, working(rows));
        }
    }

    private static Snapshot working(Map<String, String> rows) {
        return rows.containsKey("gpu") ? new Snapshot("busy", true, false, rows)
                : new Snapshot("ready", true, true, rows);
    }

    private static Projection streaming(Map<String, String> rows) {
        Projection projection = new Projection();
        projection.expect("initial idle", CONNECTED, 1000, IDLE);
        projection.expect("streaming", CONNECTED, STREAMING_AT, working(rows));
        return projection;
    }

    private static final class Projection {
        private final DeviceLayoutPolicy.BusyHeartbeat bandHeartbeat;
        private long lastLive, lastReady;
        private boolean cable = true, accepted = true, paused, error;
        private DeviceLayoutPolicy.LinkState visible;
        private boolean restored;
        private long expiry = -1;

        void expireWithoutRefresh(long now, Snapshot retained) {
            if (expiry != now) {
                throw new AssertionError("expected expiry at " + now + ", got " + expiry);
            }
            expect("expiry without a network result", WAITING, now, retained);
        }

        Projection() {
            this(new DeviceLayoutPolicy.BusyHeartbeat());
        }

        private Projection(DeviceLayoutPolicy.BusyHeartbeat bandHeartbeat) {
            this.bandHeartbeat = bandHeartbeat;
        }

        Projection recreate() {
            Projection projection = new Projection(bandHeartbeat.copy());
            projection.restored = true;
            return projection;
        }

        void expect(String step, DeviceLayoutPolicy.LinkState expected, long now, Snapshot snapshot) {
            long[] heartbeat = PcHeartbeat.afterSnapshot(true, snapshot.mainLive, snapshot.ready,
                    now, lastLive, lastReady);
            lastLive = heartbeat[0];
            lastReady = heartbeat[1];
            boolean ready = snapshot.ready || PcHeartbeat.readyGrace(true, lastReady, now, READY_GRACE_MS);
            boolean streaming = ShownLanes.streaming(List.copyOf(snapshot.rows.keySet()), snapshot.rows);
            DeviceLayoutPolicy.LinkState base = DeviceLayoutPolicy.snapshotState(
                    cable, ready, paused, error, streaming).band;
            visible = bandHeartbeat.band(base, cable, accepted && snapshot.mainLive,
                    snapshot.pcState, snapshot.ready || streaming, now, 2000,
                    ready ? lastReady + READY_GRACE_MS : 0, delay -> expiry = now + delay);
            String fallback = restored ? "Checking connection" : base == CONNECTED ? "Ready"
                    : snapshot.mainLive ? "Preparing" : "Waiting";
            String status = DeviceLayoutPolicy.retainsIdleStatus(base, visible) ? "Ready" : fallback;
            String expectedStatus = expected == CONNECTED && (!restored || base == WAITING)
                    ? "Ready" : fallback;
            if (!status.equals(expectedStatus)) {
                throw new AssertionError(step + ": expected status " + expectedStatus + ", got " + status);
            }
            if (DeviceLayoutPolicy.showConnectionHelp(visible, false) != (expected != CONNECTED)) {
                throw new AssertionError(step + ": connection help did not follow the band");
            }
            if (visible != expected) {
                throw new AssertionError(step + ": expected " + expected + ", got " + visible);
            }
        }
    }
}
