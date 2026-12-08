package os.opos.launcher;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Tracks outstanding answers on the turn-memory worker. */
final class TurnCompletions {
    record Answer(String id, String question, TurnStore.Lane lane) {}

    private record Key(String pane, String id) {}
    private record Binding(long askedAtMs, String question) {}

    private static final int MAX_BINDINGS = TurnStore.MAX_TURNS * PaneKeys.knownPanes().size();
    private final Map<Key, Binding> bindings = new LinkedHashMap<>();

    void bind(long askedAtMs, String question, Map<String, String> ids) {
        for (Map.Entry<String, String> entry : ids.entrySet()) {
            bindings.putIfAbsent(new Key(entry.getKey(), entry.getValue()), new Binding(askedAtMs, question));
            if (bindings.size() > MAX_BINDINGS) bindings.remove(bindings.keySet().iterator().next());
        }
    }

    void record(TurnMemory memory, Map<String, Answer> answers) throws IOException {
        for (Map.Entry<String, Answer> entry : answers.entrySet()) {
            String pane = entry.getKey();
            Answer answer = entry.getValue();
            Key key = new Key(pane, answer.id());
            Binding binding = bindings.get(key);
            if (binding == null || !binding.question().equals(answer.question()) || answer.lane() == null) continue;
            memory.completed(binding.askedAtMs(), Collections.singletonMap(pane, answer.lane()));
            bindings.remove(key);
        }
    }

    void clear() {
        bindings.clear();
    }
}
