package os.opos.launcher;

import static os.opos.launcher.CodeCopyState.Kind.COPIED;
import static os.opos.launcher.CodeCopyState.Kind.COPY;
import static os.opos.launcher.CodeCopyState.Kind.DESCRIBE_NTH;
import static os.opos.launcher.CodeCopyState.Kind.DESCRIBE_ONE;
import static os.opos.launcher.CodeCopyState.Kind.NONE;
import static os.opos.launcher.CodeCopyState.Show.HIDE;
import static os.opos.launcher.CodeCopyState.Show.OFFER;
import static os.opos.launcher.CodeCopyState.Show.RESERVE;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class CodeCopyStateTest {
    public static void main(String[] args) {
        List<CodeBlocks.Part> parts = CodeBlocks.parts("Intro\n```\na\n```\n```\nb", true, true);
        expect(HIDE, CodeCopyState.showFor(parts.get(0), true));
        expect(HIDE, CodeCopyState.showFor(parts.get(0), false));
        expect(OFFER, CodeCopyState.showFor(parts.get(1), true));
        expect(HIDE, CodeCopyState.showFor(parts.get(1), false));
        expect(RESERVE, CodeCopyState.showFor(parts.get(2), true));
        expect(HIDE, CodeCopyState.showFor(parts.get(2), false));

        CodeCopyState state = new CodeCopyState();
        expect(HIDE, state.show());
        checkText(state.label(), COPY);
        checkText(state.description(), NONE);
        expect(null, state.copyText());
        expect(false, state.copied());
        expect(false, state.update(HIDE, "a", 0, 0));

        expect(true, state.update(RESERVE, "a", 0, 0));
        expect(RESERVE, state.show());
        expect(null, state.copyText());
        checkText(state.label(), COPY);
        checkText(state.description(), NONE);
        String text = "  print(1)\n  next()";
        expect(false, state.update(RESERVE, text, 0, 0));
        expect(true, state.update(OFFER, text, 1, 1));
        expect(OFFER, state.show());
        expect(text, state.copyText());
        checkText(state.label(), COPY);
        checkText(state.description(), DESCRIBE_ONE, "print(1)");
        expect(false, state.update(OFFER, text, 1, 1));
        expect(true, state.update(OFFER, text, 1, 3));
        checkText(state.description(), DESCRIBE_NTH, 1, 3, "print(1)");
        expect(true, state.update(OFFER, text, 2, 3));
        checkText(state.description(), DESCRIBE_NTH, 2, 3, "print(1)");

        state.afterCopy();
        expect(true, state.copied());
        checkText(state.label(), COPIED);
        checkText(state.description(), NONE);
        expect(text, state.copyText());
        expect(false, state.update(OFFER, text, 3, 3));
        expect(false, state.update(OFFER, text, 3, 4));
        expect(true, state.copied());
        expect(true, state.update(HIDE, text, 0, 4));
        expect(true, state.copied());
        expect(null, state.copyText());
        expect(true, state.update(OFFER, text, 3, 4));
        expect(true, state.copied());
        checkText(state.label(), COPIED);

        String changed = text + "\n  again()";
        expect(true, state.update(OFFER, changed, 3, 4));
        expect(false, state.copied());
        expect(changed, state.copyText());
        checkText(state.label(), COPY);
        checkText(state.description(), DESCRIBE_NTH, 3, 4, "print(1)");
        expect(true, state.update(OFFER, text, 3, 4));
        checkText(state.description(), DESCRIBE_NTH, 3, 4, "print(1)");

        state.afterCopy();
        state.afterRevert();
        expect(false, state.copied());
        checkText(state.label(), COPY);
        checkText(state.description(), DESCRIBE_NTH, 3, 4, "print(1)");
        state.afterCopy();
        state.afterFailure();
        expect(false, state.copied());
        checkText(state.label(), COPY);
        checkText(state.description(), DESCRIBE_NTH, 3, 4, "print(1)");
        expect(text, state.copyText());
        System.out.println("CodeCopyStateTest: OK");
    }

    private static void checkText(CodeCopyState.Text text, CodeCopyState.Kind kind, Object... args) {
        expect(kind, text.kind);
        expect(Arrays.asList(args), Arrays.asList(text.args));
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
