package os.opos.launcher;

import static os.opos.launcher.CodeCopyState.Kind.COPIED;
import static os.opos.launcher.CodeCopyState.Kind.COPY;
import static os.opos.launcher.CodeCopyState.Kind.COPY_MANY;
import static os.opos.launcher.CodeCopyState.Kind.DESCRIBE_MANY;
import static os.opos.launcher.CodeCopyState.Kind.DESCRIBE_ONE;
import static os.opos.launcher.CodeCopyState.Kind.HIDDEN;
import static os.opos.launcher.CodeCopyState.Tap.CHOOSE;
import static os.opos.launcher.CodeCopyState.Tap.IGNORE;

import java.util.Objects;

public final class CodeCopyStateTest {
    private static final CodeBlocks.Result NONE = CodeBlocks.read("Use `x` here.", false, false);
    private static final CodeBlocks.Result ONE =
            CodeBlocks.read("Here:\n```python\nprint(1)\n```\nDone", false, false);
    private static final CodeBlocks.Result TWO =
            CodeBlocks.read("A:\n```\none\n```\nB:\n```js\ntwo()\n```\nC", false, false);
    private static final CodeBlocks.Result ONE_PLUS_OPEN =
            CodeBlocks.read("A\n```\none\n```\nB\n```\ntw", true, true);

    public static void main(String[] args) {
        checkText(NONE, false, HIDDEN, null, CodeCopyState.Kind.NONE, null);
        checkText(ONE, false, COPY, null, DESCRIBE_ONE, "print(1)");
        checkText(TWO, false, COPY_MANY, 2, DESCRIBE_MANY, 2);
        checkText(ONE_PLUS_OPEN, false, COPY, null, DESCRIBE_ONE, "one");
        checkText(ONE, true, COPIED, null, CodeCopyState.Kind.NONE, null);
        checkText(CodeBlocks.read("```\n  a()\nb()\n```", false, false),
                false, COPY, null, DESCRIBE_ONE, "a()");
        checkText(CodeBlocks.Result.NONE, true, HIDDEN, null, CodeCopyState.Kind.NONE, null);

        CodeCopyState state = new CodeCopyState();
        expect(CodeBlocks.Result.NONE, state.blocks());
        expect(false, state.onBlocksChanged(NONE));
        expect(IGNORE, state.tap(false));
        expect(true, state.onBlocksChanged(ONE));
        expect(CodeCopyState.Tap.COPY, state.tap(false));
        expect("print(1)", state.copyText());

        state.onBlocksChanged(TWO);
        expect(CHOOSE, state.tap(false));
        expect(IGNORE, state.tap(true));
        expect("two()", state.pick(1));
        expect(null, state.pick(0));
        expect(CHOOSE, state.tap(false));
        expect(null, state.pick(2));
        expect(null, state.pick(0));
        expect(CHOOSE, state.tap(false));
        state.onBlocksChanged(ONE);
        expect(null, state.pick(0));
        state.onBlocksChanged(ONE_PLUS_OPEN);
        expect(CHOOSE, state.tap(false));
        expect("one", state.pick(0));

        state.onBlocksChanged(ONE);
        expect(false, state.onBlocksChanged(CodeBlocks.read("```\nprint(1)\n```", false, false)));
        expect(ONE, state.blocks());
        state.afterCopy();
        state.afterCopy();
        expect(true, state.copied());
        state.afterRevert();
        expect(false, state.copied());
        state.afterCopy();
        state.afterFailure();
        expect(false, state.copied());
        state.afterCopy();
        expect(true, state.onBlocksChanged(CodeBlocks.read("```\ny\n```", false, false)));
        expect(true, state.copied());
        expect(true, state.onBlocksChanged(TWO));
        expect(false, state.copied());
        expect(CHOOSE, state.tap(false));
        expect(null, state.pick(-1));
        expect(CHOOSE, state.tap(false));
        state.onBlocksChanged(ONE);
        state.onBlocksChanged(TWO);
        expect(null, state.pick(0));
        System.out.println("CodeCopyStateTest: OK");
    }

    private static void checkText(CodeBlocks.Result result, boolean copied,
                                  CodeCopyState.Kind label, Object labelArg,
                                  CodeCopyState.Kind description, Object descriptionArg) {
        CodeCopyState.Text labelText = CodeCopyState.label(result, copied);
        expect(label, labelText.kind);
        expect(labelArg, labelText.arg);
        CodeCopyState.Text descriptionText = CodeCopyState.description(result, copied);
        expect(description, descriptionText.kind);
        expect(descriptionArg, descriptionText.arg);
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
