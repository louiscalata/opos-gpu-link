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
            check(cover.rowBudget >= 1);
            check(cover.bodyTextSp >= 14);
            FormFactorLayoutPolicy.Result wide = FormFactorLayoutPolicy.resolve(inner, 1088, 821, scale);
            eq(FormFactorLayoutPolicy.Layout.TWO_PANE, wide.layout);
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
        eq(FormFactorLayoutPolicy.Layout.COVER_LEDGER,
                FormFactorLayoutPolicy.resolve(DeviceProfile.identify(374, 360, 2,
                        DeviceProfile.Posture.CLOSED, "Flip6"), 374, 360, 1).layout);
        System.out.println("FormFactorLayoutPolicyTest: OK");
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
