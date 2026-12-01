package os.opos.launcher;

final class InfoSectionsTest {
    public static void main(String[] args) {
        java.util.List<InfoSections.Section> sections = InfoSections.build(
                "M5 Pro MacBook Pro", "ab12cd", "Connected", "Saved for this computer",
                "Ready", false, new String[]{"Bolt", "Ace"},
                new String[]{"Ready to ask", "Not ready"}, "Dark", "Answer progress",
                "On", "10 minutes", "Automatic", "Forget this MacBook");
        equal(3, sections.size());
        equal("This MacBook", sections.get(0).title);
        equal("Models", sections.get(1).title);
        equal("Display", sections.get(2).title);
        equal("ab12cd", sections.get(0).rows.get(1).value);
        check(sections.get(0).rows.get(1).mono);
        check(sections.get(0).rows.stream().noneMatch(row -> "Ready".equals(row.value)));
        equal("Forget this MacBook", sections.get(0).rows.get(4).value);
        equal("Not ready", sections.get(1).rows.get(1).value);
        equal("Answer progress", sections.get(2).rows.get(1).value);
        check(sections.get(2).rows.stream().noneMatch(row -> "Connection view".equals(row.label)));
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
