package os.opos.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Header and Send/Stop read only the lanes shown as cards (Flip 6 stuck "Streaming…"). */
public final class ShownLanesTest {
    private static final List<String> LISTED =
            Arrays.asList("phone", "gpu", "m1", "m2", "m3", "m4", "g1");

    public static void main(String[] args) {
        shownKeepsCardOrderAndDropsUnlisted();
        hiddenAnsweringLaneDoesNotHoldStreamingOrStop();
        hiddenQueuedOrPausedLaneDoesNotHoldStop();
        resumedLaneEndsAsDone();
        hiddenLaneThatNeverStartedIsIgnored();
        shownLaneThatNeverStartedIsNotFinished();
        hiddenCancelledLaneDoesNotForceStopped();
        shownCancelledLaneStillStops();
        noShownRequestedLaneGivesNone();
        visibleWorkStillCounts();
        System.out.println("ShownLanesTest: OK");
    }

    private static void shownKeepsCardOrderAndDropsUnlisted() {
        equal(Arrays.asList("gpu", "phone", "m1"), ShownLanes.of(
                Arrays.asList("gpu", "phone", "m1", "g3", "m1"), LISTED));
        equal(Collections.emptyList(), ShownLanes.of(null, LISTED));
        equal(Collections.emptyList(), ShownLanes.of(Arrays.asList("phone"), null));
    }

    /** Live run: four cards Done, an unshown phone lane (m3) still "answering". */
    private static void hiddenAnsweringLaneDoesNotHoldStreamingOrStop() {
        List<String> shown = ShownLanes.of(Arrays.asList("gpu", "g1", "phone", "m1"), LISTED);
        Map<String, String> states = states("gpu", "done", "g1", "done", "phone", "done",
                "m1", "done", "m3", "answering", "m4", "answering");
        check(!ShownLanes.streaming(shown, states), "hidden lane kept Streaming");
        check(!ShownLanes.anyBlocking(shown, blocking(states)), "hidden lane kept Stop");
        equal(AnswerOutcome.Result.FINISHED, ShownLanes.outcome(set("gpu", "g1", "phone", "m1"),
                shown, ids("gpu", "g1", "phone", "m1"), ids("gpu", "g1", "phone", "m1"), states));
        // The old rule (every listed lane) is what stuck the header.
        check(ShownLanes.streaming(LISTED, states), "all-lanes rule should stream");
    }

    private static void hiddenQueuedOrPausedLaneDoesNotHoldStop() {
        List<String> shown = Arrays.asList("phone", "gpu");
        Map<String, String> states = states("phone", "done", "gpu", "done",
                "m3", "queued", "g1", "paused");
        check(!ShownLanes.anyBlocking(shown, blocking(states)), "hidden queued/paused held Stop");
        check(!ShownLanes.streaming(shown, states), "no shown lane is answering");
    }

    /** USB drop pauses the PC lane, the link comes back, the lane resumes and ends. */
    private static void resumedLaneEndsAsDone() {
        List<String> shown = Arrays.asList("gpu", "phone");
        Set<String> requested = set("gpu", "phone");
        Map<String, String> ids = ids("gpu", "phone");
        Map<String, String> paused = states("gpu", "paused", "phone", "done");
        check(!ShownLanes.streaming(shown, paused), "paused is not streaming");
        check(ShownLanes.anyBlocking(shown, blocking(paused)), "a paused shown lane keeps Stop");
        equal(AnswerOutcome.Result.NONE, ShownLanes.outcome(requested, shown, ids, ids, paused));
        Map<String, String> resumed = states("gpu", "answering", "phone", "done");
        check(ShownLanes.streaming(shown, resumed), "resumed lane streams");
        check(ShownLanes.anyBlocking(shown, blocking(resumed)), "resumed lane keeps Stop");
        Map<String, String> ended = states("gpu", "done", "phone", "done");
        check(!ShownLanes.streaming(shown, ended), "resumed lane left Streaming on");
        check(!ShownLanes.anyBlocking(shown, blocking(ended)), "resumed lane left Stop on");
        equal(AnswerOutcome.Result.FINISHED,
                ShownLanes.outcome(requested, shown, ids, ids, ended));
    }

    /** A requested lane dropped from the cards that never got an answer ID. */
    private static void hiddenLaneThatNeverStartedIsIgnored() {
        List<String> shown = Arrays.asList("gpu", "phone");
        Map<String, String> answerIds = ids("gpu", "phone");
        Map<String, String> requestIds = ids("gpu", "phone");
        Map<String, String> states = states("gpu", "done", "phone", "done");
        equal(AnswerOutcome.Result.FINISHED, ShownLanes.outcome(set("gpu", "phone", "m4"),
                shown, answerIds, requestIds, states));
    }

    /** A shown lane with no answer is not "Done"; Send comes back because nothing is open. */
    private static void shownLaneThatNeverStartedIsNotFinished() {
        List<String> shown = Arrays.asList("gpu", "phone", "m2");
        Map<String, String> answerIds = ids("gpu", "phone");
        Map<String, String> states = states("gpu", "done", "phone", "done");
        equal(AnswerOutcome.Result.NONE, ShownLanes.outcome(set("gpu", "phone", "m2"), shown,
                answerIds, ids("gpu", "phone"), states));
        check(!ShownLanes.anyBlocking(shown, blocking(states)), "no open work keeps Stop");
        check(!ShownLanes.streaming(shown, states), "no answer streams");
    }

    /** uxaudit H1: a cancelled lane that is not shown cannot make the header say Stopped. */
    private static void hiddenCancelledLaneDoesNotForceStopped() {
        List<String> shown = Arrays.asList("phone", "m1");
        Map<String, String> all = ids("phone", "m1", "g2");
        Map<String, String> states = states("phone", "done", "m1", "done", "g2", "cancelled");
        equal(AnswerOutcome.Result.FINISHED, ShownLanes.outcome(set("phone", "m1", "g2"),
                shown, all, all, states));
    }

    private static void shownCancelledLaneStillStops() {
        List<String> shown = Arrays.asList("phone", "g2");
        Map<String, String> all = ids("phone", "g2");
        equal(AnswerOutcome.Result.STOPPED, ShownLanes.outcome(set("phone", "g2"), shown, all,
                all, states("phone", "done", "g2", "cancelled")));
        equal(AnswerOutcome.Result.FAILED, ShownLanes.outcome(set("phone", "g2"), shown, all,
                all, states("phone", "failed", "g2", "cancelled")));
    }

    private static void noShownRequestedLaneGivesNone() {
        Map<String, String> all = ids("g2");
        equal(AnswerOutcome.Result.NONE, ShownLanes.outcome(set("g2"),
                Arrays.asList("phone"), all, all, states("g2", "done")));
        equal(AnswerOutcome.Result.NONE, ShownLanes.outcome(Collections.emptySet(),
                Arrays.asList("phone"), all, all, states("phone", "done")));
        // An answer from an older question on a shown lane is not this question's outcome.
        Map<String, String> stale = new HashMap<>();
        stale.put("phone", "old");
        equal(AnswerOutcome.Result.NONE, ShownLanes.outcome(set("phone"),
                Arrays.asList("phone"), stale, ids("phone"), states("phone", "done")));
    }

    private static void visibleWorkStillCounts() {
        List<String> shown = Arrays.asList("phone", "m3");
        Map<String, String> states = states("phone", "done", "m3", "answering");
        check(ShownLanes.streaming(shown, states), "shown answering lane must stream");
        check(ShownLanes.anyBlocking(shown, blocking(states)), "shown answering lane keeps Stop");
    }

    private static Map<String, String> states(String... pairs) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put(pairs[i], pairs[i + 1]);
        return result;
    }

    private static Map<String, String> ids(String... panes) {
        Map<String, String> result = new HashMap<>();
        for (String pane : panes) result.put(pane, "id-" + pane);
        return result;
    }

    private static Map<String, Boolean> blocking(Map<String, String> states) {
        Map<String, Boolean> result = new HashMap<>();
        for (Map.Entry<String, String> entry : states.entrySet()) {
            result.put(entry.getKey(), PcPausePolicy.openState(entry.getValue()));
        }
        return result;
    }

    private static Set<String> set(String... panes) {
        return new HashSet<>(Arrays.asList(panes));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
