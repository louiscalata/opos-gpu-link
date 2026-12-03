package os.opos.launcher;

public final class NotesPageLayoutTest {
    public static void main(String[] args) {
        for (DeviceProfile.Kind panel : DeviceProfile.Kind.values()) {
            boolean split = panel == DeviceProfile.Kind.FOLD8_INNER;
            check(NotesPageLayout.split(panel) == split);
            check(NotesPageLayout.listPercent(panel) == (split ? 35 : 100));
            check(NotesPageLayout.latestOnly(panel) == (panel == DeviceProfile.Kind.FLIP6_COVER));
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
