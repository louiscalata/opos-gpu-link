package os.opos.launcher;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class AskPayload {
    private AskPayload() {}

    static Map<String, String> fields(String text, int requestVersion, String epoch,
                                      NotebookMemory memory, NotebookCorrections corrections,
                                      String notebookId) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("question", text);
        if (requestVersion != 1 && requestVersion != 2) return fields;

        fields.put("request_id", UUID.randomUUID().toString().replace("-", ""));
        if (requestVersion == 2 && epoch.matches("[0-9a-f]{32}")) {
            fields.put("request_id_epoch", epoch);
        }
        if (notebookId != null) {
            String context = NotebookContext.forNotebook(memory, corrections, notebookId, text);
            if (!context.isEmpty() && !context.equals(text.trim())
                    && NotebookMemory.bytes(context) <= NotebookContext.MAX_BYTES) {
                fields.put("notebook_context", context);
            }
        }
        return fields;
    }

    static boolean matchesQuestion(String submitted, String echoed) {
        return submitted.isEmpty() || submitted.equals(echoed);
    }
}
