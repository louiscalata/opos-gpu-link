package os.opos.launcher;

public final class ComposerDraftSyncTest {
    public static void main(String[] args) {
        check(ComposerDraftSync.shouldCopyEditorToPrompt(true, "What is ", ""));
        check(!ComposerDraftSync.shouldCopyEditorToPrompt(false, "draft", ""));
        check(!ComposerDraftSync.shouldCopyEditorToPrompt(true, "same", "same"));
        check(!ComposerDraftSync.shouldCopyPromptToEditor(true, true,
                "What is MLX?", "What is MLX?"));
        check(!ComposerDraftSync.shouldCopyPromptToEditor(true, true,
                "What is MLX?", "What is "));
        check(ComposerDraftSync.shouldCopyPromptToEditor(true, false,
                "restored draft", "stale editor"));
        check(!ComposerDraftSync.shouldCopyPromptToEditor(false, false, "draft", ""));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Composer draft sync decision");
    }
}
