package os.opos.launcher;

final class InfoSectionsTest {
    public static void main(String[] args) {
        java.util.List<InfoSections.Section> sections = InfoSections.build(
                "M5 Pro MacBook Pro", "ab12cd", "Connected", "Saved for this computer",
                "Ready", false, new String[]{"Bolt", "Ace"},
                new String[]{"Ready to ask", "Not ready"}, "1.0", "System font scale: 100%",
                "Dark", "Layout",
                "Pair again", "Forget this MacBook");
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
        android.content.Context context = new android.content.Context();
        android.widget.LinearLayout dialogRoot = new android.widget.LinearLayout(context);
        android.widget.LinearLayout scrollContent = new android.widget.LinearLayout(context);
        dialogRoot.addView(scrollContent);
        InfoPageBuilder.build(context, scrollContent, sections, new Typography(context), 1, 0,
                2, 3, LayoutChoice.FRONT_PAGE, choice -> {});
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
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
