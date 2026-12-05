package os.opos.launcher;

import java.util.List;

public final class FlipLedgerPolicyTest {
    public static void main(String[] args) {
        DeviceProfile cover = DeviceProfile.identify(374, 360, 2f,
                DeviceProfile.Posture.CLOSED, "SM-F741U");
        DeviceProfile inner = DeviceProfile.identify(411, 1006, 2.625f,
                DeviceProfile.Posture.OPENED, "SM-F741U");
        DesignTokens.active = null;
        check(!FormFactorLayoutPolicy.flipLedgerCover(cover));
        check(!FormFactorLayoutPolicy.flipLedgerInner(inner));
        FormFactorLayoutPolicy.Result defaultCover = FormFactorLayoutPolicy.resolve(cover,
                374, 360, 1.5f);
        FormFactorLayoutPolicy.Result defaultInner = FormFactorLayoutPolicy.resolve(inner,
                411, 1006, 1.5f);
        DesignTokens.active = DesignTokens.OPTION_C;
        check(FormFactorLayoutPolicy.flipLedgerCover(cover));
        check(FormFactorLayoutPolicy.flipLedgerInner(inner));
        sameGeometry(defaultCover, FormFactorLayoutPolicy.resolve(cover, 374, 360, 1.5f));
        sameGeometry(defaultInner, FormFactorLayoutPolicy.resolve(inner, 411, 1006, 1.5f));
        eq(FormFactorLayoutPolicy.Layout.COVER_LEDGER, defaultCover.layout);
        eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, defaultInner.layout);
        check(FormFactorLayoutPolicy.flipCoverRows(defaultCover) <= 2);
        check(FlipLedgerPolicy.PANEL_MIN_DP >= 48);
        eq("Not measured", FlipLedgerPolicy.preview("", 12));
        eq("First complete…", FlipLedgerPolicy.preview("First complete third word", 2));
        List<ScoreboardLedger.Row> rows = ScoreboardLedger.rows(List.of(
                lane("Done", "Done", "phone"), lane("Live", "Working", "gpu"),
                lane("Queued", "Queued", "m1")));
        List<ScoreboardLedger.Row> visible = FlipLedgerPolicy.coverRows(rows, 2);
        eq(2, visible.size());
        eq("Live", visible.get(0).model);
        eq("Not measured", visible.get(0).elapsedText());
        check(visible.get(0).accessibilityLabel.contains("Not measured"));
        DesignTokens.active = null;
        eq("—", rows.get(0).elapsedText());
        ScoreboardLedger.Row defaultRow = ScoreboardLedger.rows(List.of(
                lane("Default", "Done", "phone"))).get(0);
        eq("Default, phone, done, 0 words", defaultRow.accessibilityLabel);
        System.out.println("FlipLedgerPolicyTest: OK");
    }

    private static NewspaperSummary.Lane lane(String label, String state, String pane) {
        return new NewspaperSummary.Lane(label, "", state, null, null,
                true, 0, false, null, false, pane);
    }

    private static void sameGeometry(FormFactorLayoutPolicy.Result a,
                                     FormFactorLayoutPolicy.Result b) {
        eq(a.layout, b.layout);
        eq(a.rowBudget, b.rowBudget);
        eq(a.bodyTextSp, b.bodyTextSp);
        eq(a.ledgerWidthDp, b.ledgerWidthDp);
        eq(a.availableHeightDp, b.availableHeightDp);
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void eq(Object a, Object b) {
        if (!a.equals(b)) throw new AssertionError(a + " != " + b);
    }
}
