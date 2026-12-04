package os.opos.launcher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Layout and link wording shared by the inner page and the Flip cover. */
final class DeviceLayoutPolicy {
    static final int TWO_COLUMN_MIN_WIDTH_DP = 600;

    enum Side { PHONE, COMPUTER, UNKNOWN }
    enum LinkState { CONNECTED, CABLE_OUT, PAUSED, ERROR, WAITING }

    /** One projection of the snapshot's computer link and answer state for every UI surface. */
    static final class SnapshotState {
        final LinkState band;
        final String status;
        final String lane;

        private SnapshotState(LinkState band, String status, String lane) {
            this.band = band;
            this.status = status;
            this.lane = lane;
        }
    }

    private DeviceLayoutPolicy() {}

    static String linkColor(LinkState state, UiPalette palette) {
        return state == LinkState.ERROR ? palette.error() : palette.ink();
    }

    static int columns(int widthDp, boolean cover, int laneCount) {
        return !cover && widthDp >= TWO_COLUMN_MIN_WIDTH_DP && laneCount > 1 ? 2 : 1;
    }

    /** The service's kind is authoritative for extra lanes; known pane keys are the fallback. */
    static Side side(String pane, String kind) {
        if ("phone".equals(kind)) return Side.PHONE;
        if ("pc".equals(kind)) return Side.COMPUTER;
        if (!PaneKeys.valid(pane)) return Side.UNKNOWN;
        return PaneKeys.pc(pane) ? Side.COMPUTER : Side.PHONE;
    }

    /** Show the computer and lead phone answers before the phone pool in portrait and Summary. */
    static List<String> orderedPanes(List<String> panes, Map<String, String> kinds) {
        List<String> ordered = new ArrayList<>(panes);
        ordered.sort(Comparator.comparingInt(pane -> orderRank(pane, kinds.get(pane))));
        return ordered;
    }

    private static int orderRank(String pane, String kind) {
        if ("gpu".equals(pane)) return 0;
        if ("phone".equals(pane)) return 1;
        Side side = side(pane, kind);
        if (side == Side.PHONE) return 2;
        if (side == Side.COMPUTER) return 3;
        return 4;
    }

    /** Known phone cards stay left and known computer cards stay right. */
    static Side column(Side side, int phoneCards, int computerCards) {
        if (side == Side.UNKNOWN) return phoneCards <= computerCards ? Side.PHONE : Side.COMPUTER;
        return side;
    }

    static LinkState linkState(Boolean cable, boolean connected, boolean streaming,
            boolean paused, boolean error) {
        if (Boolean.FALSE.equals(cable)) return LinkState.CABLE_OUT;
        if (error) return LinkState.ERROR;
        if (paused) return LinkState.PAUSED;
        if (Boolean.TRUE.equals(cable) && (connected || streaming)) return LinkState.CONNECTED;
        return LinkState.WAITING;
    }

    static SnapshotState snapshotState(Boolean cable, boolean connected, boolean paused,
            boolean error, boolean lanesStreaming) {
        LinkState band = error ? LinkState.ERROR : paused ? LinkState.PAUSED
                : Boolean.FALSE.equals(cable) ? LinkState.CABLE_OUT
                : Boolean.TRUE.equals(cable) && (connected || lanesStreaming)
                ? LinkState.CONNECTED : LinkState.WAITING;
        if (band == LinkState.PAUSED) {
            return new SnapshotState(band, "Paused", "Paused");
        }
        if (band == LinkState.CABLE_OUT) {
            return new SnapshotState(band, "Disconnected", "Disconnected");
        }
        if (band == LinkState.ERROR) return new SnapshotState(band, "Error", "Error");
        if (band == LinkState.CONNECTED && lanesStreaming) {
            return new SnapshotState(band, "Streaming", "Working");
        }
        return new SnapshotState(band, band == LinkState.CONNECTED ? "Connected" : "Waiting",
                band == LinkState.CONNECTED ? "Connected" : "Waiting");
    }

    static final class BusyHeartbeat {
        private long busyWithoutWorkAt = -1;
        private LinkState lastBand = LinkState.WAITING;

        BusyHeartbeat copy() {
            BusyHeartbeat copy = new BusyHeartbeat();
            copy.busyWithoutWorkAt = busyWithoutWorkAt;
            copy.lastBand = lastBand;
            return copy;
        }

        LinkState band(LinkState band, Boolean cable, boolean mainLive, String pcState,
                boolean readyOrStreaming, long now, long refreshIntervalMs,
                long readyUntil, java.util.function.LongConsumer scheduleExpiry) {
            if ((band != LinkState.WAITING && band != LinkState.CONNECTED)
                    || readyOrStreaming || !Boolean.TRUE.equals(cable) || !mainLive
                    || !"busy".equals(pcState)) {
                busyWithoutWorkAt = -1;
            } else if (band == LinkState.CONNECTED || lastBand == LinkState.CONNECTED) {
                if (busyWithoutWorkAt < 0) busyWithoutWorkAt = now;
                if (now - busyWithoutWorkAt < refreshIntervalMs) band = LinkState.CONNECTED;
            }
            if (band == LinkState.CONNECTED && busyWithoutWorkAt >= 0) {
                long deadline = Math.max(readyUntil, busyWithoutWorkAt + refreshIntervalMs);
                if (deadline > now) scheduleExpiry.accept(deadline - now);
            }
            lastBand = band;
            return band;
        }
    }

    static boolean retainsIdleStatus(LinkState base, LinkState band) {
        return base == LinkState.WAITING && band == LinkState.CONNECTED;
    }

    static boolean showConnectionHelp(LinkState band, boolean pairingPending) {
        return band != LinkState.CONNECTED && !pairingPending;
    }

    static int linkLabel(LinkState state) {
        switch (state) {
            case CONNECTED: return R.string.device_link_connected;
            case CABLE_OUT: return R.string.device_link_cable_out;
            case PAUSED: return R.string.device_link_paused;
            case ERROR: return R.string.device_link_error;
            default: return R.string.device_link_waiting;
        }
    }

    /** TalkBack sentence for the band; formats with the phone name, then the computer name. */
    static int description(LinkState state) {
        switch (state) {
            case CONNECTED: return R.string.device_band_connected;
            case CABLE_OUT: return R.string.device_band_cable_out;
            case PAUSED: return R.string.device_band_paused;
            case ERROR: return R.string.device_band_error;
            default: return R.string.device_band_waiting;
        }
    }

    static String phoneName(String configured, String model, String fallback) {
        String name = configured == null ? ""
                : configured.replaceAll("^[\\p{Z}\\s]+|[\\p{Z}\\s]+$", "");
        if (name.replaceAll("[\\p{Z}\\s]+", "").equalsIgnoreCase("GalaxyZFlip6")) {
            return "Galaxy Z Flip 6";
        }
        if (!name.isEmpty() && !"null".equalsIgnoreCase(name)) return name;
        // Samsung's SM-F741 family is the Galaxy Z Flip 6.
        if (model != null && model.trim().regionMatches(true, 0, "SM-F741", 0, 7)) {
            return "Galaxy Z Flip 6";
        }
        if (model != null && !model.trim().isEmpty()
                && !"null".equalsIgnoreCase(model.trim())) return model.trim();
        return fallback;
    }
}
