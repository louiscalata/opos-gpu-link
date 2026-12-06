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
        eq(FormFactorLayoutPolicy.Layout.COVER_LEDGER, defaultCover.layout);
        eq(1, defaultCover.rowBudget);
        eq(24, defaultCover.bodyTextSp);
        eq(260, defaultCover.ledgerWidthDp);
        eq(0, defaultCover.foldGutterDp);
        eq(360, defaultCover.availableHeightDp);
        eq(FormFactorLayoutPolicy.Layout.CANDYBAR_FRONT_PAGE, defaultInner.layout);
        eq(8, defaultInner.rowBudget);
        eq(24, defaultInner.bodyTextSp);
        eq(0, defaultInner.ledgerWidthDp);
        eq(0, defaultInner.foldGutterDp);
        eq(1006, defaultInner.availableHeightDp);
        DesignTokens.active = DesignTokens.OPTION_C;
        check(FormFactorLayoutPolicy.flipLedgerCover(cover));
        check(FormFactorLayoutPolicy.flipLedgerInner(inner));
        check(FlipLedgerPolicy.PANEL_MIN_DP >= 48);
        eq("Not measured", FlipLedgerPolicy.preview("", 12));
        eq("First complete…", FlipLedgerPolicy.preview("First complete third word", 2));
        List<ScoreboardLedger.Row> rows = ScoreboardLedger.rows(List.of(
                lane("Done", "Done", "phone"), lane("Live", "Working", "gpu"),
                lane("Queued", "Queued", "m1")));
        List<ScoreboardLedger.Row> visible = FlipLedgerPolicy.coverRows(rows, 2);
        eq(2, visible.size());
        eq("Live", visible.get(0).model);
        eq("Queued", FlipLedgerPolicy.coverScoreboardRows(visible).get(0).model);
        check(FlipLedgerPolicy.coverScoreboardRows(FlipLedgerPolicy.coverRows(rows, 1)).isEmpty());
        eq("Answering", FlipLedgerPolicy.mastheadStatus(false, true,
                "Link offline", "Answering", "Ready to ask"));
        eq("Link offline", FlipLedgerPolicy.mastheadStatus(true, true,
                "Link offline", "Answering", "Ready to ask"));
        eq("—", visible.get(0).elapsedText());
        check(!visible.get(0).accessibilityLabel.contains("Not measured"));
        for (ScoreboardLedger.Row foldRow : rows) {
            check(!foldRow.accessibilityLabel.contains("Not measured"));
            check(!foldRow.elapsedText().contains("Not measured"));
        }
        List<ScoreboardLedger.Row> flipRows = ScoreboardLedger.rows(List.of(
                lane("Done", "Done", "phone"), lane("Failed", "Failed: error", "gpu"),
                lane("Working", "Working", "m1"), lane("Queued", "Queued", "m2")), true);
        for (ScoreboardLedger.Row row : flipRows) {
            boolean missing = row.state == ScoreboardLedger.State.DONE
                    || row.state == ScoreboardLedger.State.FAILED;
            eq(missing ? "Not measured" : "—", row.elapsedText());
            eq(missing, row.accessibilityLabel.contains("Not measured"));
        }
        ScoreboardLedger.Row failedRow = flipRows.stream()
                .filter(candidate -> candidate.state == ScoreboardLedger.State.FAILED)
                .findFirst().orElseThrow();
        ScoreboardLedger.Row workingRow = flipRows.stream()
                .filter(candidate -> candidate.state == ScoreboardLedger.State.WORKING)
                .findFirst().orElseThrow();
        List<ScoreboardLedger.Row> failedFirst = FlipLedgerPolicy.coverRows(List.of(
                flipRows.get(0), failedRow), 2);
        eq("Done", FlipLedgerPolicy.coverScoreboardRows(failedFirst).get(0).model);
        check(FlipLedgerPolicy.coverScoreboardRows(List.of(failedRow)).isEmpty());
        ScoreboardLedger.Row stoppedRow = ScoreboardLedger.rows(List.of(
                lane("Stopped", "Stopped", "phone")), true).get(0);
        eq("Done", FlipLedgerPolicy.coverScoreboardRows(List.of(
                stoppedRow, flipRows.get(0))).get(0).model);
        check(FlipLedgerPolicy.coverScoreboardRows(List.of(stoppedRow)).isEmpty());
        eq("Link offline", FlipLedgerPolicy.coverBody(true,
                "Link offline", null, "Ready to ask", ""));
        eq("0 words · Not measured · Done\nMeasured answer", FlipLedgerPolicy.coverBody(true,
                "Link offline", flipRows.get(0), "Ready to ask", "Measured answer"));
        ScoreboardLedger.Row measured = ScoreboardLedger.rows(List.of(
                new NewspaperSummary.Lane("Measured", "answer", "Done", 1200L, 1200L,
                        true, 7, false, null, false, "phone")), true).get(0);
        eq("7 words · 1.2 s · Measured\nSaved answer", FlipLedgerPolicy.coverBody(true,
                "Link offline", measured, "Ready to ask", "Saved answer"));
        eq("Ready to ask", FlipLedgerPolicy.coverBody(false,
                "Link offline", null, "Ready to ask", ""));
        eq("Working · Working", FlipLedgerPolicy.coverBody(false, "offline",
                workingRow, "Connecting", ""));
        eq("Link offline", FlipLedgerPolicy.coverBody(true, "Link offline",
                workingRow, "Connecting", ""));
        DesignTokens.active = null;
        eq("—", rows.get(0).elapsedText());
        ScoreboardLedger.Row defaultRow = ScoreboardLedger.rows(List.of(
                lane("Default", "Done", "phone"))).get(0);
        eq("Default, phone, done, 0 words", defaultRow.accessibilityLabel);
        System.out.println("FlipLedgerPolicyTest: OK");
    }

    private static NewspaperSummary.Lane lane(String label, String state, String pane) {
        return new NewspaperSummary.Lane(label, "", state, null, null,
                true, 0, "Working".equals(state), null, false, pane);
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void eq(Object a, Object b) {
        if (!a.equals(b)) throw new AssertionError(a + " != " + b);
    }
}
