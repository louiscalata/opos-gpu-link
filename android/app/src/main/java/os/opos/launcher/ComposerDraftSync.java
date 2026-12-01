package os.opos.launcher;

/** Keeps the expanded editor and card draft in sync without rewriting the active IME buffer. */
final class ComposerDraftSync {
    private ComposerDraftSync() {}

    static boolean shouldCopyEditorToPrompt(boolean editing, String editor, String prompt) {
        return editing && !editor.equals(prompt);
    }

    static boolean shouldCopyPromptToEditor(boolean editing, boolean composing,
                                            String prompt, String editor) {
        return editing && !composing && !prompt.equals(editor);
    }
}
