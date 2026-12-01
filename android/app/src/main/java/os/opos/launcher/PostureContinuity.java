package os.opos.launcher;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable app state that must survive a fold/unfold layout rebuild. */
final class PostureContinuity {
    final String question;
    final Map<String, String> laneStates;
    final Map<String, String> answerText;
    final String selectedLane;
    final String composerDraft;
    final PageScrollAnchor.Position scrollAnchor;

    PostureContinuity(String question, Map<String, String> laneStates,
                      Map<String, String> answerText, String selectedLane,
                      String composerDraft, PageScrollAnchor.Position scrollAnchor) {
        this.question = value(question);
        this.laneStates = immutable(laneStates);
        this.answerText = immutable(answerText);
        this.selectedLane = value(selectedLane);
        this.composerDraft = value(composerDraft);
        this.scrollAnchor = scrollAnchor;
    }

    interface LaneRestore {
        void apply(String pane, String state, String text);
    }

    void restoreLanes(LaneRestore restore) {
        laneStates.forEach((pane, state) -> restore.apply(pane, state,
                answerText.getOrDefault(pane, "")));
    }

    static String selectLane(String selected, PageScrollAnchor.Position anchor,
                             List<String> configured) {
        if (PaneKeys.valid(selected)) return selected;
        String anchored = anchor == null ? null : anchor.resolve(pane -> pane);
        if (PaneKeys.valid(anchored)) return anchored;
        return configured.isEmpty() ? "" : configured.get(0);
    }

    private static String value(String value) { return value == null ? "" : value; }

    private static Map<String, String> immutable(Map<String, String> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source == null
                ? Collections.emptyMap() : source));
    }
}
