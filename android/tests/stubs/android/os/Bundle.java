package android.os;

import java.util.HashMap;
import java.util.Map;

public final class Bundle {
    private final Map<String, Object> extras = new HashMap<>();

    public void putInt(String key, int value) { extras.put(key, value); }
    public void putString(String key, String value) { extras.put(key, value); }
    public int getInt(String key, int fallback) { return (int) extras.getOrDefault(key, fallback); }
    public String getString(String key) { return (String) extras.get(key); }
}
