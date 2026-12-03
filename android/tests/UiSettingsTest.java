package os.opos.launcher;

import java.util.LinkedHashMap;
import java.util.Map;

public final class UiSettingsTest {
    public static void main(String[] args) throws Exception {
        Memory store = new Memory();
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
        equal(TypeChoice.DEFAULT, settings.typography().id);
        equal("H5", settings.typography().headerId);
        equal("S5", settings.typography().subheaderId);
        equal("B5", settings.typography().bodyId);
        equal(TypeConfig.HEADER + "+" + TypeConfig.SUBHEADER + "+" + TypeConfig.BODY,
                TypeChoice.DEFAULT);
        equal(UiSettings.THEME_DARK, settings.themePreference());
        equal(UiPalette.Theme.DARK, settings.resolvedTheme(false));

        check(!settings.setTypography("H7+S7+B7"));
        equal(TypeChoice.DEFAULT, settings.typography().id);
        check(settings.setTypography(TypeChoice.DEFAULT));
        check(!store.values.containsKey(UiSettings.KEY_TYPOGRAPHY));
        equal("H5", settings.typography().headerId);
        equal("S5", settings.typography().subheaderId);
        equal("B5", settings.typography().bodyId);
        check(!settings.setTypography("H1+S1+B1"));
        equal(TypeChoice.DEFAULT, settings.typography().id);

        check(settings.setTheme(UiSettings.THEME_LIGHT));
        equal(UiSettings.THEME_LIGHT, settings.themePreference());
        equal(UiPalette.Theme.LIGHT, settings.resolvedTheme(true));
        check(settings.setTheme(UiSettings.THEME_SYSTEM));
        equal(UiPalette.Theme.DARK, settings.resolvedTheme(true));
        equal(UiPalette.Theme.LIGHT, settings.resolvedTheme(false));
        check(!settings.setTheme("sepia"));
        equal(UiSettings.THEME_SYSTEM, settings.themePreference());

        store.values.put(UiSettings.KEY_TYPOGRAPHY, "H7+S7+B7");
        store.values.put(UiSettings.KEY_THEME, "rainbow");
        equal(TypeChoice.DEFAULT, settings.typography().id);
        equal(TypeChoice.DEFAULT, TypeChoice.parse("H7+S7+B7").id);
        equal(UiSettings.THEME_DARK, settings.themePreference());

        equal("Newspaper type", TypeChoice.caption("H5+S5+B5"));
        equal("", TypeChoice.caption("H7+S7+B7"));
        equal(R.string.settings_theme_dark, UiSettings.themeCaption(UiSettings.THEME_DARK));
        equal(R.string.settings_theme_light, UiSettings.themeCaption(UiSettings.THEME_LIGHT));
        equal(R.string.settings_theme_system, UiSettings.themeCaption(UiSettings.THEME_SYSTEM));
        equal(R.string.settings_theme_dark, UiSettings.themeCaption("sepia"));
        equal("Dark (default)", TestStrings.string("settings_theme_dark"));
        equal("Light", TestStrings.string("settings_theme_light"));
        equal("Follow system", TestStrings.string("settings_theme_system"));
        check(TypeChoice.defaults().isDefault());
        check(TypeChoice.OPTIONS.size() == 1);
        System.out.println("UiSettingsTest: OK");
    }

    private static final class Memory implements UiSettings.Store {
        final Map<String, String> values = new LinkedHashMap<>();
        @Override public String get(String key, String fallback) {
            return values.containsKey(key) ? values.get(key) : fallback;
        }
        @Override public void put(String key, String value) { values.put(key, value); }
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
