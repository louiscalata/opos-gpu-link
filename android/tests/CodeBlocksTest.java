package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class CodeBlocksTest {
    private static final String ONE = "Here:\n```python\nprint(1)\n```\nDone";
    private static final String TWO = "A:\n```\none\n```\nB:\n```js\ntwo()\n```\nC";
    private static final String WIDE = "````md\n**bold** # not heading\n```\ninner\n```\n````\nafter";
    private static final String WIDE_BODY = "**bold** # not heading\n```\ninner\n```";

    public static void main(String[] args) {
        for (boolean arriving : new boolean[] {false, true}) {
            check(ONE, arriving, false, "print(1)");
            check(ONE.replace('`', '~'), arriving, false, "print(1)");
        }
        check("Here:\n```python\nprint(1)", true, true);
        check("Here:\n```python\nprint(1)\n``", true, true);
        check("Here:\n```py", true, false);
        check("Here:\n```py\n", true, false);
        check("```\n   ", true, false);
        check("```\nx", true, true);
        check("Use `x` here.", false, false);
        check(TWO, false, false, "one", "two()");
        check("- item:\n  ```\n  code()\n  ```\n- next", false, false, "  code()");
        check("- ```\ncode()\n```", false, false);
        check("> quote\n> ```\n> code()\n> ```\nafter", false, false);
        check("x\n   ```\n   code()\n   ```\ny", false, false, "   code()");
        check("x\n    ```\n    code()\n    ```\ny", false, false);
        check("Here:\n```python\nprint(1)", false, false, "print(1)");
        check(ONE.replace("\n", "\r\n"), false, false, "print(1)");
        check(ONE.replace('\n', '\r'), false, false, "print(1)");
        check(WIDE, false, false, WIDE_BODY);
        check("Before\n```\n```\nAfter", false, false);
        check("Before\n```js\n```\nAfter", false, false);
        check("```\n`", true, false);
        check("A\n```\none\n```\nB\n```\n`", true, false, "one");
        check("a\n``\nx\n``\nb", false, false);
        check("```\nx\n``", false, false, "x\n``");
        check("````\nx\n``````", false, false, "x");
        check("\u2003```\nx\n```", false, false, "x");
        checkTerminal("```\nx\n``", "x");
        checkTerminal("```\nx\n`", "x");
        checkTerminal("```\ncode\n  `", "code");
        checkTerminal("Here:\n```\nx\n```", "x");
        checkTerminal("```\nx\n``` y", "x\n``` y");
        checkTerminal("~~~\nx\n~", "x");
        checkTerminal("```\nx\n~~", "x\n~~");
        checkTerminal("~~~\nx\n``", "x\n``");
        checkTerminal("```\nx\n\n``", "x");
        checkTerminal("````\nx\n``", "x");
        checkTerminal("1. Run:\n   ```sh\n   ls\n   cd x", "   ls\n   cd x");
        checkTerminal("  ```\n    a\n    b", "    a\n    b");

        StringBuilder raw = new StringBuilder("```\n");
        for (int i = 1; i <= 400; i++) raw.append("line ").append(i).append('\n');
        raw.append("```");
        CodeBlocks.Result longAnswer = CodeBlocks.read(raw.toString(), false, false);
        expect(1, longAnswer.blocks.size());
        String block = longAnswer.blocks.get(0);
        expect(3491, block.length());
        expect(true, block.startsWith("line 1\n") && block.endsWith("line 400"));

        String closing = "Here:\n```\nx\n```";
        check(closing, true, true);
        check(closing + "\n", true, false, "x");
        check(closing, false, false, "x");
        check("A\n```\none\n```\nB\n```\ntw", true, true, "one");
        check("~~~\na\n```\nb\n~~~", false, false, "a\n```\nb");
        check("````\na\n```\n````", false, false, "a\n```");
        check("```\na\n``` x\n```", false, false, "a\n``` x");
        check("```\n\n  a\n\tb\n\n```", false, false, "  a\n\tb");
        check("  ```\n a\n    b\n\n\tc\n  ```", false, false, " a\n    b\n\n\tc");
        check("  ```python\nif True:\n  print(1)\n  ```\nAfter", false, false, "if True:\n  print(1)");
        check("1. Run:\n   ```python\n   if x:\n       go()\n   ```\nDone", false, false, "   if x:\n       go()");
        check("   ```\n   a\n  b\n   ```", false, false, "   a\n  b");
        check("  ```\n  a\n\n  b\n  ```", false, false, "  a\n\n  b");
        check("  ```\n  a\n   \n  b\n  ```", false, false, "  a\n   \n  b");
        check("  ```\n  a\n\t\n  b\n  ```", false, false, "  a\n\t\n  b");
        check("  ```\n  a\n  b", false, false, "  a\n  b");
        check("```\nx\n  \n```", false, false, "x");
        check("   ```\n   a\n   ```\n````\n  b\n````", false, false, "   a", "  b");
        check("  ```\n      a\n      b\n  ```", false, false, "      a\n      b");
        check(" ```\n a\n  b\n ```", false, false, " a\n  b");
        check("  ```\n  a\n \n  b\n  ```", false, false, "  a\n \n  b");
        check("```\nx\n\n\n```", false, false, "x");
        check("  ```\n  a\n  ```\nmore", true, false, "  a");
        check("```\n   \n```", false, false);
        String indentedLiteral = "1. Run:\n   ```py\n   s = '''a\n\n     b'''\n   ```\nDone";
        check(indentedLiteral, false, false, "   s = '''a\n\n     b'''");
        check("  ```\n  a \t\n    b  \n\n \n  ```", false, false, "  a \t\n    b  ");
        expect(CodeBlocks.Result.NONE, CodeBlocks.read(null, false, false));
        expect(CodeBlocks.Result.NONE, CodeBlocks.read("", true, true));

        CodeBlocks.Result x = CodeBlocks.read("```\nx\n```", false, false);
        expect(true, x.sameAs(CodeBlocks.read("Intro\n```\nx\n```", false, false)));
        expect(false, x.sameAs(CodeBlocks.read(TWO, false, false)));
        expect(false, x.sameAs(new CodeBlocks.Result(x.blocks, true)));
        expect(false, x.sameAs(null));
        List<String> input = new ArrayList<>(x.blocks);
        CodeBlocks.Result copy = new CodeBlocks.Result(input, false);
        input.clear();
        expect(x.blocks, copy.blocks);
        try {
            copy.blocks.clear();
            throw new AssertionError("Blocks should be unmodifiable");
        } catch (UnsupportedOperationException expected) {
        }

        expect("print(1)", CodeBlocks.preview("\n  print(1)  \nx"));
        expect("a".repeat(39) + "…", CodeBlocks.preview("a".repeat(50)));
        expect("a".repeat(40), CodeBlocks.preview("a".repeat(40)));
        String emoji = new String(Character.toChars(0x1f600));
        expect(emoji.repeat(39) + "…", CodeBlocks.preview(emoji.repeat(45)));

        for (boolean provisional : new boolean[] {false, true}) {
            checkParser(ONE, provisional);
            checkParser(indentedLiteral, provisional);
            checkParser(TWO.replace("```js\ntwo()\n```", "~~~js\ntwo()\n~~~"), provisional);
            checkParser(WIDE, provisional);
            checkParser("``\nx\n``", provisional);
        }
        checkParser("```\nx\n``", true);
        checkParser("```\nx\n`", true);
        checkParser("```\ncode\n  `", true);
        checkParser("\u2003```\nx\n```", true);
        checkParser("````\nx\n``````", true);
        checkParser("Here:\n```\nx\n```", true);
        checkParser("~~~\nx\n~", true);
        checkParser("````\nx\n``", true);
        checkParser("  ```python\nif True:\n  print(1)\n  ```\nAfter", false);
        System.out.println("CodeBlocksTest: OK");
    }

    private static void check(String raw, boolean arriving, boolean openBlock, String... blocks) {
        CodeBlocks.Result result = CodeBlocks.read(raw, arriving, arriving);
        expect(Arrays.asList(blocks), result.blocks);
        expect(openBlock, result.openBlock);
        expect(blocks.length > 0, result.visible());
        expect(blocks.length > 1 || openBlock && blocks.length > 0, result.needsChooser());
    }

    private static void checkTerminal(String raw, String... blocks) {
        CodeBlocks.Result result = CodeBlocks.read(raw, false, true);
        expect(Arrays.asList(blocks), result.blocks);
        expect(false, result.openBlock);
    }

    private static void checkParser(String raw, boolean provisional) {
        AnswerMarkdownParser.Result parsed = AnswerMarkdownParser.parse(raw, true, provisional);
        List<String> marked = new ArrayList<>();
        for (AnswerMarkdownParser.Mark mark : parsed.marks) {
            if (mark.kind == AnswerMarkdownParser.CODE) {
                marked.add(parsed.text.substring(mark.start, mark.end));
            }
        }
        List<String> expected = new ArrayList<>();
        for (String block : CodeBlocks.read(raw, false, provisional).blocks) expected.add(block + "\n");
        expect(expected, marked);
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
