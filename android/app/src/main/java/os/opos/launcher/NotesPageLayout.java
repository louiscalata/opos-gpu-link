package os.opos.launcher;

final class NotesPageLayout {
    private NotesPageLayout() {}

    static boolean split(DeviceProfile.Kind panel) {
        return panel == DeviceProfile.Kind.FOLD8_INNER;
    }

    static int listPercent(DeviceProfile.Kind panel) {
        return split(panel) ? 35 : 100;
    }

    static boolean latestOnly(DeviceProfile.Kind panel) {
        return panel == DeviceProfile.Kind.FLIP6_COVER;
    }

    static boolean compactEditor(DeviceProfile.Kind panel, boolean imeVisible) {
        return latestOnly(panel) && imeVisible;
    }

    static int overlayBottom(int safeBottom, int imeBottom) {
        return Math.max(safeBottom, imeBottom);
    }
}
