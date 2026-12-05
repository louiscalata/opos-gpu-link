package os.opos.launcher;

/** Copy for a computer pairing request. */
final class PairingSheetModel {
    final String title;
    final String code;
    final String instruction;
    final String notice;
    final String allow;
    final String notNow;

    private PairingSheetModel(String title, String code, String instruction, String notice,
                              String allow, String notNow) {
        this.title = title;
        this.code = code;
        this.instruction = instruction;
        this.notice = notice;
        this.allow = allow;
        this.notNow = notNow;
    }

    /** `notice` tells the user what an allowed computer can see and keep; it is always shown. */
    static PairingSheetModel create(String rawCode, String title, String instruction, String notice,
                                    String allow, String notNow) {
        return new PairingSheetModel(title, PairingPrompt.formatCode(rawCode), instruction, notice,
                allow, notNow);
    }
}
