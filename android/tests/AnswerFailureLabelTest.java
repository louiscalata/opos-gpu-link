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
        String activity = Files.readString(
                Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        if (!activity.contains("return failedForQuestion(pane, answer) || missingIdExpired(pane);"))
            throw new AssertionError("the page-level Retry must show when no answer ID appeared");
        if (activity.contains("R.string.answer_id_missing"))
            throw new AssertionError("Tap Retry must follow the lanes the page-level Retry covers");
        int toggled = activity.indexOf("getString(R.string.model_selection_next_question));");
        int shown = activity.indexOf("showAskError();", toggled);
        int cards = activity.indexOf("renderAnswers();", shown);
        int buttons = activity.indexOf("updateButtons();", toggled);
        if (toggled < 0 || shown < 0 || cards < 0 || cards > buttons)
            throw new AssertionError("a lane toggle must refresh the messages with the Retry button");
        System.out.println("AnswerFailureLabelTest: OK");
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
