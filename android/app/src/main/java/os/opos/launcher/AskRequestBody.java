package os.opos.launcher;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

final class AskRequestBody {
    private AskRequestBody() {}

    static Map<String, Object> build(String text, FollowUpSubmission followUp, List<String> panes,
                                     int requestVersion, String epoch, Supplier<UUID> newId) {
        String id = requestVersion == 1 || requestVersion == 2
                ? newId.get().toString().replace("-", "") : "";
        return build(text, followUp, panes, requestVersion, epoch, id);
    }

    static Map<String, Object> build(String text, FollowUpSubmission followUp, List<String> panes,
                                     int requestVersion, String epoch, String requestId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", "ask");
        body.put("question", followUp == null ? text : followUp.submittedWire());
        body.put("panes", panes);
        if (requestVersion == 1 || requestVersion == 2) {
            body.put("request_id", requestId);
            if (requestVersion == 2 && epoch.matches("[0-9a-f]{32}")) {
                body.put("request_id_epoch", epoch);
            }
        }
        return body;
    }
}
