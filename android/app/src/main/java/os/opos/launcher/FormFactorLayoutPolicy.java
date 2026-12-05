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

    static Result resolve(DeviceProfile profile, int widthDp, int heightDp, float fontScale) {
        if (profile == null || widthDp <= 0 || heightDp <= 0) {
            return new Result(Layout.COVER_LEDGER, 1, 14, 0, 0, Math.max(0, heightDp));
        }
        float scale = Math.max(0.8f, Math.min(fontScale, 1.5f));
        int height = Math.max(0, heightDp);
        if (profile.kind == DeviceProfile.Kind.FOLD8_INNER) {
            int gutter = 32;
            int ledger = clamp(widthDp / 3, 300, 360);
            int rows = Math.max(1, (int) ((height - 220) / (52 * scale)));
            return new Result(Layout.TWO_PANE, rows, Math.max(14, Math.round(16 * scale)),
                    ledger, gutter, height);
        }
        if (profile.kind == DeviceProfile.Kind.DUO_PANEL && DesignTokens.active != null) {
            int rows = Math.max(1, (int) ((height - 260) / (56 * scale)));
            return new Result(Layout.CANDYBAR_FRONT_PAGE, rows,
                    Math.max(14, Math.round(16 * scale)), Math.min(280, widthDp - 32), 0, height);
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
        if (profile.kind == DeviceProfile.Kind.FLIP6_INNER) {
            int rows = Math.max(1, (int) ((height - 260) / (56 * scale)));
            return new Result(Layout.CANDYBAR_FRONT_PAGE, rows,
                    Math.max(14, Math.round(16 * scale)), 0, 0, height);
        }
        if (widthDp >= 600) {
            int gutter = Math.max(24, Math.min(40, widthDp / 32));
            int ledger = clamp(widthDp / 3, 300, 360);
            return new Result(Layout.TWO_PANE, Math.max(1, (int) ((height - 220) / (52 * scale))),
                    Math.max(14, Math.round(16 * scale)), ledger, gutter, height);
        }
        return new Result(Layout.COVER_LEDGER,
                Math.max(1, (int) ((height - 260) / (56 * scale))),
                Math.max(14, Math.round(16 * scale)), Math.max(0, widthDp - 32), 0, height);
    }

    static CoverScreenPolicy.Mode pageMode(DeviceProfile profile, Result result, int displayId) {
        if (profile.kind == DeviceProfile.Kind.DUO_PANEL && DesignTokens.active != null) {
            return CoverScreenPolicy.Mode.COMPACT;
        }
        if (profile.kind == DeviceProfile.Kind.GENERIC
                || profile.kind == DeviceProfile.Kind.FLIP6_INNER) {
            return CoverScreenPolicy.select(profile.widthDp, profile.heightDp, displayId);
        }
        return switch (result.layout) {
            case COVER_LEDGER -> CoverScreenPolicy.Mode.COVER;
            case CANDYBAR_FRONT_PAGE -> CoverScreenPolicy.Mode.COMPACT;
            case TWO_PANE -> CoverScreenPolicy.Mode.WIDE;
        };
    }

    static int answerColumns(DeviceProfile.Kind panel, boolean foldFrontPage, boolean foldSplit,
                             int widthDp, boolean cover, int laneCount) {
        if (foldSplit && DesignTokens.active != null) return DesignTokens.active.foldAnswerColumns;
        if (panel == DeviceProfile.Kind.DUO_PANEL && DesignTokens.active != null) {
            // The Duo page stays in one pane; its content uses two answer columns at 600 dp.
            return DeviceLayoutPolicy.columns(widthDp, cover, laneCount);
        }
        return foldFrontPage ? 1 : DeviceLayoutPolicy.columns(widthDp, cover, laneCount);
    }

    static boolean answerColumnHeadings(DeviceProfile.Kind panel, int columns) {
        return columns == 2 && DesignTokens.active != null
                && (panel == DeviceProfile.Kind.DUO_PANEL
                    || panel == DeviceProfile.Kind.FOLD8_INNER
                    || panel == DeviceProfile.Kind.FOLD8_OUTER);
    }

    static boolean refreshForResultsResize(int width, int oldWidth, int height, int oldHeight) {
        return height != oldHeight || DesignTokens.active != null && width != oldWidth;
    }

    static int answerGapDp(int index) {
        return DesignTokens.active != null ? (index == 0 ? 0 : Space.S) : LaneCardLayout.gapDp(index);
    }

    record FoldWidths(int split, int ledger, int gutter, int ledgerContent) {}

    static FoldWidths defaultFoldWidths(int start, int width, int gutter, int ledgerCap,
                                        int creaseLeft, int creaseRight, int creaseHeight) {
        int center = start + width / 2;
        int creaseWidth = creaseRight - creaseLeft;
        int creaseCenter = creaseLeft + creaseWidth / 2;
        if (creaseHeight > creaseWidth && creaseCenter > start && creaseCenter < start + width) {
            center = creaseCenter;
            gutter = Math.max(gutter, creaseWidth);
        }
        int left = Math.max(0, center - start - gutter / 2);
        return new FoldWidths(width, left, gutter, Math.min(left, ledgerCap));
    }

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
