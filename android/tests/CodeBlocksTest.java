package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;

public final class CodeBlocksTest {
    private static final String ONE = "Here:\n```python\nprint(1)\n```\nDone";
    private static final String TWO = "A:\n```\none\n```\nB:\n```js\ntwo()\n```\nC";
    private static final String WIDE = "````md\n**bold** # not heading\n```\ninner\n```\n````\nafter";
    private static final String WIDE_BODY = "**bold** # not heading\n```\ninner\n```";

    public static void main(String[] args) throws Exception {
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
        check("```\r\n\r\nrun()\r\n \r\n```", false, false, "\r\nrun()\r\n ");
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
        checkTerminal("```\nx\n\n``", "x\n");
        checkTerminal("````\nx\n``", "x");
        checkTerminal("1. Run:\n   ```sh\n   ls\n   cd x", "   ls\n   cd x");
        checkTerminal("  ```\n    a\n    b", "    a\n    b");

        StringBuilder raw = new StringBuilder("```\n");
        for (int i = 1; i <= 400; i++) raw.append("line ").append(i).append('\n');
        raw.append("```");
        List<CodeBlocks.Part> longAnswer = checkedParts(raw.toString(), false, false);
        expect(1, longAnswer.size());
        String block = longAnswer.get(0).text;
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
        check("```\n\n  a\n\tb\n\n```", false, false, "\n  a\n\tb\n");
        check("  ```\n a\n    b\n\n\tc\n  ```", false, false, " a\n    b\n\n\tc");
        check("  ```python\nif True:\n  print(1)\n  ```\nAfter", false, false, "if True:\n  print(1)");
        check("1. Run:\n   ```python\n   if x:\n       go()\n   ```\nDone", false, false, "   if x:\n       go()");
        check("   ```\n   a\n  b\n   ```", false, false, "   a\n  b");
        check("  ```\n  a\n\n  b\n  ```", false, false, "  a\n\n  b");
        check("  ```\n  a\n   \n  b\n  ```", false, false, "  a\n   \n  b");
        check("  ```\n  a\n\t\n  b\n  ```", false, false, "  a\n\t\n  b");
        check("  ```\n  a\n  b", false, false, "  a\n  b");
        check("```\nx\n  \n```", false, false, "x\n  ");
        check("   ```\n   a\n   ```\n````\n  b\n````", false, false, "   a", "  b");
        check("  ```\n      a\n      b\n  ```", false, false, "      a\n      b");
        check(" ```\n a\n  b\n ```", false, false, " a\n  b");
        check("  ```\n  a\n \n  b\n  ```", false, false, "  a\n \n  b");
        check("```\nx\n\n\n```", false, false, "x\n\n");
        check("  ```\n  a\n  ```\nmore", true, false, "  a");
        check("```\n   \n```", false, false);
        check("```\n\u2003\n```", false, false);
        String indentedLiteral = "1. Run:\n   ```py\n   s = '''a\n\n     b'''\n   ```\nDone";
        check(indentedLiteral, false, false, "   s = '''a\n\n     b'''");
        check("  ```\n  a \t\n    b  \n\n \n  ```", false, false, "  a \t\n    b  \n\n ");
        expect(true, checkedParts(null, false, false).isEmpty());
        expect(true, checkedParts("", true, true).isEmpty());
        checkTrailingProse();
        checkSegments();
        checkRenderParity();
        checkUnsplitCoverAnswer();
        checkProvisional();
        checkStreamingPrefix();

        expect("print(1)", CodeBlocks.preview("\n  print(1)  \nx"));
        expect("print(1)", CodeBlocks.preview("\r\u2003\r  print(1)  \rx"));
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
        String parser = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/AnswerMarkdownParser.java"));
        String blocks = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/CodeBlocks.java"));
        expect(true, parser.contains("CodeBlocks.fenceLength("));
        expect(false, parser.contains("int fenceLength("));
        expect(true, blocks.contains("static int fenceLength("));
        System.out.println("CodeBlocksTest: OK");
    }

    private static void check(String raw, boolean arriving, boolean openBlock, String... blocks) {
        List<CodeBlocks.Part> parts = checkedParts(raw, arriving, arriving);
        expect(Arrays.asList(blocks), copyableTexts(parts));
        CodeBlocks.Part last = parts.isEmpty() ? null : parts.get(parts.size() - 1);
        expect(openBlock, arriving && last != null && last.code && !last.closed);
        checkRenderedCode(arriving ? CodeBlocks.parts(raw, false, false) : parts);
    }

    private static void checkTerminal(String raw, String... blocks) {
        expect(Arrays.asList(blocks), copyableTexts(checkedParts(raw, false, true)));
        checkRenderedCode(CodeBlocks.parts(raw, false, false));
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
        for (CodeBlocks.Part part : checkedParts(raw, false, provisional)) {
            if (part.code) expected.add(part.text + "\n");
        }
        expect(expected, marked);
    }

    private static void checkTrailingProse() {
        String intro = "Intro\n\n";
        String block = "```\nx\n```";
        for (boolean[] state : new boolean[][] {{true, true}, {false, true}, {false, false}}) {
            boolean arriving = state[0];
            boolean provisional = state[1];

            List<CodeBlocks.Part> parts = checkedParts(block + "\n\nEnd\n\n", arriving, provisional);
            expect(2, parts.size());
            checkProse(parts.get(1), "End\n\n");
            expect(1, checkedParts(block + "\n\n \n", arriving, provisional).size());

            for (String raw : List.of(intro, "\n\nIntro\n", "Line one\n\nLine two\n", "Intro\n```\n")) {
                List<CodeBlocks.Part> prose = checkedParts(raw, arriving, provisional);
                expect(1, prose.size());
                CodeBlocks.Part part = prose.get(0);
                expect(false, part.code);
                if (raw.equals(intro)) checkProse(part, intro);
                expect(AnswerMarkdownParser.parse(raw, true, provisional).text,
                        AnswerMarkdownParser.parse(part.raw, true, part.provisional).text);
            }
        }
    }

    private static void checkSegments() {
        List<CodeBlocks.Part> one = checkedParts(ONE, false, false);
        expect(3, one.size());
        checkProse(one.get(0), "Here:");
        CodeBlocks.Part code = one.get(1);
        expect(true, code.code);
        expect("```python\nprint(1)\n```", code.raw);
        expect("print(1)", code.text);
        expect(true, code.closed);
        expect(true, code.copyable);
        expect(1, code.position);
        expect(1, code.count);
        checkProse(one.get(2), "Done");

        List<CodeBlocks.Part> padded = checkedParts("Intro\n\n```\nx\n```\n\n\nEnd\n\n", false, false);
        expect(3, padded.size());
        checkProse(padded.get(0), "Intro");
        expect(true, padded.get(1).code);
        checkProse(padded.get(2), "End\n\n");

        String adjacent = "```\na\n```\n```\nb\n```";
        List<CodeBlocks.Part> blocks = checkedParts(adjacent, false, false);
        expect(2, blocks.size());
        expect(Arrays.asList("a", "b"), copyableTexts(blocks));
        expect(1, blocks.get(0).position);
        expect(2, blocks.get(1).position);
        expect(2, blocks.get(0).count);
        expect(2, blocks.get(1).count);
        blocks = checkedParts(adjacent, true, true);
        expect(2, blocks.size());
        expect(true, blocks.get(0).closed);
        expect(false, blocks.get(1).closed);
        expect("b", blocks.get(1).text);
        expect(Arrays.asList("a"), copyableTexts(blocks));
        expect(1, blocks.get(0).position);
        expect(0, blocks.get(1).position);
        expect(1, blocks.get(0).count);
        expect(1, blocks.get(1).count);
        checkFlags(blocks, false, true);

        for (String raw : new String[] {"Before\n```\n```\nAfter", "A\n```\n   \n```\nB"}) {
            List<CodeBlocks.Part> parts = checkedParts(raw, false, false);
            expect(1, parts.size());
            checkProse(parts.get(0), raw);
        }
    }

    private static void checkProvisional() {
        for (boolean arriving : new boolean[] {false, true}) {
            for (boolean provisional : new boolean[] {false, true}) {
                List<CodeBlocks.Part> parts = checkedParts("A\n```\nx\n``", arriving, provisional);
                expect(2, parts.size());
                checkProse(parts.get(0), "A");
                CodeBlocks.Part code = parts.get(1);
                expect(true, code.code);
                expect("```\nx\n``", code.raw);
                expect(arriving || provisional ? "x" : "x\n``", code.text);
                expect(false, code.closed);
                expect(!arriving, code.copyable);
                checkFlags(parts, false, provisional);
            }
        }
        String closed = "```\nx\n```";
        checkFlags(checkedParts(closed, true, true), true);
        checkFlags(checkedParts(closed + "\n", true, true), false);
        checkFlags(checkedParts("Intro\n" + closed + "\nSome **bold\n", true, true), false, false, true);
        List<CodeBlocks.Part> tail = checkedParts(closed + "\n\nEnd\n", true, true);
        expect(2, tail.size());
        expect(true, tail.get(0).code);
        checkProse(tail.get(1), "End\n");

        List<CodeBlocks.Part> parts = checkedParts("Intro\n``\n", true, true);
        expect(1, parts.size());
        checkProse(parts.get(0), "Intro\n``\n");
        checkFlags(parts, true);
    }

    private static void checkRenderParity() {
        for (String raw : List.of("Intro\n``\n", "~\n", "Then run:\n```\nls\n```\nThe result is *\n",
                "```\nx\n```\n  # Title", "```\nx\n```\n  > q", "```\nx\n```\n\u3000```\ny")) {
            checkParity(raw);
        }

        Random random = new Random(61349L);
        List<String> prose = List.of("# Heading", "  # Indented", "> quote", "  > indented",
                "1. item\n  - child", "| key | value |\n| --- | :---: |\n| a | b |",
                "before\n\n  \nafter", "\u2003wide space", "\u3000```\nliteral",
                "Use `inline` and **bold** or *italic*.");
        List<String> info = List.of("", "java", " sh", " text extra");
        List<String> prefixProse = List.of("# Done", "> **Done**", "Use `inline`", "*Done*");
        for (char marker : new char[] {'`', '~'}) {
            for (int width = 1; width <= 6; width++) {
                for (int indent = 0; indent <= 4; indent++) {
                    String fence = " ".repeat(indent) + String.valueOf(marker).repeat(width);
                    for (String suffix : info) {
                        String before = prose.get(random.nextInt(prose.size()));
                        String after = prose.get(random.nextInt(prose.size()));
                        checkParity("Start\n" + before + "\n```sample\nfirst\n```\n" + after
                                + "\n" + fence + suffix + "\nsecond\n" + fence + "\nEnd");
                    }
                }
            }
            String fence = String.valueOf(marker).repeat(3 + random.nextInt(4));
            String suffix = info.get(random.nextInt(info.size()));
            String after = prefixProse.get(random.nextInt(prefixProse.size()));
            checkParityPrefixes("Start\n" + fence + suffix + "\ncode\n" + fence + "\n" + after + "\n");
        }

        checkParityPrefixes("Intro\n``\n");
        checkParityPrefixes("\u2003Intro\n\u3000wide\n");
    }

    private static void checkUnsplitCoverAnswer() {
        String raw = "Before\n\n```\n  run();\n```\n\nAfter";
        for (boolean provisional : new boolean[]{false, true}) {
            List<CodeBlocks.Part> parts = CodeBlocks.parts(raw, provisional, provisional, false);
            expect(1, parts.size());
            checkProse(parts.get(0), raw);
            expect(provisional, parts.get(0).provisional);
            expect("Before\n\n  run();\n\nAfter",
                    AnswerMarkdownParser.parse(parts.get(0).raw, true, provisional).text);
        }
    }

    private static void checkParityPrefixes(String raw) {
        for (int end = 0; end <= raw.length(); end++) {
            checkParity(raw.substring(0, end));
        }
    }

    private static void checkParity(String raw) {
        for (boolean arriving : new boolean[] {false, true}) {
            for (boolean provisional : new boolean[] {false, true}) {
                List<RenderedLine> whole = new ArrayList<>();
                addRenderedLines(whole, AnswerMarkdownParser.parse(raw, true, provisional));
                List<RenderedLine> split = new ArrayList<>();
                List<CodeBlocks.Part> parts = CodeBlocks.parts(raw, arriving, provisional);
                for (int i = 0; i < parts.size(); i++) {
                    CodeBlocks.Part part = parts.get(i);
                    addRenderedLines(split, AnswerMarkdownParser.parse(part.raw, true, part.provisional, i == 0));
                }
                if (!whole.equals(split)) {
                    throw new AssertionError("Answer " + raw.replace("\n", "\\n")
                            + " (arriving=" + arriving + ", provisional=" + provisional + ")"
                            + "\nWhole " + whole + "\nSplit " + split);
                }
            }
        }
    }

    private record RenderedMark(int start, int end, int kind) {}
    private record RenderedList(String prefix, int indent, int depth) {}
    private record RenderedLine(String text, List<RenderedMark> marks, RenderedList list, boolean quote) {}

    private static void addRenderedLines(List<RenderedLine> lines, AnswerMarkdownParser.Result rendered) {
        int start = 0;
        for (String line : rendered.text.split("\n", -1)) {
            int end = start + line.length();
            if (!line.isEmpty()) {
                List<RenderedMark> marks = new ArrayList<>();
                for (AnswerMarkdownParser.Mark mark : rendered.marks) {
                    int from = Math.max(start, mark.start);
                    int to = Math.min(end, mark.end);
                    if (from < to) marks.add(new RenderedMark(from - start, to - start, mark.kind));
                }
                RenderedList list = null;
                for (AnswerMarkdownParser.ListItem item : rendered.lists) {
                    if (item.start == start) list = new RenderedList(item.prefix, item.indent, item.depth);
                }
                boolean quote = false;
                for (AnswerMarkdownParser.Quote item : rendered.quotes) {
                    if (item.start == start) quote = true;
                }
                lines.add(new RenderedLine(line, marks, list, quote));
            }
            start = end + 1;
        }
    }

    private static void checkProse(CodeBlocks.Part part, String raw) {
        expect(false, part.code);
        expect(raw, part.raw);
        expect("", part.text);
        expect(false, part.closed);
        expect(false, part.copyable);
        expect(0, part.position);
    }

    private static void checkFlags(List<CodeBlocks.Part> parts, boolean... flags) {
        expect(flags.length, parts.size());
        for (int i = 0; i < flags.length; i++) expect(flags[i], parts.get(i).provisional);
    }

    private static void checkStreamingPrefix() {
        String raw = "Start\n   ```\n   a\n   ```\n~~~\nb\n~~~\nEnd\n````\nc\n````\n";
        List<String> all = copyableTexts(checkedParts(raw, true, true));
        expect(Arrays.asList("   a", "b", "c"), all);
        for (int i = 0; i <= raw.length(); i++) {
            List<String> prefix = copyableTexts(checkedParts(raw.substring(0, i), true, true));
            expect(true, prefix.size() <= all.size());
            expect(all.subList(0, prefix.size()), prefix);
        }
    }

    private static List<CodeBlocks.Part> checkedParts(String raw, boolean arriving, boolean provisional) {
        List<CodeBlocks.Part> parts = CodeBlocks.parts(raw, arriving, provisional);
        String normalised = raw == null ? "" : LeadingWhitespace.stripAnswerStart(
                raw.replace("\r\n", "\n").replace('\r', '\n'));
        List<String> expected = new ArrayList<>();
        List<String> actual = new ArrayList<>();
        addNonBlankLines(expected, normalised);
        int count = copyableTexts(parts).size();
        for (CodeBlocks.Part part : parts) {
            addNonBlankLines(actual, part.raw);
            expect(count, part.count);
        }
        expect(expected, actual);
        return parts;
    }

    private static void addNonBlankLines(List<String> lines, String raw) {
        for (String line : raw.split("\\r\\n|\\r|\\n", -1)) {
            if (!line.trim().isEmpty()) lines.add(line);
        }
    }

    private static List<String> copyableTexts(List<CodeBlocks.Part> parts) {
        List<String> texts = new ArrayList<>();
        for (CodeBlocks.Part part : parts) {
            if (part.copyable) texts.add(part.text);
        }
        return texts;
    }

    private static void checkRenderedCode(List<CodeBlocks.Part> parts) {
        for (CodeBlocks.Part part : parts) {
            if (!part.code) continue;
            String rendered = AnswerMarkdownParser.parse(part.raw, true, false).text;
            expect(part.text.replace("\r\n", "\n").replace('\r', '\n'), rendered);
        }
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
