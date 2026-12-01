package os.opos.launcher;

/** Copy and fit decisions for a computer pairing request. */
final class PairingSheetModel {
    static final int COVER_WIDTH_DP = 374;
    static final int COVER_HEIGHT_DP = 360;
    static final int COVER_CODE_SP = 34;
    static final int INNER_CODE_SP = 48;

    final String title;
    final String code;
    final String instruction;
    final String allow;
    final String notNow;
    final boolean coverFit;

    private PairingSheetModel(String title, String code, String instruction,
                              String allow, String notNow, boolean coverFit) {
        this.title = title;
        this.code = code;
        this.instruction = instruction;
        this.allow = allow;
        this.notNow = notNow;
        this.coverFit = coverFit;
    }

    static PairingSheetModel create(String computer, String rawCode, int widthDp,
                                    int heightDp, float fontScale) {
        String name = computer == null || computer.trim().isEmpty()
                ? "computer" : computer.trim();
        return create(computer, rawCode, widthDp, heightDp, fontScale,
                "Pair with " + name + "?", "Check that the same code is on the computer",
                "Allow", "Not now");
    }

    static PairingSheetModel create(String computer, String rawCode, int widthDp,
                                    int heightDp, float fontScale, String title,
                                    String instruction, String allow, String notNow) {
        String name = computer == null || computer.trim().isEmpty()
                ? "computer" : computer.trim();
        boolean cover = widthDp > 0 && heightDp > 0
                && Math.max(widthDp, heightDp) <= 600;
        int codeSp = cover ? COVER_CODE_SP : INNER_CODE_SP;
        String code = PairingPrompt.formatCode(rawCode);
        boolean fits = cover && fitsCover(widthDp, heightDp, fontScale, codeSp,
                code, name);
        return new PairingSheetModel(title, code, instruction, allow, notNow, fits);
    }

    static boolean fitsCover(int widthDp, int heightDp, float fontScale, int codeSp,
                             String code, String computer) {
        if (widthDp < 300 || heightDp < 300 || fontScale <= 0f) return false;
        String name = computer == null ? "computer" : computer;
        String grouped = PairingPrompt.formatCode(code);
        double titleWidth = ("Pair with " + name + "?").length() * 7.6 * fontScale;
        double codeWidth = grouped.length() * codeSp * 0.62 * fontScale;
        int actionsHeight = 48;
        int estimatedContent = (int) Math.ceil((12 + codeSp * 1.0 + 28 + actionsHeight + 12)
                * fontScale);
        return titleWidth <= widthDp - 32 && codeWidth <= widthDp - 32
                && estimatedContent <= heightDp - 24;
    }
}
