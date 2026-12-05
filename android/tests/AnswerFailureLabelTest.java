package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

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

        Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                Files.newInputStream(Path.of("app/src/main/res/values/strings.xml")));
        equal("Stopped early. Here is what it wrote.", string(strings, "phone_failed_partial"));
        equal("Stopped early. Here is what it sent.", string(strings, "gpu_failed_partial"));
        equal("Could not finish on this phone. Try again.", string(strings, "phone_failed"));
        equal("Could not finish on the computer. Try again.", string(strings, "gpu_failed"));
        equal("Paused. Resumes when the computer is back.", string(strings, "gpu_paused"));
        String interruption = string(strings, "gpu_interrupted");
        equal("Interrupted. Tap Retry to ask again.", interruption);
        equal(UiPalette.Tone.PAUSED, UiPalette.tone(interruption));
        checkPauseChrome(strings);
        equal("Use Retry to restart", string(strings, "lane_resume_prompt"));
        equal("Could not read answer · Retry", string(strings, "answer_garbled"));
        // These two stay neutral for every computer: a legacy Mac label such as "M5 Pro PC"
        // classifies as PC, so the template must never be able to put "PC" on a Mac's card.
        String legacyNoun = ComputerWords.noun("M5 Pro PC");
        equal(ComputerWords.PC, legacyNoun);
        String computerWord = "(?s).*\\b(PC|Mac|MacBook)\\b.*";
        // The check catches the bug it guards against: a "PC" template shown for the legacy label.
        if (!ComputerWords.apply("Resumes when the PC is back.", legacyNoun).matches(computerWord))
            throw new AssertionError("computer-word check must flag a PC template");
        for (String name : new String[] {"gpu_failed", "gpu_paused"}) {
            String raw = string(strings, name);
            for (String noun : new String[] {
                    ComputerWords.COMPUTER, "MacBook", "Mac", ComputerWords.PC, legacyNoun}) {
                String shown = ComputerWords.apply(raw, noun);
                equal(raw, shown);
                if (shown.matches(computerWord))
                    throw new AssertionError(name + " must stay neutral but read: " + shown);
            }
        }
        equal("Connect the computer by USB-C. If the 6-digit codes match, tap Allow on the phone.",
                string(strings, "info_replace_pc_steps"));
        // The page-level Retry shows for an expired answer ID, so the message names its label.
        equal("No answer appeared. Tap " + string(strings, "lane_retry") + ".",
                string(strings, "answer_id_missing"));
        equal("No answer appeared.", string(strings, "answer_id_missing_no_retry"));
        System.out.println("AnswerFailureLabelTest: OK");
    }

    private static void checkPauseChrome(Document strings) {
        boolean interrupted = PcPausePolicy.interrupted("gpu", "paused", "interrupted");
        boolean resumable = PcPausePolicy.interrupted("gpu", "paused", "");
        for (boolean cable : new boolean[] {true, false}) {
            equal("Interrupted. Tap Retry to ask again.",
                    pauseHeader(strings, cable, interrupted, false, false));
            equal("", pauseBanner(cable, false));
        }
        equal("Paused. Resumes when the computer is back.",
                pauseHeader(strings, true, resumable, true, true));
        equal("", pauseBanner(true, true));
        equal("Paused · plug the cable back in",
                pauseHeader(strings, false, resumable, true, true));
        equal("Cable out. Computer answer paused. Plug the cable back in with the companion "
                + "running. The rest of the answer may differ.", pauseBanner(false, true));
        checkMixedPauseChrome(strings);
    }

    private static void checkMixedPauseChrome(Document strings) {
        boolean interrupted = PcPausePolicy.interrupted("g1", "paused", "interrupted");
        equal("Paused · plug the cable back in",
                pauseHeader(strings, false, interrupted, true, true));
        equal("Paused. Resumes when the computer is back.",
                pauseHeader(strings, true, interrupted, true, true));
        equal("Cable out. Computer answer paused. Plug the cable back in with the companion "
                + "running. The rest of the answer may differ.", pauseBanner(false, true));
        equal(R.string.lane_resume_prompt,
                PcPausePolicy.recoveryPrompt("g1", "paused", "interrupted", false));
        equal(R.string.lane_reconnect_prompt,
                PcPausePolicy.recoveryPrompt("g2", "paused", "", false));
    }

    private static String pauseHeader(Document strings, boolean cable, boolean interrupted,
            boolean resumableWork, boolean showResumablePause) {
        int id = PcPausePolicy.header(cable, interrupted, resumableWork, showResumablePause);
        String name = switch (id) {
            case R.string.gpu_interrupted -> "gpu_interrupted";
            case R.string.gpu_paused -> "gpu_paused";
            case R.string.paused_plug_cable -> "paused_plug_cable";
            case R.string.info_usb_disconnected -> "info_usb_disconnected";
            default -> throw new AssertionError("Unexpected header resource: " + id);
        };
        return ComputerWords.apply(string(strings, name), ComputerWords.COMPUTER);
    }

    private static String pauseBanner(boolean cable, boolean resumableWork) {
        return LinkBanner.showBanner(cable, resumableWork)
                ? LinkBanner.description(ComputerWords.COMPUTER) : "";
    }

    private static String string(Document document, String name) {
        NodeList nodes = document.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (name.equals(element.getAttribute("name"))) return element.getTextContent();
        }
        throw new AssertionError("Missing string resource: " + name);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but got " + actual);
        }
    }
}
