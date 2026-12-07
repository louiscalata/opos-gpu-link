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
        foldCover();
        foldInnerColumns();
        separatingFoldInner();
        foldSplitTracksMeasuredWidth();
        foldColumnsFollowVisibleAnswers();
        flipProfiles();
        flipInnerColumns();
        System.out.println("FormFactorLayoutPolicyTest: OK");
    }

    private static void foldCover() {
        for (DeviceProfile.Posture posture : new DeviceProfile.Posture[]{
                DeviceProfile.Posture.CLOSED, DeviceProfile.Posture.UNKNOWN}) {
            DeviceProfile portrait = DeviceProfile.identify(555, 876, 2f, 1.5f, posture, null, true);
            DeviceProfile landscape = DeviceProfile.identify(876, 555, 2f, 1.5f, posture, null, true);
            for (DeviceProfile cover : new DeviceProfile[]{portrait, landscape}) {
                eq(DeviceProfile.Kind.FOLD8_OUTER, cover.kind);
                eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(cover));
                var result = FormFactorLayoutPolicy.resolve(cover, cover.heightDp);
                eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, result.layout);
                eq(1, FormFactorLayoutPolicy.answerColumns(cover.kind, result.layout,
                        cover.widthDp, false, 4));
            }
        }
        DeviceProfile narrow = profile(390, 864, 1.5f, DeviceProfile.Posture.CLOSED);
        eq(DeviceProfile.Kind.FOLD8_OUTER, narrow.kind);
        eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(narrow));
    }

    private static void foldInnerColumns() {
        DesignTokens.active = DesignTokens.OPTION_C;
        for (int width : new int[]{599, 600, 821, 1088}) {
            var fold = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, false,
                    SpanGeometry.of(width * 2, 1642, 0, 821, width * 2, 821));
            DeviceProfile inner = DeviceProfile.identify(width, 821, 2f, 1.5f,
                    DeviceProfile.Posture.OTHER, fold, false);
            var result = FormFactorLayoutPolicy.resolve(inner, 821);
            eq(DeviceProfile.Kind.FOLD8_INNER, inner.kind);
            eq(width < 600 ? CoverScreenPolicy.Mode.COMPACT : CoverScreenPolicy.Mode.WIDE,
                    FormFactorLayoutPolicy.pageMode(inner));
            eq(width < 600 ? FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE
                    : FormFactorLayoutPolicy.Layout.TWO_PANE, result.layout);
            eq(width < 821 ? 1 : 2, FormFactorLayoutPolicy.answerColumns(inner.kind, result.layout,
                    inner.widthDp, false, 4));
        }
        DesignTokens.active = null;
    }

    private static void separatingFoldInner() {
        DesignTokens.active = DesignTokens.OPTION_C;
        var hinge = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true,
                SpanGeometry.of(1642, 2176, 0, 900, 1642, 960));
        var crease = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true,
                SpanGeometry.of(1642, 2176, 0, 1088, 1642, 1088));
        for (var feature : new WindowSizeClass.Feature[]{hinge, crease}) {
            DeviceProfile inner = DeviceProfile.identify(821, 1088, 2f, 1.5f,
                    DeviceProfile.Posture.OTHER, feature, false);
            int paneHeight = feature == hinge ? 608 : 544;
            var result = FormFactorLayoutPolicy.resolve(inner, 1088);
            eq(CoverScreenPolicy.Mode.COMPACT, FormFactorLayoutPolicy.pageMode(inner));
            eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, result.layout);
            eq(paneHeight, result.availableHeightDp);
            eq(feature == hinge ? 4 : 3, result.rowBudget);
            eq(300, FormFactorLayoutPolicy.resolve(inner, 300).availableHeightDp);
            eq(1, FormFactorLayoutPolicy.answerColumns(inner.kind, result.layout, inner.widthDp, false, 4));
        }
        DesignTokens.active = null;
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
                    FormFactorLayoutPolicy.Layout.TWO_PANE, CoverScreenPolicy.Mode.WIDE);
        }
        flip(360, 374, 1.5f, DeviceProfile.Posture.UNKNOWN,
                FormFactorLayoutPolicy.Layout.COVER_LEDGER, CoverScreenPolicy.Mode.COVER);
        flip(360, 440, 1.5f, DeviceProfile.Posture.OPENED,
                FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, CoverScreenPolicy.Mode.COMPACT);
    }

    private static void foldColumnsFollowVisibleAnswers() {
        eq(new FormFactorLayoutPolicy.FoldAnswerColumns(true, false, 0),
                FormFactorLayoutPolicy.foldAnswerColumns(true, false, 12));
        eq(new FormFactorLayoutPolicy.FoldAnswerColumns(false, true, 0),
                FormFactorLayoutPolicy.foldAnswerColumns(false, true, 12));
        eq(new FormFactorLayoutPolicy.FoldAnswerColumns(true, true, 12),
                FormFactorLayoutPolicy.foldAnswerColumns(true, true, 12));
        eq(new FormFactorLayoutPolicy.FoldAnswerColumns(false, false, 0),
                FormFactorLayoutPolicy.foldAnswerColumns(false, false, 12));
    }

    private static void flipInnerColumns() {
        DesignTokens.active = DesignTokens.OPTION_C;
        var horizontalFold = new WindowSizeClass.Feature(WindowSizeClass.Orientation.HORIZONTAL, true,
                SpanGeometry.of(822, 2012, 0, 1006, 822, 1006));
        DeviceProfile portrait = DeviceProfile.identify(411, 1006, 2f, 1.5f,
                DeviceProfile.Posture.OTHER, horizontalFold, false);
        var verticalFold = new WindowSizeClass.Feature(WindowSizeClass.Orientation.VERTICAL, false,
                SpanGeometry.of(1600, 720, 800, 0, 800, 720));
        DeviceProfile landscape = DeviceProfile.identify(800, 360, 2f, 1.5f,
                DeviceProfile.Posture.OPENED, verticalFold, false);
        var compact = FormFactorLayoutPolicy.resolve(portrait, portrait.heightDp);
        var medium = FormFactorLayoutPolicy.resolve(landscape, landscape.heightDp);

        eq(WindowSizeClass.Family.SEPARATING_TWO_PANE, portrait.window.family());
        eq(WindowSizeClass.Family.DEFAULT_MEDIUM, landscape.window.family());
        check(FormFactorLayoutPolicy.flipLedgerInner(portrait));
        check(FormFactorLayoutPolicy.flipLedgerInner(landscape));
        eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, compact.layout);
        eq(FormFactorLayoutPolicy.Layout.TWO_PANE, medium.layout);
        eq(compact.bodyTextSp, medium.bodyTextSp);
        eq(1, FormFactorLayoutPolicy.answerColumns(portrait.kind, compact.layout,
                portrait.widthDp, false, 2));
        eq(2, FormFactorLayoutPolicy.answerColumns(landscape.kind, medium.layout,
                landscape.widthDp, false, 2));
        eq(1, FormFactorLayoutPolicy.answerColumns(landscape.kind, medium.layout,
                landscape.widthDp, false, 1));
        check(!FormFactorLayoutPolicy.foldSplit(landscape.kind, medium.layout));
        DesignTokens.active = null;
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
