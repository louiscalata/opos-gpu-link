package os.opos.launcher;

import android.view.View;
import android.widget.Button;
import java.util.ArrayList;
import java.util.List;

/** Keeps on-phone Retry available while an independent computer lane has lost its cable. */
final class RetryControls {
    enum SnapshotDecision { RECHECK, STALE, ALL_TARGETS, PHONE_ONLY }

    private RetryControls() {}

    static SnapshotDecision snapshotDecision(CableSnapshotState cable, long generation,
                                             boolean canRecheck, Boolean cableConnected,
                                             boolean heartbeatLive) {
        if (!cable.accepts(generation)) {
            return canRecheck ? SnapshotDecision.RECHECK : SnapshotDecision.STALE;
        }
        // A current-generation snapshot satisfies the replug check.
        boolean computerConnected = LaneSelection.computerConnected(cableConnected, false, heartbeatLive);
        return computerConnected ? SnapshotDecision.ALL_TARGETS : SnapshotDecision.PHONE_ONLY;
    }

    static boolean laneEnabled(String pane, Boolean cableConnected, boolean laneReady,
                               boolean reachable, boolean acting, boolean quitting) {
        return reachable && !acting && !quitting && laneReady
                && (!PaneKeys.pc(pane) || !Boolean.FALSE.equals(cableConnected));
    }

    static void mirrorLaneRetry(Button inspector, Button lane, boolean offline) {
        boolean visible = lane != null && lane.getVisibility() == View.VISIBLE;
        inspector.setVisibility(visible ? View.VISIBLE : View.GONE);
        inspector.setEnabled(visible && !offline && lane.isEnabled());
        if (visible) {
            inspector.setText(lane.getText());
            inspector.setContentDescription(lane.getContentDescription());
        }
    }

    /** The page-level Retry acts on the lanes that can be retried and are turned on. */
    static List<String> pageRetryLanes(List<String> selected, List<String> retryable) {
        List<String> lanes = new ArrayList<>(retryable);
        lanes.retainAll(selected);
        return lanes;
    }

    /** Names Retry only while the page-level Retry acts on a lane with no answer ID. */
    static int missingAnswerMessage(List<String> selected, List<String> missing) {
        return pageRetryLanes(selected, missing).isEmpty()
                ? R.string.answer_id_missing_no_retry : R.string.answer_id_missing;
    }
}
