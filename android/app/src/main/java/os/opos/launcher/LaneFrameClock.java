package os.opos.launcher;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Keeps the answering phase by pane while either ledger surface is displayed. */
final class LaneFrameClock {
    private final Map<String, Run> runs = new HashMap<>();

    private static final class Run {
        String answerId;
        long sinceMs;
        long activeMs;
        boolean paused;

        Run(String answerId, boolean paused, long nowMs) {
            this.answerId = answerId;
            this.paused = paused;
            sinceMs = nowMs;
        }

        long elapsed(long nowMs) {
            return activeMs + (paused ? 0 : Math.max(0, nowMs - sinceMs));
        }
    }

    void observe(String pane, String answerId, ScoreboardLedger.State state, long nowMs) {
        if (state != ScoreboardLedger.State.WORKING && state != ScoreboardLedger.State.PAUSED) {
            runs.remove(pane);
            return;
        }
        boolean paused = state == ScoreboardLedger.State.PAUSED;
        Run run = runs.get(pane);
        if (run == null || !run.answerId.isEmpty() && !run.answerId.equals(answerId)) {
            runs.put(pane, new Run(answerId, paused, nowMs));
            return;
        }
        run.answerId = answerId;
        if (run.paused != paused) {
            run.activeMs = run.elapsed(nowMs);
            run.sinceMs = nowMs;
            run.paused = paused;
        }
    }

    void retainPanes(Set<String> panes) {
        runs.keySet().retainAll(panes);
    }

    FrameStatePolicy.Frame frame(String pane, FrameStatePolicy.State state, boolean paused,
                                 boolean reducedMotion, long nowMs) {
        Run run = runs.get(pane);
        long elapsed = run == null ? 0 : run.elapsed(nowMs);
        return FrameStatePolicy.resolve(state, reducedMotion, paused, elapsed,
                reducedMotion ? 0f : FrameStatePolicy.phaseDegrees(elapsed));
    }
}
