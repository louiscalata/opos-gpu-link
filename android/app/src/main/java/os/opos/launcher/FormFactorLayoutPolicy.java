package os.opos.launcher;

/** Pure layout and typography budgets for compact, cover, and foldable two-pane windows. */
final class FormFactorLayoutPolicy {
    enum Layout { COVER_LEDGER, CANDYBAR_FRONT_PAGE, TWO_PANE }

    static final class Result {
        final Layout layout;
        final int rowBudget;
        final int bodyTextSp;
        final int ledgerWidthDp;
        final int foldGutterDp;
        final int availableHeightDp;

        private Result(Layout layout, int rowBudget, int bodyTextSp, int ledgerWidthDp,
                       int foldGutterDp, int availableHeightDp) {
            this.layout = layout;
            this.rowBudget = rowBudget;
            this.bodyTextSp = bodyTextSp;
            this.ledgerWidthDp = ledgerWidthDp;
            this.foldGutterDp = foldGutterDp;
            this.availableHeightDp = availableHeightDp;
        }
    }

    private FormFactorLayoutPolicy() {}

    static Result resolve(DeviceProfile profile, int availableHeightDp) {
        int widthDp = profile.widthDp;
        if (widthDp <= 0 || availableHeightDp <= 0) {
            return new Result(Layout.CANDYBAR_FRONT_PAGE, 1, 14, 0, 0,
                    Math.max(0, availableHeightDp));
        }
        float scale = profile.window.fontScale();
        int height = availableHeightDp;
        if (profile.kind == DeviceProfile.Kind.FOLD8_INNER) {
            int gutter = 32;
            int ledger = clamp(widthDp / 3, 300, 360);
            int rows = Math.max(1, (int) ((height - 220) / (52 * scale)));
            return new Result(Layout.TWO_PANE, rows, Math.max(14, Math.round(16 * scale)),
                    ledger, gutter, height);
        }
        if (profile.kind == DeviceProfile.Kind.FOLD8_OUTER) {
            int rows = Math.max(1, (int) ((height - 260) / (56 * scale)));
            return new Result(Layout.CANDYBAR_FRONT_PAGE, rows,
                    Math.max(14, Math.round(16 * scale)), Math.min(280, widthDp - 32), 0, height);
        }
        if (profile.kind == DeviceProfile.Kind.FLIP6_COVER) {
            int rows = Math.max(1, (int) ((height - 240) / (54 * scale)));
            return new Result(Layout.COVER_LEDGER, rows, Math.max(14, Math.round(16 * scale)),
                    Math.min(260, widthDp - 32), 0, height);
        }
        if (WindowSizeClass.widthOf(widthDp) != WindowSizeClass.Size.COMPACT) {
            return new Result(Layout.TWO_PANE, Math.max(1, (int) ((height - 220) / (52 * scale))),
                    Math.max(14, Math.round(16 * scale)), 0, 0, height);
        }
        int ledgerWidthDp = profile.kind == DeviceProfile.Kind.FLIP6_INNER
                ? 0 : Math.max(0, widthDp - 32);
        return new Result(Layout.CANDYBAR_FRONT_PAGE,
                Math.max(1, (int) ((height - 260) / (56 * scale))),
                Math.max(14, Math.round(16 * scale)), ledgerWidthDp, 0, height);
    }

    static CoverScreenPolicy.Mode pageMode(DeviceProfile profile) {
        return switch (profile.kind) {
            case FLIP6_COVER -> CoverScreenPolicy.Mode.COVER;
            case FOLD8_OUTER -> CoverScreenPolicy.Mode.COMPACT;
            case FOLD8_INNER -> CoverScreenPolicy.Mode.WIDE;
            case GENERIC, FLIP6_INNER -> CoverScreenPolicy.frontPageMode(profile.widthDp, profile.heightDp);
        };
    }

    static boolean flipLedgerCover(DeviceProfile profile) {
        return flipLedgerCover(profile.kind);
    }

    static boolean flipLedgerInner(DeviceProfile profile) {
        return flipLedgerInner(profile.kind);
    }

    static boolean flipLedgerCover(DeviceProfile.Kind kind) {
        return DesignTokens.active != null && kind == DeviceProfile.Kind.FLIP6_COVER;
    }

    static boolean flipLedgerInner(DeviceProfile.Kind kind) {
        return DesignTokens.active != null && kind == DeviceProfile.Kind.FLIP6_INNER;
    }

    static boolean foldSplit(DeviceProfile.Kind kind, Layout layout) {
        return kind == DeviceProfile.Kind.FOLD8_INNER && layout == Layout.TWO_PANE;
    }

    static int answerColumns(DeviceProfile.Kind kind, Layout layout, int widthDp,
                             boolean cover, int laneCount) {
        if (foldSplit(kind, layout) && DesignTokens.active != null) {
            return DesignTokens.active.foldAnswerColumns;
        }
        if (kind == DeviceProfile.Kind.FOLD8_INNER || kind == DeviceProfile.Kind.FOLD8_OUTER) return 1;
        return DeviceLayoutPolicy.columns(widthDp, cover, laneCount);
    }

    record FoldWidths(int split, int ledger, int gutter, int ledgerContent) {}

    static FoldWidths foldWidths(int specSize, boolean bounded, int padding, int gutter, int ledgerCap) {
        return foldWidths(specSize, bounded, padding, gutter, ledgerCap, false);
    }

    /** With {@code tightLedger} the ledger keeps only its capped content width and answers take the rest. */
    static FoldWidths foldWidths(int specSize, boolean bounded, int padding, int gutter, int ledgerCap,
                                 boolean tightLedger) {
        int split = bounded ? specSize : 2 * ledgerCap + gutter + padding;
        int width = Math.max(0, split - padding);
        int gap = Math.min(width, gutter);
        int ledger = width / 2 - gap / 2;
        if (tightLedger) ledger = Math.min(ledger, ledgerCap);
        return new FoldWidths(split, ledger, gap, Math.min(ledger, ledgerCap));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
