package os.opos.launcher;

import android.content.ClipboardManager;
import android.content.Context;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

public final class AnswerBlocksCopyTest {
    public static void main(String[] args) {
        ClipboardManager clipboard = new ClipboardManager();
        Context context = new Context() {
            @Override public <T> T getSystemService(Class<T> service) {
                return service == ClipboardManager.class ? service.cast(clipboard) : null;
            }
        };
        AnswerBlocksView blocks = new AnswerBlocksView(context, () -> new TextView(context),
                () -> new Button(context), (view, raw, provisional, start) -> true,
                message -> { throw new AssertionError(message); }, 8);
        String first = "\r\n  first();\r\n\t ";
        String second = " \nsecond();\n";
        String raw = "Intro\n```\r\n" + first + "\r\n```\n~~~\n" + second + "\n~~~\nEnd";
        blocks.update(raw, false, false, true);
        ViewGroup content = (ViewGroup) blocks.view();
        Button firstButton = (Button) content.getChildAt(1);
        Button secondButton = (Button) content.getChildAt(3);
        checkCopy(secondButton, clipboard, second);
        checkCopy(firstButton, clipboard, first);

        blocks.update(raw.replace("second();", "changed();"), false, false, true);
        checkCopy(secondButton, clipboard, second.replace("second();", "changed();"));
        checkCopy(firstButton, clipboard, first);
    }

    private static void checkCopy(Button button, ClipboardManager clipboard, String expected) {
        if (!button.isShown() || !button.performClick() || clipboard.getPrimaryClip() == null) {
            throw new AssertionError("Copy button did not write a clip");
        }
        CharSequence actual = clipboard.getPrimaryClip().getItemAt(0).getText();
        if (!expected.contentEquals(actual)) {
            throw new AssertionError("Expected clipboard [" + expected + "], got [" + actual + "]");
        }
    }
}
