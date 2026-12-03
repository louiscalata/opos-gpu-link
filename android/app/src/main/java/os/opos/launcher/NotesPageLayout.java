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
}
