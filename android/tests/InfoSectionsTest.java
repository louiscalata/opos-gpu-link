package os.opos.launcher;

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
        UiSettings settings = new UiSettings(new UiSettings.Store() {
            private final java.util.Map<String, String> values = new java.util.HashMap<>();

            @Override public String get(String key, String fallback) {
                return values.getOrDefault(key, fallback);
            }

            @Override public void put(String key, String value) {
                values.put(key, value);
            }
        });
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
        String privacyUrl = TestStrings.string("info_privacy_url");
        String privacyPolicy = TestStrings.string("info_privacy_policy");
        String privacyDescription = TestStrings.string("info_privacy_open_description");
        String privacyUnavailable = TestStrings.string("info_privacy_unavailable")
                .replace("\\n", "\n");
        android.content.Context context = new android.content.Context() {
            @Override public String getString(int id) {
                if (id == R.string.info_privacy_policy) return privacyPolicy;
                if (id == R.string.info_privacy_open_description) return privacyDescription;
                if (id == R.string.info_privacy_unavailable) return privacyUnavailable;
                if (id == R.string.info_privacy_url) return privacyUrl;
                return super.getString(id);
            }
        };
        android.widget.LinearLayout dialogRoot = new android.widget.LinearLayout(context);
        android.widget.LinearLayout scrollContent = new android.widget.LinearLayout(context);
        dialogRoot.addView(scrollContent);
        boolean[] licensesOpened = {false};
        boolean[] browserAvailable = {true};
        int[] privacyOpens = {0};
        InfoPageBuilder.build(context, scrollContent, sections(controls), new Typography(context), 1, 0,
                2, 3, LayoutChoice.FRONT_PAGE, choice -> {}, new InfoPageBuilder.ReaderListener() {
                    @Override public void changeMode(boolean enabled) {
                        settings.setReaderMode(enabled);
                    }

                    @Override public void selectFont(UiSettings.ReaderFont font) {
                        settings.setReaderFont(font);
                    }

                    @Override public void openFontLicenses() { licensesOpened[0] = true; }

                    @Override public boolean openPrivacyPolicy() {
                        privacyOpens[0]++;
                        return browserAvailable[0];
                    }
                });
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
        android.widget.Button privacy = (android.widget.Button)
                creditsCard.findViewById(R.id.info_privacy_policy_button);
        android.widget.TextView fallback = (android.widget.TextView)
                creditsCard.findViewById(R.id.info_privacy_fallback);
        equal("Privacy policy", privacy.getText());
        equal("Privacy policy, opens in your browser", privacy.getContentDescription());
        check(privacy.getMinHeight() >= 48);
        equal(android.view.View.GONE, fallback.getVisibility());
        check(privacy.performClick());
        equal(1, privacyOpens[0]);
        equal(android.view.View.GONE, fallback.getVisibility());
        browserAvailable[0] = false;
        check(privacy.performClick());
        equal(2, privacyOpens[0]);
        equal(android.view.View.VISIBLE, fallback.getVisibility());
        check(fallback.isTextSelectable());
        equal("No browser can open the privacy policy. Copy this URL:\n" + privacyUrl,
                fallback.getText());
        browserAvailable[0] = true;
        check(privacy.performClick());
        equal(3, privacyOpens[0]);
        equal(android.view.View.GONE, fallback.getVisibility());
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
        equal(1, dialogRoot.getChildCount());
        try {
            sections.clear();
            throw new AssertionError("sections must be immutable");
        } catch (UnsupportedOperationException expected) { }
        System.out.println("InfoSectionsTest: OK");
    }

    private static java.util.List<InfoSections.Section> sections(
            java.util.List<InfoSections.Row> controls) throws Exception {
        java.util.Map<Integer, String> creditsText = new java.util.HashMap<>();
        for (java.lang.reflect.Field resource : R.string.class.getDeclaredFields()) {
            String name = resource.getName();
            if (name.startsWith("info_credits_") || name.equals("info_section_credits")) {
                creditsText.put(resource.getInt(null), TestStrings.string(name));
            }
        }
        return InfoSections.build(
                "M5 Pro MacBook Pro", "ab12cd", "Connected", "Saved for this computer",
                "Ready", false, new String[]{"Bolt", "Ace"},
                new String[]{"Ready to ask", "Not ready"}, "1.0", "System font scale: 100%",
                "Dark", "Layout",
                "Pair again", "Forget this MacBook", controls,
                InfoSections.credits(id -> creditsText.get(id).replace("\\n", "\n")));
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
