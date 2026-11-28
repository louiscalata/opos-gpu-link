package os.opos.launcher;

import java.util.LinkedHashMap;
import java.util.Map;

/** The Settings request is bound to the fingerprint displayed at confirmation time. */
final class ForgetAction {
    private ForgetAction() {}

    static boolean canConfirm(String shownLabel, String shownPcId,
                              String currentLabel, String currentPcId) {
        return PcFingerprint.same(shownLabel, shownPcId, currentLabel, currentPcId);
    }

    /**
     * Forget is bound to the pc id shown at confirmation; {@code expect} is mandatory, so a
     * missing id gives null and nothing is sent. {@code proof} is added when the app has one.
     */
    static Map<String, String> body(String shownPcId, String proof) {
        String id = PcFingerprint.normalized(shownPcId);
        if (id.isEmpty()) return null;
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("action", "forget");
        fields.put("expect", id);
        if (proof != null && !proof.isEmpty()) fields.put("proof", proof);
        return fields;
    }
}
