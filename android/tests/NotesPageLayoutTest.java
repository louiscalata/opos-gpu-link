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
        check(NotesPageLayout.actionWidth(18f, 8, 48) == 48);
        int discard = NotesPageLayout.actionWidth(125.25f, 8, 48);
        int rewrite = NotesPageLayout.actionWidth(127f, 8, 48);
        int save = NotesPageLayout.actionWidth(80f, 8, 48);
        check(discard == 134);
        check(rewrite == 135);
        check(save == 88);
        int requiredWidth = discard + rewrite + save;
        check(!NotesPageLayout.stackActions(360, requiredWidth));
        check(!NotesPageLayout.stackActions(357, requiredWidth));
        check(NotesPageLayout.stackActions(356, requiredWidth));
        int[] widths = {discard, rewrite, save};
        check(NotesPageLayout.visibleActionWidth(widths, new boolean[]{true, false, true})
                == discard + save);
        check(!NotesPageLayout.stackActions(discard + save,
                NotesPageLayout.visibleActionWidth(widths, new boolean[]{true, false, true})));
        check(NotesPageLayout.stackActions(discard + save,
                NotesPageLayout.visibleActionWidth(widths, new boolean[]{true, true, true})));
        check(NotesPageLayout.overlayBottom(66, 0) == 66);
        check(NotesPageLayout.overlayBottom(66, 431) == 431);
        check(NotesPageLayout.overlayBottom(66, 50) == 66);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
