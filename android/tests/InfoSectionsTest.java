package os.opos.launcher;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class InfoSectionsTest {
    public static void main(String[] args) throws Exception {
        java.util.List<InfoSections.Section> sections = sections(java.util.List.of());
        equal(4, sections.size());
        equal("This MacBook", sections.get(0).title);
        equal("Models", sections.get(1).title);
        equal("Display", sections.get(2).title);
        InfoSections.Section credits = sections.get(3);
        equal("Credits", credits.title);
        equal(java.util.List.of("App", "Typefaces", "On-device AI", "Software", "Licenses"),
                credits.rows.stream().map(row -> row.label).toList());
        equal("OPOS GPU Link by Louis Calata\nApache-2.0\ngithub.com/louiscalata/opos-gpu-link",
                credits.rows.get(0).value);
        checkTypefaceCredits(credits.rows.get(1).value);
        String ai = credits.rows.get(2).value;
        check(ai.contains("Nemotron 3.5 Bolt (NVIDIA), OpenMDW-1.1. "
                + "Gemma 4 E4B base (Google), Gemma terms also apply (see source)."));
        check(ai.contains("Gemma 4 26B comparison file (Google), Apache-2.0"));
        check(credits.rows.stream().noneMatch(row -> row.action || row.readerSwitch
                || row.readerFont != null));
        try {
            credits.rows.clear();
            throw new AssertionError("credits rows must be immutable");
        } catch (UnsupportedOperationException expected) { }
        equal("ab12cd", sections.get(0).rows.get(1).value);
        check(sections.get(0).rows.get(1).mono);
        equal("1.0", sections.get(0).rows.get(4).value);
        equal("Pair again", sections.get(0).rows.get(5).value);
        equal("Forget this MacBook", sections.get(0).rows.get(6).value);
        check(sections.get(0).rows.get(5).action);
        check(sections.get(0).rows.get(6).action);
        equal("Not ready", sections.get(1).rows.get(1).value);
        equal("Text size", sections.get(2).rows.get(0).label);
        equal("Theme", sections.get(2).rows.get(1).label);
        equal("Layout", sections.get(2).rows.get(2).label);
        check(sections.get(2).rows.stream().noneMatch(row ->
                "Answer progress".equals(row.label) || "Connection view".equals(row.label)));
        UiSettings settings = new UiSettings(new MemoryUiSettingsStore());
        for (String theme : java.util.List.of(
                UiSettings.THEME_LIGHT, UiSettings.THEME_SYSTEM, UiSettings.THEME_DARK)) {
            check(settings.setTheme(theme));
            equal(R.string.settings_theme_dark, InfoSections.themeCaption(true, settings.themePreference()));
            equal(UiSettings.themeCaption(theme), InfoSections.themeCaption(false, settings.themePreference()));
            equal(theme, settings.themePreference());
        }
        String monoLabel = TestStrings.string("reader_font_mono");
        java.util.function.IntFunction<String> fontLabel = id -> {
            if (id == R.string.reader_font_open_dyslexic) return "OpenDyslexic";
            if (id == R.string.reader_font_atkinson) return "Atkinson Hyperlegible";
            if (id == R.string.reader_font_mono) return monoLabel;
            return "Font description";
        };
        String mode = TestStrings.string("reader_mode");
        String detail = TestStrings.string("reader_mode_description");
        java.util.List<InfoSections.Row> controls = InfoSections.readerRows(
                settings, mode, detail, fontLabel);
        equal(1, controls.size());
        equal(4, sections(controls).get(2).rows.size());
        equal("Reader mode", controls.get(0).label);
        equal("Dyslexia-friendly type for the whole app. Works offline.", controls.get(0).value);
        check(controls.get(0).readerSwitch);
        check(!controls.get(0).checked);
        settings.setReaderMode(true);
        controls = InfoSections.readerRows(settings, mode, detail, fontLabel);
        equal(4, controls.size());
        equal(7, sections(controls).get(2).rows.size());
        check(controls.get(0).checked);
        equal("OpenDyslexic", controls.get(1).label);
        check(controls.get(1).checked);
        equal("Atkinson Hyperlegible", controls.get(2).label);
        check(!controls.get(2).checked);
        equal("Mono", controls.get(3).label);
        check(!controls.get(3).checked);
        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        controls = InfoSections.readerRows(settings, mode, detail, fontLabel);
        check(!controls.get(1).checked);
        check(controls.get(2).checked);
        android.content.Context context = new android.content.Context();
        android.widget.LinearLayout dialogRoot = new android.widget.LinearLayout(context);
        android.widget.LinearLayout scrollContent = new android.widget.LinearLayout(context);
        dialogRoot.addView(scrollContent);
        boolean[] licensesOpened = {false};
        java.util.List<InfoSections.Section> noId = sections(controls, "");
        equal("ID", noId.get(0).rows.get(1).label);
        equal("", noId.get(0).rows.get(1).value);
        check(noId.get(0).rows.get(1).mono);
        assertPartialModels(context, noId);
        var modelRows = InfoPageBuilder.build(context, scrollContent, noId,
                java.util.List.of("phone", "gpu"), new Typography(context), 1, 0,
                2, 3, LayoutChoice.FRONT_PAGE, choice -> {}, new InfoPageBuilder.ReaderListener() {
                    @Override public void changeMode(boolean enabled) {
                        settings.setReaderMode(enabled);
                    }

                    @Override public void selectFont(UiSettings.ReaderFont font) {
                        settings.setReaderFont(font);
                    }

                    @Override public void openFontLicenses() { licensesOpened[0] = true; }
                });
        View forget = scrollContent.findViewById(R.id.info_forget_pc);
        scrollContent.addView(new TextView(context), scrollContent.indexOfChild(forget) + 1);
        TextView bolt = modelValue(scrollContent, "Bolt");
        TextView ace = modelValue(scrollContent, "Ace");
        assertRowValue(bolt, "Bolt", "Ready to ask");
        assertRowValue(ace, "Ace", "Not ready");
        modelRows.get("gpu").accept("Ready to ask");
        assertRowValue(bolt, "Bolt", "Ready to ask");
        assertRowValue(ace, "Ace", "Ready to ask");
        modelRows.get("phone").accept("Not ready");
        assertRowValue(bolt, "Bolt", "Not ready");
        assertRowValue(ace, "Ace", "Ready to ask");
        TextView status = (TextView) scrollContent.findViewById(R.id.info_pc_status);
        assertRowValue(status, "Status", "Connected");
        InfoPageBuilder.setRowValue(status, "Status", "Checking…");
        assertRowValue(status, "Status", "Checking…");
        assertUpdatedRow(scrollContent, R.id.info_pc, "Name", "No computer selected");
        assertUpdatedRow(scrollContent, R.id.info_pc_id, "ID", "0123456789abcdef");
        assertUpdatedRow(scrollContent, R.id.info_pairing, "Pairing", "Checking…");
        assertUpdatedRow(scrollContent, R.id.info_theme_value, "Theme", "Light");
        InfoPageBuilder.setRowValue(null, "Theme", "Dark");
        android.widget.RadioButton openDyslexic = (android.widget.RadioButton)
                scrollContent.findViewById(R.id.reader_open_dyslexic);
        equal("OpenDyslexic", openDyslexic.getText());
        check(!openDyslexic.isChecked());
        check(((android.widget.RadioButton) scrollContent.findViewById(R.id.reader_atkinson)).isChecked());
        equal(56, openDyslexic.getMinHeight());
        check(openDyslexic.performClick());
        equal(UiSettings.ReaderFont.OPEN_DYSLEXIC, settings.readerFont());
        android.widget.RadioButton mono = (android.widget.RadioButton)
                scrollContent.findViewById(R.id.reader_mono);
        equal("Mono", mono.getText());
        check(!mono.isChecked());
        equal(56, mono.getMinHeight());
        check(mono.performClick());
        equal(UiSettings.ReaderFont.MONO, settings.readerFont());
        controls = InfoSections.readerRows(settings, mode, detail, fontLabel);
        check(!controls.get(1).checked);
        check(!controls.get(2).checked);
        check(controls.get(3).checked);
        android.widget.Switch toggle = (android.widget.Switch) scrollContent.findViewById(R.id.reader_mode_toggle);
        equal(56, toggle.getMinHeight());
        InfoPageBuilder.tintSwitch(toggle, 7, 9);
        equal(7, toggle.getCurrentTextColor());
        equal(7, toggle.getThumbTintList().getDefaultColor());
        equal(9, toggle.getTrackTintList().getDefaultColor());
        check(toggle.getContentDescription().toString().contains(detail));
        check(scrollContent.findViewById(R.id.info_reader_description).performClick());
        check(!settings.readerMode());
        for (int id : new int[]{R.id.info_pc, R.id.info_pc_id, R.id.info_pc_status,
                R.id.info_pairing, R.id.info_pair_again, R.id.info_forget_pc,
                R.id.info_layout_label_text}) {
            if (dialogRoot.findViewById(id) == null) throw new AssertionError("Missing Info view " + id);
            // Regression: rows were once attached to the window root instead of the content.
            if (scrollContent.findViewById(id) == null) {
                throw new AssertionError("Info view " + id + " is outside the content container");
            }
        }
        android.widget.LinearLayout creditsCard = (android.widget.LinearLayout)
                scrollContent.findViewById(R.id.info_credits_card);
        check(creditsCard == scrollContent.getChildAt(scrollContent.getChildCount() - 1));
        check(creditsCard.findViewById(R.id.info_font_licenses_button).performClick());
        check(licensesOpened[0]);
        for (InfoSections.Row row : credits.rows) {
            boolean announced = false;
            for (int i = 0; i < creditsCard.getChildCount(); i++) {
                if ((row.label + ": " + row.value).contentEquals(
                        java.util.Objects.toString(creditsCard.getChildAt(i).getContentDescription(), ""))) {
                    announced = true;
                    break;
                }
            }
            check(announced);
        }
        fieldLabelsDoNotStealModelRows();
        equal(1, dialogRoot.getChildCount());
        try {
            sections.clear();
            throw new AssertionError("sections must be immutable");
        } catch (UnsupportedOperationException expected) { }
        System.out.println("InfoSectionsTest: OK");
    }

    /** A model named like an Info field must stay a model row and leave that field's id alone. */
    private static void fieldLabelsDoNotStealModelRows() {
        android.content.Context context = new android.content.Context();
        LinearLayout content = new LinearLayout(context);
        String[] names = {"Layout", "Theme", "Name", "ID", "Status", "Pairing"};
        String[] readiness = {"layout-ready", "theme-ready", "name-ready", "id-ready",
                "status-ready", "pairing-ready"};
        java.util.List<String> panes = java.util.List.of("p0", "p1", "p2", "p3", "p4", "p5");
        java.util.List<InfoSections.Section> built = InfoSections.build(
                "M5 Pro MacBook Pro", "ab12cd", "Connected", "Saved for this computer",
                "Ready", false, names, readiness, "1.0", "System font scale: 100%",
                "Dark", "Front page",
                "Pair again", "Forget this MacBook", java.util.List.of(),
                InfoSections.credits(id -> "credit"),
                new InfoSections.Copy("This MacBook", "Models", "Display", "Name", "ID", "Status",
                        "Pairing", "Pairing setup", "App version", "Pair again", "Forget",
                        "Text size", "Theme", "Layout"));
        var modelRows = InfoPageBuilder.build(context, content, built, panes,
                new Typography(context), 1, 0, 2, 3, LayoutChoice.FRONT_PAGE, choice -> {},
                new InfoPageBuilder.ReaderListener() {
                    @Override public void changeMode(boolean enabled) {}
                    @Override public void selectFont(UiSettings.ReaderFont font) {}
                    @Override public void openFontLicenses() {}
                });
        equal(1, countIds(content, R.id.info_layout_label_text));
        equal("Dark", ((TextView) content.findViewById(R.id.info_theme_value)).getText());
        equal("M5 Pro MacBook Pro", ((TextView) content.findViewById(R.id.info_pc)).getText());
        equal("ab12cd", ((TextView) content.findViewById(R.id.info_pc_id)).getText());
        equal("Connected", ((TextView) content.findViewById(R.id.info_pc_status)).getText());
        equal("Saved for this computer", ((TextView) content.findViewById(R.id.info_pairing)).getText());
        equal(panes, new java.util.ArrayList<>(modelRows.keySet()));
        modelRows.get("p0").accept("layout-updated");
        equal("layout-updated", rowValue(content, "Layout", android.view.View.NO_ID).getText());
        equal("Dark", ((TextView) content.findViewById(R.id.info_theme_value)).getText());
        equal("theme-ready", rowValue(content, "Theme", android.view.View.NO_ID).getText());
        equal("name-ready", rowValue(content, "Name", android.view.View.NO_ID).getText());
        equal("M5 Pro MacBook Pro", rowValue(content, "Name", R.id.info_pc).getText());
    }

    private static TextView rowValue(LinearLayout content, String name, int valueId) {
        for (int i = 0; i < content.getChildCount(); i++) {
            if (!(content.getChildAt(i) instanceof LinearLayout row)
                    || row.getChildCount() < 2
                    || !(row.getChildAt(0) instanceof TextView label)
                    || !(row.getChildAt(1) instanceof TextView value)
                    || !name.contentEquals(label.getText())
                    || value.getId() != valueId) {
                continue;
            }
            return value;
        }
        throw new AssertionError("Missing row " + name + " id " + valueId);
    }

    private static int countIds(android.view.View view, int id) {
        int count = view.getId() == id ? 1 : 0;
        if (view instanceof android.view.ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) count += countIds(group.getChildAt(i), id);
        }
        return count;
    }

    private static java.util.List<InfoSections.Section> sections(
            java.util.List<InfoSections.Row> controls) throws Exception {
        return sections(controls, "ab12cd");
    }

    private static java.util.List<InfoSections.Section> sections(
            java.util.List<InfoSections.Row> controls, String computerId) throws Exception {
        java.util.Map<Integer, String> creditsText = new java.util.HashMap<>();
        for (java.lang.reflect.Field resource : R.string.class.getDeclaredFields()) {
            String name = resource.getName();
            if (name.startsWith("info_credits_") || name.equals("info_section_credits")) {
                creditsText.put(resource.getInt(null), TestStrings.string(name));
            }
        }
        return InfoSections.build(
                "M5 Pro MacBook Pro", computerId, "Connected", "Saved for this computer",
                "Ready", false, new String[]{"Bolt", "Ace"},
                new String[]{"Ready to ask", "Not ready"}, "1.0", "System font scale: 100%",
                "Dark", "Layout",
                "Pair again", "Forget this MacBook", controls,
                InfoSections.credits(id -> creditsText.get(id).replace("\\n", "\n")),
                new InfoSections.Copy("This MacBook", "Models", "Display", "Name", "ID", "Status",
                        "Pairing", "Pairing setup", "App version", "Pair again", "Forget",
                        "Text size", "Theme", "Layout"));
    }

    private static void assertPartialModels(android.content.Context context,
            java.util.List<InfoSections.Section> sections) {
        LinearLayout computerOnly = new LinearLayout(context);
        var noModels = InfoPageBuilder.build(context, computerOnly, sections.subList(0, 1),
                java.util.List.of(), new Typography(context), 1, 0, 2, 3,
                LayoutChoice.FRONT_PAGE, choice -> {}, null);
        check(noModels.isEmpty());
        check(computerOnly.findViewById(R.id.info_pc) != null);

        LinearLayout modelContent = new LinearLayout(context);
        var oneModel = InfoPageBuilder.build(context, modelContent, sections.subList(0, 2),
                java.util.List.of("phone"), new Typography(context), 1, 0, 2, 3,
                LayoutChoice.FRONT_PAGE, choice -> {}, null);
        equal(java.util.Set.of("phone"), oneModel.keySet());
        oneModel.get("phone").accept("Not ready");
        assertRowValue(modelValue(modelContent, "Bolt"), "Bolt", "Not ready");
        assertRowValue(modelValue(modelContent, "Ace"), "Ace", "Not ready");
    }

    private static TextView modelValue(LinearLayout content, String name) {
        for (int i = 0; i < content.getChildCount(); i++) {
            if (content.getChildAt(i) instanceof LinearLayout row
                    && row.getChildAt(0) instanceof TextView label && name.contentEquals(label.getText())) {
                return (TextView) row.getChildAt(1);
            }
        }
        throw new AssertionError("Missing model row for " + name);
    }

    private static void assertUpdatedRow(LinearLayout content, int id, String label, String text) {
        TextView value = (TextView) content.findViewById(id);
        InfoPageBuilder.setRowValue(value, label, text);
        assertRowValue(value, label, text);
    }

    static void assertRowValue(TextView value, String label, String text) {
        equal(text, value.getText());
        equal(label + ": " + text, ((View) value.getParent()).getContentDescription());
    }

    private static void checkTypefaceCredits(String value) throws java.io.IOException {
        java.nio.file.Path fonts = java.nio.file.Path.of("third_party/fonts");
        String sources = java.nio.file.Files.readString(fonts.resolve("SOURCES.md"));
        java.util.Map<String, String> upstream = java.util.Map.of(
                "Source Serif 4", "github.com/adobe-fonts/source-serif",
                "Inter", "github.com/rsms/inter",
                "Newsreader", "github.com/productiontype/Newsreader",
                "JetBrains Mono", "github.com/JetBrains/JetBrainsMono",
                "Noto Serif", "github.com/googlei18n/noto-fonts",
                "Liberation Mono", "github.com/liberationfonts",
                "OpenDyslexic", "github.com/antijingoist/opendyslexic/tree/master/compiled",
                "Atkinson Hyperlegible", "github.com/googlefonts/atkinson-hyperlegible/tree/main/fonts/ttf");
        String[] credits = value.split("\n\n");
        equal(upstream.size(), credits.length);
        try (var families = java.nio.file.Files.list(fonts)) {
            equal(upstream.keySet().stream()
                            .map(name -> name.toLowerCase(java.util.Locale.ROOT).replace(' ', '-'))
                            .collect(java.util.stream.Collectors.toSet()),
                    families.filter(java.nio.file.Files::isDirectory)
                            .map(path -> path.getFileName().toString())
                            .collect(java.util.stream.Collectors.toSet()));
        }
        for (var entry : upstream.entrySet()) {
            check(sources.contains("https://" + entry.getValue()));
            boolean credited = java.util.Arrays.stream(credits).anyMatch(credit ->
                    credit.startsWith(entry.getKey() + " (")
                            && credit.endsWith("SIL OFL 1.1\n" + entry.getValue()));
            if (!credited) throw new AssertionError("Missing typeface credit for " + entry.getKey());
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
