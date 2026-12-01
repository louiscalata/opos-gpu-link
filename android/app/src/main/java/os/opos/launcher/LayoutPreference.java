package os.opos.launcher;

import android.content.SharedPreferences;

final class LayoutPreference {
    static final String KEY = "display_layout";

    private final SharedPreferences preferences;

    LayoutPreference(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    LayoutChoice get() {
        return LayoutChoice.parse(preferences.getString(KEY, LayoutChoice.FRONT_PAGE.id));
    }

    void set(LayoutChoice choice) {
        LayoutChoice safe = choice == null ? LayoutChoice.FRONT_PAGE : choice;
        preferences.edit().putString(KEY, safe.id).apply();
    }
}
