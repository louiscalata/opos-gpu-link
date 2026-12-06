package os.opos.launcher;

import android.view.View;
import android.widget.Button;
import java.util.ArrayList;
import java.util.List;

/** Keeps on-phone Retry available while an independent computer lane has lost its cable. */
final class RetryControls {
    private RetryControls() {}

    static boolean laneEnabled(String pane, Boolean cableConnected, boolean laneReady,
                               boolean reachable, boolean acting, boolean quitting) {
        return reachable && !acting && !quitting && laneReady
                && (!PaneKeys.pc(pane) || !Boolean.FALSE.equals(cableConnected));
    }

    static boolean transportEnabled(String pane, ComputerLinkState link, boolean laneReady,
                                    boolean reachable, boolean acting, boolean quitting) {
        return laneEnabled(pane, link.retryAllowed(), laneReady, reachable, acting, quitting);
    }

    static boolean allowsSubmission(String pane, String id, boolean automatic, ComputerLinkState link) {
        return !automatic || !link.wifiInterrupted(pane, id);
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
