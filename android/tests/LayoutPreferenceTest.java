package os.opos.launcher;

import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;

public final class LayoutPreferenceTest {
    public static void main(String[] args) {
        MemoryPreferences store = new MemoryPreferences();
        LayoutPreference preference = new LayoutPreference(store);
        eq(LayoutChoice.FRONT_PAGE, preference.get());
        preference.set(LayoutChoice.BUS);
        eq(LayoutChoice.BUS, preference.get());
        preference.set(LayoutChoice.FRONT_PAGE);
        eq(LayoutChoice.FRONT_PAGE, preference.get());
        store.values.put(LayoutPreference.KEY, "unknown");
        eq(LayoutChoice.FRONT_PAGE, preference.get());
        System.out.println("LayoutPreferenceTest: OK");
    }

    private static final class MemoryPreferences implements SharedPreferences {
        final Map<String, String> values = new HashMap<>();

        public String getString(String key, String fallback) {
            return values.containsKey(key) ? values.get(key) : fallback;
        }

        public Editor edit() {
            return new Editor() {
                private String key;
                private String value;

                public Editor putString(String nextKey, String nextValue) {
                    key = nextKey; value = nextValue; return this;
                }

                public void apply() { values.put(key, value); }
            };
        }
    }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
