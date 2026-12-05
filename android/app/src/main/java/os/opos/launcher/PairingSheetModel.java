package os.opos.launcher;

/** Copy for a computer pairing request. */
final class PairingSheetModel {
    final String title;
    final String code;
    final String instruction;
    final String allow;
    final String notNow;

    private PairingSheetModel(String title, String code, String instruction,
                              String allow, String notNow) {
        this.title = title;
        this.code = code;
        this.instruction = instruction;
        this.allow = allow;
        this.notNow = notNow;
    }

    static PairingSheetModel create(String rawCode, String title, String instruction,
                                    String allow, String notNow) {
        return new PairingSheetModel(title, PairingPrompt.formatCode(rawCode), instruction, allow, notNow);
    }
}
