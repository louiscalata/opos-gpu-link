package os.opos.launcher;

/** Null-safe view selection for the composer on both page layouts. */
final class ComposerViews {
    final boolean showComposer;
    final boolean showPrompt;
    final boolean hideQuestionLabel;

    private ComposerViews(boolean showComposer, boolean showPrompt, boolean hideQuestionLabel) {
        this.showComposer = showComposer;
        this.showPrompt = showPrompt;
        this.hideQuestionLabel = hideQuestionLabel;
    }

    static ComposerViews of(Object composer, Object prompt, Object questionLabel) {
        return new ComposerViews(composer != null, prompt != null, questionLabel != null);
    }
}
