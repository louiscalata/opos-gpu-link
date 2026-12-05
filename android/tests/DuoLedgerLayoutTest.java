package os.opos.launcher;

public final class DuoLedgerLayoutTest {
    public static void main(String[] args) {
        for (int densityDpi : new int[]{340, 400}) {
            int width = SpanPolicy.pxToDp(1350, densityDpi);
            int height = SpanPolicy.pxToDp(1800, densityDpi);
            float density = densityDpi / 160f;
            DeviceProfile defaultPanel = DeviceProfile.identify(width, height, density,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            check(defaultPanel.kind == DeviceProfile.Kind.GENERIC);
            check(FormFactorLayoutPolicy.resolve(defaultPanel, width, height, 1.5f).layout
                    == (width >= 600 ? FormFactorLayoutPolicy.Layout.TWO_PANE
                            : FormFactorLayoutPolicy.Layout.COVER_LEDGER));
            check(DeviceProfile.identify(height, width, density,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo").kind == DeviceProfile.Kind.GENERIC);

            DesignTokens.active = DesignTokens.OPTION_C;
            DeviceProfile ledgerPanel = DeviceProfile.identify(width, height, density,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            check(ledgerPanel.kind == DeviceProfile.Kind.DUO_PANEL);
            FormFactorLayoutPolicy.Result layout = FormFactorLayoutPolicy.resolve(
                    ledgerPanel, width, height, 1.5f);
            check(layout.layout == FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE);
            check(FormFactorLayoutPolicy.pageMode(ledgerPanel, layout, 0)
                    == CoverScreenPolicy.Mode.COMPACT);
            check(FormFactorLayoutPolicy.answerColumns(ledgerPanel.kind, true, false, width, false, 2)
                    == (width >= DeviceLayoutPolicy.TWO_COLUMN_MIN_WIDTH_DP ? 2 : 1));
            check(FormFactorLayoutPolicy.answerColumnHeadings(ledgerPanel.kind,
                    FormFactorLayoutPolicy.answerColumns(ledgerPanel.kind, true, false,
                            width, false, 2)) == (width >= DeviceLayoutPolicy.TWO_COLUMN_MIN_WIDTH_DP));
            check(FormFactorLayoutPolicy.answerColumns(ledgerPanel.kind, true, false, width, false, 1) == 1);
            check(FormFactorLayoutPolicy.answerColumns(DeviceProfile.Kind.FOLD8_OUTER,
                    true, false, width, false, 2) == 1);
            check(FormFactorLayoutPolicy.answerGapDp(0) == 0);
            check(FormFactorLayoutPolicy.answerGapDp(1) == 8);
            DeviceProfile landscape = DeviceProfile.identify(height, width, density,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            check(landscape.kind == DeviceProfile.Kind.DUO_PANEL);
            FormFactorLayoutPolicy.Result landscapeLayout = FormFactorLayoutPolicy.resolve(
                    landscape, height, width, 1.5f);
            check(FormFactorLayoutPolicy.pageMode(landscape, landscapeLayout, 0)
                    == CoverScreenPolicy.Mode.COMPACT);
            check(layout.rowBudget >= 1);

            SpanGeometry span = DuoHingeTable.geometry("Microsoft", "Surface Duo",
                    2784, 1800, 2784, 1732);
            check(span.hingeLeft == 1350 && span.hingeRight == 1434);
            int leftWidth = SpanPolicy.pxToDp(span.hingeLeft, densityDpi);
            int spannedHeight = SpanPolicy.pxToDp(span.windowH, densityDpi);
            check(spannedHeight != height);
            DeviceProfile left = DeviceProfile.identify(leftWidth, spannedHeight, density,
                    DeviceProfile.Posture.UNKNOWN, "Surface Duo");
            FormFactorLayoutPolicy.Result leftLayout = FormFactorLayoutPolicy.resolve(
                    left, leftWidth, spannedHeight, 1.5f);
            check(left.kind == ledgerPanel.kind);
            check(FormFactorLayoutPolicy.answerColumns(left.kind, true, false,
                    leftWidth, false, 2) == FormFactorLayoutPolicy.answerColumns(
                    ledgerPanel.kind, true, false, width, false, 2));
            check(FormFactorLayoutPolicy.answerColumnHeadings(left.kind,
                    FormFactorLayoutPolicy.answerColumns(left.kind, true, false,
                            leftWidth, false, 2)) == (width >= DeviceLayoutPolicy.TWO_COLUMN_MIN_WIDTH_DP));
            check(SpanPaneAssignment.paneFor(SpanPaneAssignment.Section.MASTHEAD,
                    SpanPolicy.Mode.SIDE_BY_SIDE) == SpanPaneAssignment.Pane.LEFT);
            check(SpanPaneAssignment.paneFor(SpanPaneAssignment.Section.SCOREBOARD,
                    SpanPolicy.Mode.SIDE_BY_SIDE) == SpanPaneAssignment.Pane.LEFT);
            check(SpanPaneAssignment.paneFor(SpanPaneAssignment.Section.ANSWERS,
                    SpanPolicy.Mode.SIDE_BY_SIDE) == SpanPaneAssignment.Pane.LEFT);
            check(SpanPaneAssignment.paneFor(SpanPaneAssignment.Section.COMPOSER,
                    SpanPolicy.Mode.SIDE_BY_SIDE) == SpanPaneAssignment.Pane.LEFT);
            check(SpanPaneAssignment.paneFor(SpanPaneAssignment.Section.PAIRING,
                    SpanPolicy.Mode.SIDE_BY_SIDE) == SpanPaneAssignment.Pane.LEFT);
            check(!CoverScreenPolicy.needsRecreate(
                    FormFactorLayoutPolicy.pageMode(ledgerPanel, layout, 0),
                    FormFactorLayoutPolicy.pageMode(left, leftLayout, 0)));
            DesignTokens.active = null;
            check(!FormFactorLayoutPolicy.answerColumnHeadings(left.kind, 2));
            check(!FormFactorLayoutPolicy.refreshForResultsResize(640, 635, 847, 847));
            check(FormFactorLayoutPolicy.refreshForResultsResize(635, 635, 846, 847));
            check(FormFactorLayoutPolicy.answerGapDp(1) == 6);
            DesignTokens.active = DesignTokens.OPTION_C;
            check(FormFactorLayoutPolicy.refreshForResultsResize(640, 635, 847, 847));
            DesignTokens.active = null;
        }
        System.out.println("DuoLedgerLayoutTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
