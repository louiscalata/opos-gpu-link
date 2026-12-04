package os.opos.launcher;

public final class FormFactorLayoutPolicyTest {
    public static void main(String[] args) {
        DeviceProfile outer = DeviceProfile.identify(555, 876, 2.25f,
                DeviceProfile.Posture.CLOSED, "SM-F971U");
        DeviceProfile inner = DeviceProfile.identify(1088, 821, 2.25f,
                DeviceProfile.Posture.OPENED, "SM-F971U");
        for (float scale : new float[]{0.8f, 1.5f}) {
            FormFactorLayoutPolicy.Result cover = FormFactorLayoutPolicy.resolve(outer, 555, 876, scale);
            eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, cover.layout);
            eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(outer, cover, 0));
            check(cover.rowBudget >= 1);
            check(cover.bodyTextSp >= 14);
            FormFactorLayoutPolicy.Result wide = FormFactorLayoutPolicy.resolve(inner, 1088, 821, scale);
            eq(FormFactorLayoutPolicy.Layout.TWO_PANE, wide.layout);
            eq(CoverScreenPolicy.Mode.WIDE, FormFactorLayoutPolicy.pageMode(inner, wide, 1));
            check(wide.ledgerWidthDp + wide.foldGutterDp < 1088);
            check(wide.rowBudget >= 1);
            check(wide.bodyTextSp >= 14);
        }
        DeviceProfile rotated = DeviceProfile.identify(821, 1088, 2.25f,
                DeviceProfile.Posture.UNKNOWN, "SM-F971U");
        eq(FormFactorLayoutPolicy.Layout.TWO_PANE,
                FormFactorLayoutPolicy.resolve(rotated, 821, 680, 1.5f).layout);
        FormFactorLayoutPolicy.Result insetOuter = FormFactorLayoutPolicy.resolve(outer,
                555, 640, 1.5f);
        eq(640, insetOuter.availableHeightDp);
        check(insetOuter.rowBudget >= 1 && insetOuter.rowBudget < 7);
        eq(13, FormFactorLayoutPolicy.resolve(outer, 555, 876, 0.8f).rowBudget);
        eq(7, FormFactorLayoutPolicy.resolve(outer, 555, 876, 1.5f).rowBudget);
        foldSplitTracksMeasuredWidth();
        flipProfiles();
        System.out.println("FormFactorLayoutPolicyTest: OK");
    }

    private static void foldSplitTracksMeasuredWidth() {
        // The full inner measure excludes the two 27px content edges.
        int gutter = 72;
        int innerWidth = 2448 - 54;
        eq(1260, 27 + FormFactorLayoutPolicy.foldLedgerPaneWidth(innerWidth, gutter) + gutter);
        eq(1223, 27 + FormFactorLayoutPolicy.foldLedgerPaneWidth(2374 - 54, gutter) + gutter);
        eq(623, 27 + FormFactorLayoutPolicy.foldLedgerPaneWidth(1174 - 54, gutter) + gutter);
        eq(1260, 27 + FormFactorLayoutPolicy.foldLedgerPaneWidth(innerWidth, gutter) + gutter);
        eq(0, FormFactorLayoutPolicy.foldLedgerPaneWidth(0, 0));
    }

    private static void flipProfiles() {
        for (float scale : new float[]{0.8f, 1f, 1.5f}) {
            for (int displayId : new int[]{0, 1}) {
                flip(374, 360, 2f, DeviceProfile.Posture.CLOSED, displayId, scale,
                        FormFactorLayoutPolicy.Layout.COVER_LEDGER, CoverScreenPolicy.Mode.COVER);
                flip(411, 1006, 2.625f, DeviceProfile.Posture.OPENED, displayId, scale,
                        FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, CoverScreenPolicy.Mode.FULL);
                flip(1006, 411, 2.625f, DeviceProfile.Posture.OPENED, displayId, scale,
                        FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, CoverScreenPolicy.Mode.WIDE);
            }
        }
        flip(360, 374, 2f, DeviceProfile.Posture.UNKNOWN, 1, 1.5f,
                FormFactorLayoutPolicy.Layout.COVER_LEDGER, CoverScreenPolicy.Mode.COVER);
        DeviceProfile split = DeviceProfile.identify(360, 440, 2.625f,
                DeviceProfile.Posture.OPENED, "SM-F741U");
        eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(split,
                FormFactorLayoutPolicy.resolve(split, 360, 440, 1.5f), 0));
    }

    private static void flip(int width, int height, float density, DeviceProfile.Posture posture,
                             int displayId, float scale, FormFactorLayoutPolicy.Layout layout,
                             CoverScreenPolicy.Mode mode) {
        DeviceProfile profile = DeviceProfile.identify(width, height, density, posture, "SM-F741U");
        FormFactorLayoutPolicy.Result result = FormFactorLayoutPolicy.resolve(
                profile, width, height, scale);
        eq(layout, result.layout);
        eq(mode, FormFactorLayoutPolicy.pageMode(profile, result, displayId));
        eq(CoverScreenPolicy.select(width, height, displayId), mode);
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
