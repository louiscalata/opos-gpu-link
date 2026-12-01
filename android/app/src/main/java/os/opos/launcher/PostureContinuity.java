package os.opos.launcher;

import java.util.Collections;
import java.util.LinkedHashMap;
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

    private static String value(String value) { return value == null ? "" : value; }

    private static Map<String, String> immutable(Map<String, String> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source == null
                ? Collections.emptyMap() : source));
    }
}
