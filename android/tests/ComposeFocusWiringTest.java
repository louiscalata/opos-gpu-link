package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit of editor wiring; TalkBack and the keyboard still need an installed phone check. */
public final class ComposeFocusWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));

        // The keyboard Send key goes only through the send path, never to Stop.
        String keys = between(source, "focusEditor.setOnEditorActionListener(",
                "focusEditor.addTextChangedListener(");
        require(keys, "focusSendQuestion()");
        forbid(keys, "focusPrimaryAction()");
        forbid(keys, "stopAnswers()");
        String send = between(source, "private void focusSendQuestion()",
                "private void copyFocusTextToPrompt()");
        require(send, "askModels()");
        require(send, "R.string.compose_not_sent");
        forbid(send, "stopAnswers()");

        // One writer decides whether TalkBack sees the page.
        int writers = count(source, "screen.setImportantForAccessibility(");
        if (writers != 1) throw new AssertionError("Page accessibility writers: " + writers);
        String apply = between(source, "private void applyPageAccessibility()", "\n    }\n");
        require(apply, "screen.setImportantForAccessibility(");
        require(apply, "composeFocus.hidesPage(pairingShowing())");

        // After Close, TalkBack's cursor moves to the ask field; never over a pairing request.
        String finish = between(source, "private void finishComposeFocus()",
                "private void runFocusMotion(");
        require(finish, "composeFocus.announcesAskField(pairingShowing())");
        require(finish, "AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS");
        forbid(finish, "TYPE_VIEW_FOCUSED");

        // One draft: editor edits land in the card field at once, card-field changes show in
        // the open editor, and an acknowledged Send keeps the editor's keyboard up.
        String editorWatch = between(source, "focusEditor.addTextChangedListener(",
                "focusLabel.setLabelFor(");
        require(editorWatch, "copyFocusTextToPrompt()");
        String promptWatch = between(source, "prompt.addTextChangedListener(",
                "makePromptOpenFocus();");
        require(promptWatch, "syncPromptToFocusEditor()");
        String clear = between(source, "private void clearDraftIfUntouched(",
                "private void rememberStarts(");
        require(clear, "if (!composeFocus.editing()) hideKeyboard();");

        // Close / Send always fit: the text area's bounds come from measured chrome.
        String layout = between(source, "private void layoutFocusCard()",
                "private void syncFocusButtons()");
        require(layout, "focusChromePx(");
        require(layout, "setMinHeight(editorMin)");
        System.out.println("ComposeFocusWiringTest: OK");
    }

    private static int count(String source, String needle) {
        int n = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) n++;
        return n;
    }

    private static String between(String source, String start, String end) {
        int from = source.indexOf(start);
        int to = source.indexOf(end, from + start.length());
        if (from < 0 || to < 0) throw new AssertionError("Method boundary missing: " + start);
        return source.substring(from, to);
    }

    private static void require(String text, String needle) {
        if (!text.contains(needle)) throw new AssertionError("Missing: " + needle);
    }

    private static void forbid(String text, String needle) {
        if (text.contains(needle)) throw new AssertionError("Unexpected: " + needle);
    }
}
