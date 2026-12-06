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
        eq(new FormFactorLayoutPolicy.FoldWidths(2394, 1161, 72, 810),
                FormFactorLayoutPolicy.defaultFoldWidths(0, 2394, 72, 810, 0, 0, 0));
        eq(new FormFactorLayoutPolicy.FoldWidths(2394, 1250, 100, 810),
                FormFactorLayoutPolicy.defaultFoldWidths(0, 2394, 72, 810, 1250, 1350, 1800));
        eq(new FormFactorLayoutPolicy.FoldWidths(1120, 524, 72, 524),
                FormFactorLayoutPolicy.defaultFoldWidths(40, 1120, 72, 810, 0, 0, 0));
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
