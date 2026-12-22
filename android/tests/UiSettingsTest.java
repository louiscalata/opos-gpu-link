package os.opos.launcher;

public final class UiSettingsTest {
    public static void main(String[] args) throws Exception {
        MemoryUiSettingsStore store = new MemoryUiSettingsStore();
        UiSettings settings = new UiSettings(store);
        check(!settings.readerMode());
        equal(UiSettings.ReaderFont.OPEN_DYSLEXIC, settings.readerFont());
        settings.setReaderMode(true);
        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        UiSettings restarted = new UiSettings(store);
        check(restarted.readerMode());
        equal(UiSettings.ReaderFont.ATKINSON, restarted.readerFont());
        restarted.setReaderMode(false);
        check(!new UiSettings(store).readerMode());
        equal(UiSettings.ReaderFont.ATKINSON, new UiSettings(store).readerFont());
        store.values.put("ui_reader_font", "OPEN_DYSLEXIC");
        equal(UiSettings.ReaderFont.OPEN_DYSLEXIC, restarted.readerFont());
        store.values.put("ui_reader_font", "ATKINSON");
        equal(UiSettings.ReaderFont.ATKINSON, restarted.readerFont());
        settings.setReaderFont(UiSettings.ReaderFont.MONO);
        equal("MONO", store.values.get("ui_reader_font"));
        equal(UiSettings.ReaderFont.MONO, new UiSettings(store).readerFont());
        store.values.put(UiSettings.KEY_READER_MODE, "invalid");
        store.values.put(UiSettings.KEY_READER_FONT, "invalid");
        check(!restarted.readerMode());
        equal(UiSettings.ReaderFont.OPEN_DYSLEXIC, restarted.readerFont());
        checkTypography(settings);
        equal(UiSettings.THEME_DARK, settings.themePreference());
        equal(UiPalette.Theme.DARK, settings.resolvedTheme(false));

        check(settings.setTheme(UiSettings.THEME_LIGHT));
        equal(UiSettings.THEME_LIGHT, settings.themePreference());
        equal(UiPalette.Theme.LIGHT, settings.resolvedTheme(true));
        check(settings.setTheme(UiSettings.THEME_SYSTEM));
        equal(UiPalette.Theme.DARK, settings.resolvedTheme(true));
        equal(UiPalette.Theme.LIGHT, settings.resolvedTheme(false));
        check(!settings.setTheme("sepia"));
        equal(UiSettings.THEME_SYSTEM, settings.themePreference());

        store.values.put("ui_typography", "H7+S7+B7");
        store.values.put(UiSettings.KEY_THEME, "rainbow");
        checkTypography(new UiSettings(store));
        equal(UiSettings.THEME_DARK, settings.themePreference());

        equal(R.string.settings_theme_dark, UiSettings.themeCaption(UiSettings.THEME_DARK));
        equal(R.string.settings_theme_light, UiSettings.themeCaption(UiSettings.THEME_LIGHT));
        equal(R.string.settings_theme_system, UiSettings.themeCaption(UiSettings.THEME_SYSTEM));
        equal(R.string.settings_theme_dark, UiSettings.themeCaption("sepia"));
        equal("Dark (default)", TestStrings.string("settings_theme_dark"));
        equal("Light", TestStrings.string("settings_theme_light"));
        equal("Follow system", TestStrings.string("settings_theme_system"));
        System.out.println("UiSettingsTest: OK");
    }

    private static void checkTypography(UiSettings settings) {
        TypeChoice choice = settings.typography();
        equal("H5", choice.header().id);
        equal("S5", choice.subheader().id);
        equal("B5", choice.body().id);
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
