package os.opos.launcher;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PostureContinuityTest {
    public static void main(String[] args) {
        Map<String, String> lanes = new LinkedHashMap<>();
        lanes.put("phone", "answering");
        lanes.put("gpu", "paused");
        Map<String, String> answers = new LinkedHashMap<>();
        answers.put("phone", "partial response");
        answers.put("gpu", "paused response");
        PageScrollAnchor.Position anchor = new PageScrollAnchor.Position("phone", 37, 20, 100);
        PostureContinuity state = new PostureContinuity("question", lanes, answers,
                "phone", "draft", anchor);
        lanes.put("phone", "done");
        answers.clear();
        eq("question", state.question);
        eq("answering", state.laneStates.get("phone"));
        eq("partial response", state.answerText.get("phone"));
        eq("phone", state.selectedLane);
        eq("draft", state.composerDraft);
        check(state.scrollAnchor == anchor);
        Map<String, String> replayedStates = new LinkedHashMap<>();
        Map<String, String> replayedAnswers = new LinkedHashMap<>();
        state.restoreLanes((pane, laneState, text) -> {
            replayedStates.put(pane, laneState);
            replayedAnswers.put(pane, text);
        });
        eq(Map.of("phone", "answering", "gpu", "paused"), replayedStates);
        eq(Map.of("phone", "partial response", "gpu", "paused response"), replayedAnswers);
        eq("gpu", PostureContinuity.selectLane("gpu", anchor, List.of("phone")));
        eq("phone", PostureContinuity.selectLane("", anchor, List.of("gpu")));
        eq("gpu", PostureContinuity.selectLane("", null, List.of("gpu", "phone")));
        eq("", PostureContinuity.selectLane("", null, List.of()));
        try {
            state.laneStates.put("gpu", "waiting");
            throw new AssertionError("lane state mutable");
        } catch (UnsupportedOperationException expected) { }
        PostureContinuity empty = new PostureContinuity(null, null, null, null, null, null);
        eq("", empty.question);
        eq(0, empty.laneStates.size());
        eq("", empty.composerDraft);
        PostureContinuity unsent = new PostureContinuity("", null, null, "", "unsent", null);
        unsent.restoreLanes((pane, laneState, text) -> {
            throw new AssertionError("No lane should be replayed for an unsent draft");
        });
        eq("unsent", unsent.composerDraft);
        System.out.println("PostureContinuityTest: OK");
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(expected + " != " + actual);
    }
}
