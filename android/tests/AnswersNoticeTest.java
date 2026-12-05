package os.opos.launcher;

/** The notice panel's text resource for each kind. */
final class AnswersNoticeTest {
    public static void main(String[] args) throws Exception {
        if (AnswersNotice.text("unreadable") != R.string.answer_store_unreadable
                || AnswersNotice.text("damaged") != R.string.answer_store_damaged
                || AnswersNotice.text(null) != 0
                || AnswersNotice.text("") != 0
                || AnswersNotice.text("other") != 0) {
            throw new AssertionError("notice text mapping");
        }
        String check = TestStrings.string("answer_store_check");
        if (!check.equals("Check saved answers again") || check.contains("PC") || check.contains("flavor")) {
            throw new AssertionError("check button text: " + check);
        }
        String still = TestStrings.string("answer_store_still_blocked");
        if (!still.equals("Checked again. New questions to computer models are still blocked.")) {
            throw new AssertionError("still-blocked text: " + still);
        }
        System.out.println("AnswersNoticeTest: OK");
    }
}
