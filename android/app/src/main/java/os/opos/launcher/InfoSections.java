package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Display-ready grouping for the Info page; values come from the existing Info state. */
final class InfoSections {
    static final int MODELS_SECTION = 1;

    static final class Row {
        final String label;
        final String value;
        final boolean mono;
        final boolean action;
        final boolean readerSwitch;
        final UiSettings.ReaderFont readerFont;
        final boolean checked;

        Row(String label, String value, boolean mono, boolean action) {
            this(label, value, mono, action, false, null, false);
        }

        private Row(String label, String value, boolean mono, boolean action,
                    boolean readerSwitch, UiSettings.ReaderFont readerFont, boolean checked) {
            this.label = clean(label);
            this.value = clean(value);
            this.mono = mono;
            this.action = action;
            this.readerSwitch = readerSwitch;
            this.readerFont = readerFont;
            this.checked = checked;
        }
    }

    static final class Section {
        final String title;
        final List<Row> rows;
        final boolean credits;

        Section(String title, List<Row> rows) {
            this(title, rows, false);
        }

        Section(String title, List<Row> rows, boolean credits) {
            this.credits = credits;
            this.title = clean(title);
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        }
    }

    static final class Copy {
        final String computer, models, display, name, id, status, pairing, pairingSetup;
        final String appVersion, pairAgain, forget, textSize, theme, layout;

        Copy(String computer, String models, String display, String name, String id,
             String status, String pairing, String pairingSetup, String appVersion,
             String pairAgain, String forget, String textSize, String theme, String layout) {
            this.computer = computer; this.models = models; this.display = display;
            this.name = name; this.id = id; this.status = status; this.pairing = pairing;
            this.pairingSetup = pairingSetup; this.appVersion = appVersion;
            this.pairAgain = pairAgain; this.forget = forget; this.textSize = textSize;
            this.theme = theme;
            this.layout = layout;
        }
    }

    private InfoSections() {}

    static int themeCaption(boolean ledger, String preference) {
        return UiSettings.themeCaption(ledger ? UiSettings.THEME_DARK : preference);
    }

    static List<Section> build(String computerName, String computerId, String computerStatus,
                                String pairingStatus, String pairingControls, boolean controlsError,
                                String[] modelNames, String[] modelReadiness, String appVersion,
                                String textSize, String theme, String layoutValue, String pairAgainLabel,
                                String forgetLabel, List<Row> readerRows, Section credits) {
        return build(computerName, computerId, computerStatus, pairingStatus, pairingControls,
                controlsError, modelNames, modelReadiness, appVersion, textSize, theme, layoutValue,
                pairAgainLabel, forgetLabel, readerRows, credits, new Copy("This MacBook", "Models", "Display",
                        "Name", "ID", "Status", "Pairing", "Pairing setup", "App version",
                        "Pair again", "Forget", "Text size", "Theme", "Layout"));
    }

    static List<Section> build(String computerName, String computerId, String computerStatus,
                                String pairingStatus, String pairingControls, boolean controlsError,
                                String[] modelNames, String[] modelReadiness, String appVersion,
                                String textSize, String theme, String layoutValue, String pairAgainLabel,
                                String forgetLabel, List<Row> readerRows, Section credits, Copy copy) {
        List<Row> computer = new ArrayList<>();
        computer.add(new Row(copy.name, computerName, false, false));
        computer.add(new Row(copy.id, computerId, true, false));
        computer.add(new Row(copy.status, computerStatus, false, false));
        computer.add(new Row(copy.pairing, pairingStatus, false, false));
        if (controlsError && !clean(pairingControls).isEmpty()) {
            computer.add(new Row(copy.pairingSetup, pairingControls, false, false));
        }
        computer.add(new Row(copy.appVersion, appVersion, false, false));
        computer.add(new Row(copy.pairAgain, pairAgainLabel, false, true));
        computer.add(new Row(copy.forget, forgetLabel, false, true));

        List<Row> models = new ArrayList<>();
        int count = Math.max(modelNames == null ? 0 : modelNames.length,
                modelReadiness == null ? 0 : modelReadiness.length);
        for (int i = 0; i < count; i++) {
            String name = modelNames != null && i < modelNames.length ? modelNames[i] : "";
            String readiness = modelReadiness != null && i < modelReadiness.length
                    ? modelReadiness[i] : "";
            models.add(new Row(name, readiness, false, false));
        }

        List<Row> display = new ArrayList<>();
        display.add(new Row(copy.textSize, textSize, false, false));
        display.add(new Row(copy.theme, theme, false, false));
        display.add(new Row(copy.layout, layoutValue, false, false));
        display.addAll(readerRows);

        List<Section> result = new ArrayList<>();
        result.add(new Section(copy.computer, computer));
        result.add(new Section(copy.models, models));
        result.add(new Section(copy.display, display));
        result.add(credits);
        return Collections.unmodifiableList(result);
    }

    static Section credits(java.util.function.IntFunction<String> text) {
        return new Section(text.apply(R.string.info_section_credits), java.util.Arrays.asList(
                creditRow(text, R.string.info_credits_app, R.string.info_credits_app_value),
                creditRow(text, R.string.info_credits_typefaces, R.string.info_credits_typefaces_value),
                creditRow(text, R.string.info_credits_ai, R.string.info_credits_ai_value),
                creditRow(text, R.string.info_credits_software, R.string.info_credits_software_value),
                creditRow(text, R.string.info_credits_licenses, R.string.info_credits_licenses_value)), true);
    }

    private static Row creditRow(java.util.function.IntFunction<String> text, int label, int value) {
        return new Row(text.apply(label), text.apply(value), false, false);
    }

    static List<Row> readerRows(UiSettings settings, String title, String description,
                                java.util.function.IntFunction<String> text) {
        List<Row> rows = new ArrayList<>();
        boolean enabled = settings.readerMode();
        rows.add(new Row(title, description, false, false, true, null, enabled));
        if (enabled) {
            for (UiSettings.ReaderFont font : UiSettings.ReaderFont.values()) {
                rows.add(new Row(text.apply(font.label), "", false, false, false, font,
                        font == settings.readerFont()));
            }
        }
        return rows;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
