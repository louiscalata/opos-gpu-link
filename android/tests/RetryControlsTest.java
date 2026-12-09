package os.opos.launcher;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RetryControlsTest {
    public static void main(String[] args) {
        check(RetryControls.laneEnabled("phone", false, true, true, false, false));
        check(RetryControls.laneEnabled("m1", false, true, true, false, false));
        check(!RetryControls.laneEnabled("gpu", false, true, true, false, false));
        check(!RetryControls.laneEnabled("gpu", false, false, true, false, false));
        check(RetryControls.laneEnabled("gpu", true, true, true, false, false));
        check(!RetryControls.laneEnabled("phone", false, true, false, false, false));
        check(!RetryControls.laneEnabled("phone", false, true, true, true, false));
        check(!RetryControls.laneEnabled("phone", false, true, true, false, true));
        android.widget.Button inspector = new android.widget.Button(new android.content.Context());
        android.widget.Button lane = new android.widget.Button(inspector.getContext());
        lane.setText("Retry");
        lane.setContentDescription("Retry Bolt");
        RetryControls.mirrorLaneRetry(inspector, lane, false);
        check(inspector.isEnabled() && "Retry Bolt".contentEquals(inspector.getContentDescription()));
        RetryControls.mirrorLaneRetry(inspector, lane, true);
        check(!inspector.isEnabled());
        lane.setVisibility(android.view.View.GONE);
        RetryControls.mirrorLaneRetry(inspector, lane, false);
        check(inspector.getVisibility() == android.view.View.GONE);
        Map<String, Boolean> saved = new HashMap<>();
        LaneSelection selection = new LaneSelection(new LaneSelection.Store() {
            public boolean contains(String key) { return saved.containsKey(key); }
            public boolean get(String key, boolean fallback) { return saved.getOrDefault(key, fallback); }
            public void put(String key, boolean value) { saved.put(key, value); }
        });
        List<String> panes = Arrays.asList("phone", "gpu");
        Map<String, Boolean> ready = new HashMap<>();
        ready.put("phone", true);
        ready.put("gpu", true);
        // The computer's answer ID never appeared; its card has no Retry of its own.
        List<String> missing = Arrays.asList("gpu");
        List<String> on = selection.selected(panes, ready);
        check(RetryControls.pageRetryLanes(on, missing).equals(missing));
        check(RetryControls.missingAnswerMessage(on, missing) == R.string.answer_id_missing);
        // Turning that lane off hides the page-level Retry, so the page and the card
        // stop naming it from the same snapshot.
        check(selection.set(panes, ready, "gpu", false));
        on = selection.selected(panes, ready);
        check(RetryControls.pageRetryLanes(on, missing).isEmpty());
        check(RetryControls.missingAnswerMessage(on, missing)
                == R.string.answer_id_missing_no_retry);
        check(RetryControls.missingAnswerMessage(on, Arrays.asList("gpu", "phone"))
                == R.string.answer_id_missing);
        check(selection.set(panes, ready, "gpu", true));
        check(RetryControls.missingAnswerMessage(selection.selected(panes, ready), missing)
                == R.string.answer_id_missing);
        snapshotAcrossReplug();
        System.out.println("RetryControlsTest: OK");
    }

    private static void snapshotAcrossReplug() {
        CableSnapshotState cable = new CableSnapshotState();
        cable.observe(true);
        long beforeReplug = cable.generation();
        cable.observe(false);
        cable.observe(true);
        for (boolean live : new boolean[]{false, true}) {
            expectDecision(RetryControls.SnapshotDecision.RECHECK,
                    RetryControls.snapshotDecision(cable, beforeReplug, true, true, live));
            expectDecision(RetryControls.SnapshotDecision.STALE,
                    RetryControls.snapshotDecision(cable, beforeReplug, false, true, live));
        }
        expectDecision(RetryControls.SnapshotDecision.ALL_TARGETS,
                RetryControls.snapshotDecision(cable, cable.generation(), false, true, true));
        expectDecision(RetryControls.SnapshotDecision.PHONE_ONLY,
                RetryControls.snapshotDecision(cable, cable.generation(), false, true, false));
        cable.observe(false);
        expectDecision(RetryControls.SnapshotDecision.PHONE_ONLY,
                RetryControls.snapshotDecision(cable, cable.generation(), false, false, true));
    }

    private static void expectDecision(RetryControls.SnapshotDecision expected,
                                       RetryControls.SnapshotDecision actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + " but got " + actual);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("retry control state");
    }
}
