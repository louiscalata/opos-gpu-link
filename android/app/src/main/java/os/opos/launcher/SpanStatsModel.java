package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/** Immutable projection of the heat, USB link and answer lanes. */
record SpanStatsModel(int heatStatus, DeviceLayoutPolicy.LinkState linkState, List<Lane> lanes) {
    record Lane(String name, String state, int words) {
        boolean working() {
            return WorkingIndicator.working(state);
        }

        String workingLine() {
            return working() ? WorkingIndicator.line(state) + WorkingIndicator.count(words) : "";
        }
    }

    SpanStatsModel {
        lanes = java.util.Collections.unmodifiableList(new ArrayList<>(lanes));
    }
}
