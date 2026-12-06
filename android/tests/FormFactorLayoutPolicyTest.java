package os.opos.launcher;

public final class FormFactorLayoutPolicyTest {
    public static void main(String[] args) {
        for (float scale : new float[]{0.8f, 1.5f}) {
            DeviceProfile outer = profile(555, 876, scale, DeviceProfile.Posture.CLOSED);
            DeviceProfile inner = profile(1088, 821, scale, DeviceProfile.Posture.OPENED);
            FormFactorLayoutPolicy.Result cover = FormFactorLayoutPolicy.resolve(outer, 876);
            eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, cover.layout);
            eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(outer));
            eq(scale == 0.8f ? 13 : 7, cover.rowBudget);
            check(cover.bodyTextSp >= 14);
            FormFactorLayoutPolicy.Result wide = FormFactorLayoutPolicy.resolve(inner, 821);
            eq(FormFactorLayoutPolicy.Layout.TWO_PANE, wide.layout);
            eq(CoverScreenPolicy.Mode.WIDE, FormFactorLayoutPolicy.pageMode(inner));
            check(wide.ledgerWidthDp + wide.foldGutterDp < 1088);
            check(wide.rowBudget >= 1);
            check(wide.bodyTextSp >= 14);
        }
        DeviceProfile rotated = profile(821, 1088, 1.5f, DeviceProfile.Posture.OPENED);
        eq(FormFactorLayoutPolicy.Layout.TWO_PANE,
                FormFactorLayoutPolicy.resolve(rotated, 680).layout);
        DeviceProfile outer = profile(555, 876, 1.5f, DeviceProfile.Posture.CLOSED);
        FormFactorLayoutPolicy.Result insetOuter = FormFactorLayoutPolicy.resolve(outer, 640);
        eq(640, insetOuter.availableHeightDp);
        check(insetOuter.rowBudget >= 1 && insetOuter.rowBudget < 7);
        foldSplitTracksMeasuredWidth();
        flipProfiles();
        System.out.println("FormFactorLayoutPolicyTest: OK");
    }

    private static void foldSplitTracksMeasuredWidth() {
        eq(new FormFactorLayoutPolicy.FoldWidths(2394, 810, 72, 810),
                FormFactorLayoutPolicy.foldWidths(2394, true, 0, 72, 810, true));
        eq(new FormFactorLayoutPolicy.FoldWidths(1120, 524, 72, 524),
                FormFactorLayoutPolicy.foldWidths(1120, true, 0, 72, 810, true));
        eq(new FormFactorLayoutPolicy.FoldWidths(2394, 1161, 72, 810),
                FormFactorLayoutPolicy.foldWidths(2394, true, 0, 72, 810));
        eq(new FormFactorLayoutPolicy.FoldWidths(2320, 1124, 72, 810),
                FormFactorLayoutPolicy.foldWidths(2320, true, 0, 72, 810));
        eq(new FormFactorLayoutPolicy.FoldWidths(1120, 524, 72, 524),
                FormFactorLayoutPolicy.foldWidths(1120, true, 0, 72, 810));
        eq(new FormFactorLayoutPolicy.FoldWidths(2394, 1161, 72, 675),
                FormFactorLayoutPolicy.foldWidths(2394, true, 0, 72, 675));
        eq(new FormFactorLayoutPolicy.FoldWidths(1702, 810, 72, 810),
                FormFactorLayoutPolicy.foldWidths(0, false, 10, 72, 810));
        eq(new FormFactorLayoutPolicy.FoldWidths(40, 0, 40, 0),
                FormFactorLayoutPolicy.foldWidths(40, true, 0, 72, 810));
        eq(new FormFactorLayoutPolicy.FoldWidths(40, 0, 0, 0),
                FormFactorLayoutPolicy.foldWidths(40, true, 60, 72, 810));
        eq(new FormFactorLayoutPolicy.FoldWidths(101, 14, 71, 14),
                FormFactorLayoutPolicy.foldWidths(101, true, 2, 71, 810));
    }

    private static void flipProfiles() {
        for (float scale : new float[]{0.8f, 1f, 1.5f}) {
            flip(374, 360, scale, DeviceProfile.Posture.CLOSED,
                    FormFactorLayoutPolicy.Layout.COVER_LEDGER, CoverScreenPolicy.Mode.COVER);
            flip(411, 1006, scale, DeviceProfile.Posture.OPENED,
                    FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, CoverScreenPolicy.Mode.FULL);
            flip(1006, 411, scale, DeviceProfile.Posture.OPENED,
                    FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, CoverScreenPolicy.Mode.WIDE);
        }
        flip(360, 374, 1.5f, DeviceProfile.Posture.UNKNOWN,
                FormFactorLayoutPolicy.Layout.COVER_LEDGER, CoverScreenPolicy.Mode.COVER);
        flip(360, 440, 1.5f, DeviceProfile.Posture.OPENED,
                FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, CoverScreenPolicy.Mode.COMPACT);
    }

    private static void flip(int width, int height, float scale, DeviceProfile.Posture posture,
                             FormFactorLayoutPolicy.Layout layout,
                             CoverScreenPolicy.Mode mode) {
        DeviceProfile profile = profile(width, height, scale, posture);
        FormFactorLayoutPolicy.Result result = FormFactorLayoutPolicy.resolve(profile, height);
        eq(layout, result.layout);
        eq(mode, FormFactorLayoutPolicy.pageMode(profile));
    }

    private static DeviceProfile profile(int width, int height, float scale, DeviceProfile.Posture posture) {
        return DeviceProfile.identify(width, height, 2.25f, scale, posture, null, false);
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
