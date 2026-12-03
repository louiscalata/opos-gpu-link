package os.opos.launcher;

/**
 * Persisted typography and theme choices. Offline only: a string store, typically
 * SharedPreferences. Type is fixed at H5+S5+B5; theme defaults to Dark.
 */
final class UiSettings {
    interface Store {
        String get(String key, String fallback);
        void put(String key, String value);
    }

    static final String KEY_TYPOGRAPHY = "ui_typography";
    static final String KEY_THEME = "ui_theme";
    static final String THEME_DARK = "dark";
    static final String THEME_LIGHT = "light";
    static final String THEME_SYSTEM = "system";

    enum ReaderFont {
        OPEN_DYSLEXIC(R.string.reader_font_open_dyslexic, R.id.reader_open_dyslexic),
        ATKINSON(R.string.reader_font_atkinson, R.id.reader_atkinson),
        MONO(R.string.reader_font_mono, R.id.reader_mono);

        final int label;
        final int viewId;

        ReaderFont(int label, int viewId) {
            this.label = label;
            this.viewId = viewId;
        }
    }

    static final String KEY_READER_MODE = "ui_reader_mode";
    static final String KEY_READER_FONT = "ui_reader_font";

    private final Store store;

    UiSettings(Store store) {
        this.store = store;
    }

    boolean readerMode() {
        return Boolean.parseBoolean(store.get(KEY_READER_MODE, "false"));
    }

    void setReaderMode(boolean enabled) {
        store.put(KEY_READER_MODE, Boolean.toString(enabled));
    }

    ReaderFont readerFont() {
        String stored = store.get(KEY_READER_FONT, "");
        for (ReaderFont font : ReaderFont.values()) {
            if (font.name().equals(stored)) return font;
        }
        return ReaderFont.OPEN_DYSLEXIC;
    }

    void setReaderFont(ReaderFont font) {
        store.put(KEY_READER_FONT, font.name());
    }

    TypeChoice typography() {
        return TypeChoice.defaults();
    }

    String themePreference() {
        String value = store.get(KEY_THEME, THEME_DARK);
        if (THEME_LIGHT.equals(value) || THEME_SYSTEM.equals(value)) return value;
        return THEME_DARK;
    }

    boolean setTypography(String id) {
        return TypeChoice.DEFAULT.equals(id);
    }

    boolean setTheme(String id) {
        if (!THEME_DARK.equals(id) && !THEME_LIGHT.equals(id) && !THEME_SYSTEM.equals(id)) {
            return false;
        }
        store.put(KEY_THEME, id);
        return true;
    }

    UiPalette.Theme resolvedTheme(boolean systemDark) {
        return UiPalette.resolve(themePreference(), systemDark);
    }

    UiPalette palette(boolean systemDark) {
        return new UiPalette(resolvedTheme(systemDark));
    }

    static int themeCaption(String id) {
        if (THEME_LIGHT.equals(id)) return R.string.settings_theme_light;
        if (THEME_SYSTEM.equals(id)) return R.string.settings_theme_system;
        return R.string.settings_theme_dark;
    }
}
