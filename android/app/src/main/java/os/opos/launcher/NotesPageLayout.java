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

    static int actionWidth(float labelWidth, int horizontalPadding, int minTouchWidth) {
        return Math.max(minTouchWidth, (int) Math.ceil(labelWidth) + horizontalPadding);
    }

    static boolean stackActions(int availableWidth, int requiredWidth) {
        return availableWidth < requiredWidth;
    }

    static int visibleActionWidth(int[] widths, boolean[] visible) {
        int total = 0;
        for (int i = 0; i < widths.length; i++) {
            if (visible[i]) total += widths[i];
        }
        return total;
    }

    static int overlayBottom(int safeBottom, int imeBottom) {
        return Math.max(safeBottom, imeBottom);
    }
}
