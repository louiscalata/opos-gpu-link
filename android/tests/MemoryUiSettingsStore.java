package os.opos.launcher;

import java.util.HashMap;
import java.util.Map;

final class MemoryUiSettingsStore implements UiSettings.Store {
    final Map<String, String> values = new HashMap<>();

    @Override public String get(String key, String fallback) {
        return values.getOrDefault(key, fallback);
    }

    @Override public void put(String key, String value) {
        values.put(key, value);
    }
}
