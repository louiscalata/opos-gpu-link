package os.opos.launcher;

public final class ComposerViewsTest {
    public static void main(String[] args) {
        Object composer = new Object();
        Object prompt = new Object();
        Object questionLabel = new Object();
        ComposerViews views = ComposerViews.of(composer, prompt, questionLabel);
        if (!views.showComposer || !views.showPrompt || !views.hideQuestionLabel) {
            throw new AssertionError("composer views were not retained");
        }
        ComposerViews redesigned = ComposerViews.of(composer, prompt, null);
        if (!redesigned.showComposer || !redesigned.showPrompt
                || redesigned.hideQuestionLabel) {
            throw new AssertionError("missing optional question label was not preserved");
        }
        ComposerViews missing = ComposerViews.of(null, null, null);
        if (missing.showComposer || missing.showPrompt || missing.hideQuestionLabel) {
            throw new AssertionError("missing views should remain safely absent");
        }
    }
}
