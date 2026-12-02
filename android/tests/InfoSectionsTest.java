package os.opos.launcher;

final class InfoSectionsTest {
    public static void main(String[] args) throws Exception {
        java.util.List<InfoSections.Section> sections = sections(java.util.List.of());
        equal(3, sections.size());
        equal("This MacBook", sections.get(0).title);
        equal("Models", sections.get(1).title);
        equal("Display", sections.get(2).title);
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
        java.util.function.IntFunction<String> fontLabel = id -> {
            if (id == R.string.reader_font_open_dyslexic) return "OpenDyslexic";
            if (id == R.string.reader_font_atkinson) return "Atkinson Hyperlegible";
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
        equal(3, controls.size());
        equal(6, sections(controls).get(2).rows.size());
        check(controls.get(0).checked);
        equal("OpenDyslexic", controls.get(1).label);
        check(controls.get(1).checked);
        equal("Atkinson Hyperlegible", controls.get(2).label);
        check(!controls.get(2).checked);
        settings.setReaderFont(UiSettings.ReaderFont.ATKINSON);
        controls = InfoSections.readerRows(settings, mode, detail, fontLabel);
        check(!controls.get(1).checked);
        check(controls.get(2).checked);
        android.content.Context context = new android.content.Context();
        android.widget.LinearLayout dialogRoot = new android.widget.LinearLayout(context);
        android.widget.LinearLayout scrollContent = new android.widget.LinearLayout(context);
        dialogRoot.addView(scrollContent);
        InfoPageBuilder.build(context, scrollContent, sections(controls), new Typography(context), 1, 0,
                2, 3, LayoutChoice.FRONT_PAGE, choice -> {}, new InfoPageBuilder.ReaderListener() {
                    @Override public void changeMode(boolean enabled) {
                        settings.setReaderMode(enabled);
                    }

                    @Override public void selectFont(UiSettings.ReaderFont font) {
                        settings.setReaderFont(font);
                    }
                });
        android.widget.TextView openDyslexic = findText(scrollContent, "○  OpenDyslexic");
        equal(56, openDyslexic.getMinHeight());
        check(openDyslexic.performClick());
        equal(UiSettings.ReaderFont.OPEN_DYSLEXIC, settings.readerFont());
        android.widget.Switch toggle = (android.widget.Switch) findText(scrollContent, "Reader mode");
        equal(56, toggle.getMinHeight());
        toggle.setChecked(false);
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
        equal(1, dialogRoot.getChildCount());
        try {
            sections.clear();
            throw new AssertionError("sections must be immutable");
        } catch (UnsupportedOperationException expected) { }
        System.out.println("InfoSectionsTest: OK");
    }

    private static java.util.List<InfoSections.Section> sections(
            java.util.List<InfoSections.Row> controls) {
        return InfoSections.build(
                "M5 Pro MacBook Pro", "ab12cd", "Connected", "Saved for this computer",
                "Ready", false, new String[]{"Bolt", "Ace"},
                new String[]{"Ready to ask", "Not ready"}, "1.0", "System font scale: 100%",
                "Dark", "Layout",
                "Pair again", "Forget this MacBook", controls);
    }

    private static android.widget.TextView findText(android.widget.LinearLayout parent, String text) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            if (parent.getChildAt(i) instanceof android.widget.TextView view
                    && view.getText().toString().startsWith(text)) return view;
        }
        throw new AssertionError("Missing " + text);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
