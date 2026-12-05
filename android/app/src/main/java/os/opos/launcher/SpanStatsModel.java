package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/** Immutable projection of the heat, USB link and answer lanes. */
record SpanStatsModel(int heatStatus, DeviceLayoutPolicy.LinkState linkState, List<Lane> lanes) {
    record Lane(String name, String state, int words) {}

    /**
     * The right pane shows what a lane is doing, never how long it took: a finished lane's elapsed
     * seconds (or "time unmeasured") belong to the main answer card and would go stale here.
     */
    static String laneStatus(String visibleState) {
        if (visibleState == null) return "";
        String state = visibleState.trim();
        if (state.equals("Done") || state.startsWith("Done ·")) return "Done";
        if (state.equals("Stopped") || state.startsWith("Stopped ·")) return "Stopped";
        return state;
    }

    SpanStatsModel {
        lanes = java.util.Collections.unmodifiableList(new ArrayList<>(lanes));
    }
}
