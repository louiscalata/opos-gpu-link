package os.opos.launcher;

public final class NotesPageLayoutTest {
    public static void main(String[] args) {
        for (DeviceProfile.Kind panel : DeviceProfile.Kind.values()) {
            boolean split = panel == DeviceProfile.Kind.FOLD8_INNER;
            check(NotesPageLayout.split(panel) == split);
            check(NotesPageLayout.listPercent(panel) == (split ? 35 : 100));
            check(NotesPageLayout.latestOnly(panel) == (panel == DeviceProfile.Kind.FLIP6_COVER));
            check(!NotesPageLayout.compactEditor(panel, false));
            check(NotesPageLayout.compactEditor(panel, true)
                    == (panel == DeviceProfile.Kind.FLIP6_COVER));
        }
        check(NotesPageLayout.overlayBottom(66, 0) == 66);
        check(NotesPageLayout.overlayBottom(66, 431) == 431);
        check(NotesPageLayout.overlayBottom(66, 50) == 66);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
