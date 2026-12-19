package os.opos.launcher;

/** Host-side checks for both failed panes with and without partial text. */
public final class AnswerFailureLabelTest {
    public static void main(String[] args) throws Exception {
        equal(R.string.phone_failed_partial, AnswerFailureLabel.resource(false, "partial"));
        equal(R.string.gpu_failed_partial, AnswerFailureLabel.resource(true, "partial"));
        equal(R.string.phone_failed, AnswerFailureLabel.resource(false, ""));
        equal(R.string.gpu_failed, AnswerFailureLabel.resource(true, ""));
        equal(R.string.phone_failed, AnswerFailureLabel.resource(false, null));
        equal(R.string.gpu_failed, AnswerFailureLabel.resource(true, null));
        equal(R.string.phone_failed, AnswerFailureLabel.resource(false, " \n "));
        equal(R.string.gpu_failed, AnswerFailureLabel.resource(true, " \n "));
        equal(R.string.answer_garbled, AnswerFailureLabel.resource(false, "partial", "garbled"));
        equal(R.string.answer_garbled, AnswerFailureLabel.resource(true, "", "garbled"));
        equal(R.string.answer_garbled, AnswerFailureLabel.resource(false, null, "garbled"));
        equal(R.string.gpu_failed_partial,
                AnswerFailureLabel.resource(true, "partial", "stream_error"));

        equal("Stopped early. Here is what it wrote.", TestStrings.string("phone_failed_partial"));
        equal("Stopped early. Here is what it sent.", TestStrings.string("gpu_failed_partial"));
        equal("Could not finish on this phone. Try again.", TestStrings.string("phone_failed"));
        equal("Could not finish on the computer. Try again.", TestStrings.string("gpu_failed"));
        equal("Paused. Resumes when the computer is back.", TestStrings.string("gpu_paused"));
        equal("Could not read answer · Retry", TestStrings.string("answer_garbled"));
        // These two stay neutral for every computer: a legacy Mac label such as "M5 Pro PC"
        // classifies as PC, so the template must never be able to put "PC" on a Mac's card.
        String legacyNoun = ComputerWords.noun("M5 Pro PC");
        equal(ComputerWords.PC, legacyNoun);
        String computerWord = "(?s).*\\b(PC|Mac|MacBook)\\b.*";
        // The check catches the bug it guards against: a "PC" template shown for the legacy label.
        if (!ComputerWords.apply("Resumes when the PC is back.", legacyNoun).matches(computerWord))
            throw new AssertionError("computer-word check must flag a PC template");
        for (String name : new String[] {"gpu_failed", "gpu_paused"}) {
            String raw = TestStrings.string(name);
            for (String noun : new String[] {
                    ComputerWords.COMPUTER, "MacBook", "Mac", ComputerWords.PC, legacyNoun}) {
                String shown = ComputerWords.apply(raw, noun);
                equal(raw, shown);
                if (shown.matches(computerWord))
                    throw new AssertionError(name + " must stay neutral but read: " + shown);
            }
        }
        equal("Connect the computer by USB-C. If the 6-digit codes match, tap Allow on the phone.",
                TestStrings.string("info_replace_pc_steps"));
        // The page-level Retry shows for an expired answer ID, so the message names its label.
        equal("No answer appeared. Tap " + TestStrings.string("lane_retry") + ".",
                TestStrings.string("answer_id_missing"));
        equal("No answer appeared.", TestStrings.string("answer_id_missing_no_retry"));
        System.out.println("AnswerFailureLabelTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but got " + actual);
        }
    }
}
