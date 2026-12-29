package os.opos.launcher;

/** Host-side checks for the parser's visible text and style ranges. */
public final class AnswerMarkdownParserTest {
    public static void main(String[] args) {
        codeSpansThatEndInABackslash();
        completedAnswers();
        unclosedListLeadBold();
        AnswerMarkdownParser.Result mixed = AnswerMarkdownParser.parse(
                "First **Vertex Processing** uses *light* and `**literal**`.");
        equal("First Vertex Processing uses light and **literal**.", mixed.text);
        mark(mixed, "Vertex Processing", AnswerMarkdownParser.BOLD);
        mark(mixed, "light", AnswerMarkdownParser.ITALIC);
        mark(mixed, "**literal**", AnswerMarkdownParser.CODE);
        equal(3, mixed.marks.size());

        for (String marker : new String[] {"**", "*", "_", "`"}) {
            int kind = marker.equals("**") ? AnswerMarkdownParser.BOLD
                    : marker.equals("`") ? AnswerMarkdownParser.CODE : AnswerMarkdownParser.ITALIC;
            equal("First ", AnswerMarkdownParser.parse("First " + marker).text);
            for (String chunk : new String[] {"V", "Vert", "Vertex"}) {
                inline("First " + marker + chunk, "First " + chunk, chunk, kind);
                inline("First " + marker + chunk + marker, "First " + chunk, chunk, kind);
            }
        }
        inline("First **Vertex*", "First Vertex", "Vertex", AnswerMarkdownParser.BOLD);
        equal("", AnswerMarkdownParser.parse("**").text);
        for (String fence : new String[] {"`", "``", "```", "```py", "~", "~~", "~~~"}) {
            AnswerMarkdownParser.Result opening = AnswerMarkdownParser.parse("before\n" + fence);
            equal("before\n", opening.text);
            equal(0, opening.marks.size());
        }
        for (String fence : new String[] {"`", "``", "```"}) {
            AnswerMarkdownParser.Result closing =
                    AnswerMarkdownParser.parse("before\n```py\nx=1\n" + fence);
            equal("before\nx=1\n", closing.text);
            mark(closing, "x=1\n", AnswerMarkdownParser.CODE);
        }
        equal("before\n`", AnswerMarkdownParser.parse("before\n`", true).text);
        equal("before\n``", AnswerMarkdownParser.parse("before\n``", true).text);
        inline("before\n` a", "before\n a", " a", AnswerMarkdownParser.CODE);
        inline("before\n` a`", "before\n a", " a", AnswerMarkdownParser.CODE);
        equal("before\n` a", AnswerMarkdownParser.parse("before\n` a", true).text);
        equal("before ", AnswerMarkdownParser.parse("before ``").text);
        equal("``\nafter", AnswerMarkdownParser.parse("``\nafter").text);
        for (String literal : new String[] {"a **", "``", "`tick", "_name_", "a \\_"}) {
            AnswerMarkdownParser.Result note = AnswerMarkdownParser.parse(literal, false);
            equal(literal, note.text);
            equal(0, note.marks.size());
        }
        AnswerMarkdownParser.Result note = AnswerMarkdownParser.parse("**bold**", false);
        equal("bold", note.text);
        mark(note, "bold", AnswerMarkdownParser.BOLD);
        equal("first_name", AnswerMarkdownParser.parse("first_name").text);
        equal("a **", AnswerMarkdownParser.parse("a \\*\\*").text);
        for (String suffix : new String[] {"", "`", "` more", "` more_", "` more_ end**"}) {
            String source = "**bold _inner `code" + suffix;
            String tail = suffix.contains("more") ? " more" : "";
            String end = suffix.endsWith("**") ? " end" : "";
            AnswerMarkdownParser.Result partial = AnswerMarkdownParser.parse(source);
            equal("bold inner code" + tail + end, partial.text);
            mark(partial, partial.text, AnswerMarkdownParser.BOLD);
            mark(partial, "inner code" + tail, AnswerMarkdownParser.ITALIC);
            mark(partial, "code", AnswerMarkdownParser.CODE);
            equal(3, partial.marks.size());
        }
        for (String literal : new String[] {
                "Call __init__ and __name__", "The type is char*", "word**", "word**b",
                "word_", "word __"
        }) {
            equal(literal, AnswerMarkdownParser.parse(literal).text);
        }
        inline("call(_foo_bar)", "call(foo_bar)", "foo_bar)", AnswerMarkdownParser.ITALIC);
        AnswerMarkdownParser.Result later = AnswerMarkdownParser.parse(
                "Use ` for code.\n\n**Summary:** done");
        equal("Use ` for code.\n\nSummary: done", later.text);
        mark(later, "Summary:", AnswerMarkdownParser.BOLD);
        for (String source : new String[] {"***nested", "***nested*", "***nested**", "***nested***"}) {
            AnswerMarkdownParser.Result stars = AnswerMarkdownParser.parse(source);
            equal("nested", stars.text);
            mark(stars, "nested", AnswerMarkdownParser.BOLD);
            mark(stars, "nested", AnswerMarkdownParser.ITALIC);
        }
        for (String suffix : new String[] {"", "*", "**", "***"}) {
            AnswerMarkdownParser.Result stars = AnswerMarkdownParser.parse("*outer **inner" + suffix);
            equal("outer inner", stars.text);
            mark(stars, "outer inner", AnswerMarkdownParser.ITALIC);
            mark(stars, "inner", AnswerMarkdownParser.BOLD);
        }
        for (String suffix : new String[] {"", "*", "**", "***"}) {
            AnswerMarkdownParser.Result stars = AnswerMarkdownParser.parse("**outer *inner" + suffix);
            equal("outer inner", stars.text);
            mark(stars, "outer inner", AnswerMarkdownParser.BOLD);
            mark(stars, "inner", AnswerMarkdownParser.ITALIC);
        }
        String unmatchedBold = "outer " + "**word ".repeat(12_000) + "tail";
        inline("*" + unmatchedBold + "*\nend", unmatchedBold + "\nend", unmatchedBold,
                AnswerMarkdownParser.ITALIC);

        int repetitions = 12_000;
        AnswerMarkdownParser.Result repeated = AnswerMarkdownParser.parse("*a **b* ".repeat(repetitions));
        equal("a **b ".repeat(repetitions), repeated.text);
        equal(repetitions, repeated.marks.size());

        String fragments = "*a **b* ".repeat(40_000);
        for (boolean provisional : new boolean[] {false, true}) {
            long start = System.nanoTime();
            AnswerMarkdownParser.Result hiddenClose = AnswerMarkdownParser.parse(
                    fragments + "`x**`.", true, provisional);
            equal("a **b ".repeat(40_000) + "x**.", hiddenClose.text);
            equal(40_001, hiddenClose.marks.size());
            if (System.nanoTime() - start > java.util.concurrent.TimeUnit.SECONDS.toNanos(5)) {
                throw new AssertionError("Repeated italic spans rescanned the remaining answer");
            }
        }

        AnswerMarkdownParser.Result blocks = AnswerMarkdownParser.parse(
                "# Stages\n\n- **first** item that wraps\n12. next item\n<b>raw</b> [link](x)");
        equal("Stages\n\n• first item that wraps\n12. next item\n<b>raw</b> [link](x)",
                blocks.text);
        mark(blocks, "Stages", AnswerMarkdownParser.BOLD);
        mark(blocks, "first", AnswerMarkdownParser.BOLD);
        equal(2, blocks.lists.size());
        equal("• ", blocks.lists.get(0).prefix);
        equal("12. ", blocks.lists.get(1).prefix);
        equal(blocks.text.indexOf("• "), blocks.lists.get(0).start);
        equal(blocks.text.indexOf("12. "), blocks.lists.get(0).end);
        equal(blocks.text.indexOf("12. "), blocks.lists.get(1).start);

        AnswerMarkdownParser.Result bullets = AnswerMarkdownParser.parse(
                "- one\n*   two\n+\tthree\n-\t  four");
        equal("• one\n• two\n• three\n• four", bullets.text);
        equal(4, bullets.lists.size());
        listItem(bullets, 0, "• ", 0);
        listItem(bullets, 1, "• ", bullets.text.indexOf("\n") + 1);
        listItem(bullets, 2, "• ", bullets.text.indexOf("\n", bullets.lists.get(1).start) + 1);
        listItem(bullets, 3, "• ", bullets.text.indexOf("\n", bullets.lists.get(2).start) + 1);

        AnswerMarkdownParser.Result numbered = AnswerMarkdownParser.parse(
                "1. first\n1)\tsecond\n12) \tthird");
        equal("1. first\n1) second\n12) third", numbered.text);
        equal(3, numbered.lists.size());
        listItem(numbered, 0, "1. ", 0);
        listItem(numbered, 1, "1) ", numbered.text.indexOf("\n") + 1);
        listItem(numbered, 2, "12) ", numbered.text.lastIndexOf("\n") + 1);

        AnswerMarkdownParser.Result indented = AnswerMarkdownParser.parse(
                "  - two\n   * three\n    + four\n  1. numbered\n    2)\titem");
        equal("  • two\n   • three\n    • four\n  1. numbered\n    2) item", indented.text);
        equal(5, indented.lists.size());
        listItem(indented, 0, "  • ", 0);
        listItem(indented, 1, "   • ", indented.text.indexOf("\n") + 1);
        listItem(indented, 2, "    • ", indented.text.indexOf("\n", indented.lists.get(1).start) + 1);
        listItem(indented, 3, "  1. ", indented.text.indexOf("\n", indented.lists.get(2).start) + 1);
        listItem(indented, 4, "    2) ", indented.text.lastIndexOf("\n") + 1);
        equal(0, indented.lists.get(0).depth);
        equal(0, indented.lists.get(1).depth);
        equal(2, indented.lists.get(2).depth);
        equal(2, indented.lists.get(4).depth);
        equal(2, indented.lists.get(0).indent);
        equal(4, indented.lists.get(2).indent);

        AnswerMarkdownParser.Result cleanStart = AnswerMarkdownParser.parse(
                " \n   answer\n  - nested item\n    2) next item");
        equal("answer\n  • nested item\n    2) next item", cleanStart.text);
        equal(2, cleanStart.lists.size());
        listItem(cleanStart, 0, "  • ", cleanStart.text.indexOf("  • "));
        listItem(cleanStart, 1, "    2) ", cleanStart.text.indexOf("    2) "));
        equal(2, cleanStart.lists.get(0).indent);
        equal(4, cleanStart.lists.get(1).indent);
        equal("", AnswerMarkdownParser.parse(" \t\n").text);
        AnswerMarkdownParser.Result firstList = AnswerMarkdownParser.parse(
                "\n  - first\n    - second");
        equal("  • first\n    • second", firstList.text);
        listItem(firstList, 0, "  • ", 0);
        listItem(firstList, 1, "    • ", firstList.text.indexOf("    • "));
        AnswerMarkdownParser.Result oneSpace = AnswerMarkdownParser.parse("\n 1. first");
        equal("1. first", oneSpace.text);
        equal(1, oneSpace.lists.size());
        listItem(oneSpace, 0, "1. ", 0);
        AnswerMarkdownParser.Result firstCode = AnswerMarkdownParser.parse(
                AnswerDisplay.text("gpu", "\r\n    if ready:\n        run()"));
        equal("    if ready:\n        run()", firstCode.text);
        equal("\tif ready:\n\t\trun()", AnswerMarkdownParser.parse(
                "\n\tif ready:\n\t\trun()").text);

        AnswerMarkdownParser.Result gemma = AnswerMarkdownParser.parse(
                "1. Install drivers\n * Download the latest NVIDIA drivers.\n\n2. Configure ...");
        equal("1. Install drivers\n • Download the latest NVIDIA drivers.\n\n2. Configure ...",
                gemma.text);
        equal(3, gemma.lists.size());
        listItem(gemma, 0, "1. ", 0);
        listItem(gemma, 1, " • ", gemma.text.indexOf('\n') + 1);
        listItem(gemma, 2, "2. ", gemma.text.indexOf("2. Configure"));
        equal(1, gemma.lists.get(1).indent);
        equal(1, gemma.lists.get(1).depth);
        equal(0, gemma.lists.get(2).depth);

        for (String marker : new String[] {"-", "*", "+"}) {
            for (int spaces = 1; spaces <= 4; spaces++) {
                String padding = " ".repeat(spaces);
                AnswerMarkdownParser.Result variant = AnswerMarkdownParser.parse(
                        "1. parent\n" + padding + marker + " child");
                equal("1. parent\n" + padding + "• child", variant.text);
                equal(2, variant.lists.size());
                listItem(variant, 1, padding + "• ", variant.text.indexOf('\n') + 1);
                equal(spaces == 4 ? 2 : 1, variant.lists.get(1).depth);
            }
        }
        AnswerMarkdownParser.Result chained = AnswerMarkdownParser.parse(
                "1. parent\n * first\n + second\n - third");
        equal("1. parent\n • first\n • second\n • third", chained.text);
        equal(4, chained.lists.size());
        for (int i = 1; i < chained.lists.size(); i++) {
            equal(1, chained.lists.get(i).depth);
        }
        AnswerMarkdownParser.Result mixedChildren = AnswerMarkdownParser.parse(
                "1. parent\n - first\n  + second\n   * third");
        equal("1. parent\n • first\n  • second\n   • third", mixedChildren.text);
        equal(4, mixedChildren.lists.size());
        for (int i = 1; i < mixedChildren.lists.size(); i++) {
            equal(1, mixedChildren.lists.get(i).depth);
        }
        AnswerMarkdownParser.Result standalone = AnswerMarkdownParser.parse(
                "plain text\n * top level\n\n1. parent\n\n + also top level");
        equal("plain text\n • top level\n\n1. parent\n\n • also top level",
                standalone.text);
        equal(3, standalone.lists.size());
        equal(0, standalone.lists.get(0).depth);
        equal(0, standalone.lists.get(2).depth);
        for (int spaces = 1; spaces <= 3; spaces++) {
            String padding = " ".repeat(spaces);
            AnswerMarkdownParser.Result orphan = AnswerMarkdownParser.parse(
                    "plain text\n" + padding + "- top level");
            equal("plain text\n" + padding + "• top level", orphan.text);
            equal(1, orphan.lists.size());
            equal(0, orphan.lists.get(0).depth);
        }
        AnswerMarkdownParser.Result tabChild = AnswerMarkdownParser.parse(
                "1. parent\n -\tchild");
        equal("1. parent\n • child", tabChild.text);
        equal(1, tabChild.lists.get(1).depth);
        AnswerMarkdownParser.Result leadingInline = AnswerMarkdownParser.parse(
                "**bold**\n*italic*\n 1. plain text");
        equal("bold\nitalic\n 1. plain text", leadingInline.text);
        equal(0, leadingInline.lists.size());
        mark(leadingInline, "bold", AnswerMarkdownParser.BOLD);
        mark(leadingInline, "italic", AnswerMarkdownParser.ITALIC);

        AnswerMarkdownParser.Result notLists = AnswerMarkdownParser.parse(
                "**bold**\n *no space\n     + five spaces\n-no space\n1)no space");
        equal("bold\n *no space\n     + five spaces\n-no space\n1)no space",
                notLists.text);
        mark(notLists, "bold", AnswerMarkdownParser.BOLD);
        equal(0, notLists.lists.size());
        AnswerMarkdownParser.Result italicStart = AnswerMarkdownParser.parse(
                "*italic* starts a line\r\n  - nested text that wraps\r\n"
                + "    12) next nested text that wraps\r\n");
        equal("italic starts a line\n  • nested text that wraps\n"
                + "    12) next nested text that wraps\n", italicStart.text);
        mark(italicStart, "italic", AnswerMarkdownParser.ITALIC);
        equal(2, italicStart.lists.size());
        equal(0, italicStart.lists.get(0).depth);
        equal(2, italicStart.lists.get(1).depth);
        equal(4, italicStart.lists.get(0).prefix.length());
        equal(8, italicStart.lists.get(1).prefix.length());

        AnswerMarkdownParser.Result nested = AnswerMarkdownParser.parse(
                "**bold *italic* end** and \\*literal\\*");
        equal("bold italic end and *literal*", nested.text);
        mark(nested, "bold italic end", AnswerMarkdownParser.BOLD);
        mark(nested, "italic", AnswerMarkdownParser.ITALIC);
        equal(2, nested.marks.size());

        AnswerMarkdownParser.Result codeInsideBold = AnswerMarkdownParser.parse(
                "**text `code **` still**");
        equal("text code ** still", codeInsideBold.text);
        mark(codeInsideBold, "text code ** still", AnswerMarkdownParser.BOLD);
        mark(codeInsideBold, "code **", AnswerMarkdownParser.CODE);
        equal("a * b * c", AnswerMarkdownParser.parse("a * b * c").text);
        AnswerMarkdownParser.Result multiline = AnswerMarkdownParser.parse(
                "**bold\ncontinued**");
        equal("bold\ncontinued", multiline.text);
        mark(multiline, "bold\ncontinued", AnswerMarkdownParser.BOLD);

        equal("one\n\ntwo\n", AnswerMarkdownParser.parse("one\r\n\r\ntwo\r").text);
        AnswerMarkdownParser.Result rules = AnswerMarkdownParser.parse(
                "before\n---\nafter\n* * *\n_ _ _\n-----\n**bold**");
        equal("before\n\nafter\n\n\n\nbold", rules.text);
        mark(rules, "bold", AnswerMarkdownParser.BOLD);
        for (String marker : new String[] {"---", "***", "___", " - - - "}) {
            equal("above\n\nbelow", AnswerMarkdownParser.parse(
                    "above\n" + marker + "\nbelow").text);
        }

        AnswerMarkdownParser.Result fenced = AnswerMarkdownParser.parse(
                "before\n```java\n**literal** `raw`\nline *two*\n```\nafter");
        equal("before\n**literal** `raw`\nline *two*\nafter", fenced.text);
        mark(fenced, "**literal** `raw`\nline *two*\n", AnswerMarkdownParser.CODE);
        equal(1, fenced.marks.size());
        AnswerMarkdownParser.Result tildeFence = AnswerMarkdownParser.parse(
                "~~~ python\n# **literal**\n~~~", true);
        equal("# **literal**", tildeFence.text);
        mark(tildeFence, "# **literal**", AnswerMarkdownParser.CODE);
        equal(1, tildeFence.marks.size());
        AnswerMarkdownParser.Result indentedFence = AnswerMarkdownParser.parse(
                "   ```\n**literal**\n   ```", true);
        equal("**literal**", indentedFence.text);
        mark(indentedFence, "**literal**", AnswerMarkdownParser.CODE);
        AnswerMarkdownParser.Result firstFence = AnswerMarkdownParser.parse(
                "\n   ```\n    if ready:\n   ```", true);
        equal("    if ready:", firstFence.text);
        mark(firstFence, "    if ready:", AnswerMarkdownParser.CODE);
        AnswerMarkdownParser.Result openFence = AnswerMarkdownParser.parse(
                "```js\n**still literal**\n> no quote");
        equal("**still literal**\n> no quote", openFence.text);
        mark(openFence, openFence.text, AnswerMarkdownParser.CODE);
        equal(1, openFence.marks.size());
        equal(0, openFence.quotes.size());
        AnswerMarkdownParser.Result closedStream = AnswerMarkdownParser.parse(
                "```\n**literal**\n```\n**styled**");
        equal("**literal**\nstyled", closedStream.text);
        mark(closedStream, "**literal**\n", AnswerMarkdownParser.CODE);
        mark(closedStream, "styled", AnswerMarkdownParser.BOLD);

        AnswerMarkdownParser.Result table = AnswerMarkdownParser.parse(
                "| a | b |\n|---|---|\n| c | d |\nparagraph");
        equal("a  ·  b\nc  ·  d\nparagraph", table.text);
        mark(table, "a  ·  b", AnswerMarkdownParser.BOLD);
        equal(1, table.marks.size());
        equal(0, table.lists.size());
        AnswerMarkdownParser.Result alignedTable = AnswerMarkdownParser.parse(
                "| Name | State |\n| :--- | ---: |\n| PC | ready |");
        equal("Name  ·  State\nPC  ·  ready", alignedTable.text);
        mark(alignedTable, "Name  ·  State", AnswerMarkdownParser.BOLD);

        AnswerMarkdownParser.Result quote = AnswerMarkdownParser.parse(
                "> quoted **bold**\n> second line\nplain");
        equal("quoted bold\nsecond line\nplain", quote.text);
        mark(quote, "bold", AnswerMarkdownParser.BOLD);
        equal(2, quote.quotes.size());
        equal(0, quote.quotes.get(0).start);
        equal(quote.text.indexOf('\n') + 1, quote.quotes.get(0).end);
        equal(quote.text.indexOf("second line"), quote.quotes.get(1).start);
        equal(quote.text.indexOf("plain"), quote.quotes.get(1).end);

        AnswerMarkdownParser.Result hierarchy = AnswerMarkdownParser.parse(
                "1. parent\n * child with wrapped text");
        equal(1, hierarchy.lists.get(1).depth);
        AnswerMarkdownLayout.Margins parent = AnswerMarkdownLayout.list(
                0, 3, 4, hierarchy.lists.get(0).depth);
        AnswerMarkdownLayout.Margins child = AnswerMarkdownLayout.list(
                1, 2, 4, hierarchy.lists.get(1).depth);
        equal(0, parent.first);
        equal(3, child.first);
        equal(4, hierarchy.lists.get(1).indent + child.first);
        equal(6, child.rest);
        equal(2, AnswerMarkdownLayout.quote(2));
        System.out.println("AnswerMarkdownParserTest: OK");
    }

    private static void completedAnswers() {
        for (String literal : new String[] {"_", "*", "2*3", "Use 2*3 for six.", "a * b",
                "snake_case_name", "_config.yaml", "**bold", "_ital", "`code", "``"}) {
            AnswerMarkdownParser.Result complete = AnswerMarkdownParser.parse(literal, true);
            equal(literal, complete.text);
            equal(0, complete.marks.size());
            complete = AnswerMarkdownParser.parse("Before\n" + literal, true);
            equal("Before\n" + literal, complete.text);
            equal(0, complete.marks.size());
        }
        AnswerMarkdownParser.Result complete = AnswerMarkdownParser.parse(
                "* **bold**\n* _italic_", true);
        equal("• bold\n• italic", complete.text);
        equal(2, complete.lists.size());
        mark(complete, "bold", AnswerMarkdownParser.BOLD);
        mark(complete, "italic", AnswerMarkdownParser.ITALIC);
    }

    /** A model that opens bold at the start of a list item and never closes it. */
    private static void unclosedListLeadBold() {
        String intro = "1. **Introduction to the GPU Components";
        String raw = "How a GPU Works: A Step-by-Step Explanation\n\n" + intro
                + "\n\nA Graphics Processing Unit (GPU) is a specialized computer hardware.";
        for (boolean provisional : new boolean[] {false, true}) {
            AnswerMarkdownParser.Result result = AnswerMarkdownParser.parse(raw, true, provisional);
            equal("How a GPU Works: A Step-by-Step Explanation\n\n1. Introduction to the GPU Components"
                    + "\n\nA Graphics Processing Unit (GPU) is a specialized computer hardware.", result.text);
            mark(result, "Introduction to the GPU Components", AnswerMarkdownParser.BOLD);
            equal(1, result.marks.size());
        }
        // The same line as the streamed tail looks the same once it is no longer the tail.
        AnswerMarkdownParser.Result tail = AnswerMarkdownParser.parse(intro, true, true);
        equal("1. Introduction to the GPU Components", tail.text);
        mark(tail, "Introduction to the GPU Components", AnswerMarkdownParser.BOLD);
        AnswerMarkdownParser.Result bullet = AnswerMarkdownParser.parse(
                "- **Memory bandwidth \nnext", true);
        equal("\u2022 Memory bandwidth \nnext", bullet.text);
        mark(bullet, "Memory bandwidth", AnswerMarkdownParser.BOLD);

        // Anything that is not a plain unclosed lead-in keeps its asterisks.
        String[][] literals = {
            {"1. **Intro *x\nnext", "1. **Intro *x\nnext"},
            {"- use **kwargs and `x`\nnext", "\u2022 use **kwargs and x\nnext"},
            {"- ** spaced\nnext", "\u2022 ** spaced\nnext"},
            {"- 2 ** 3\nnext", "\u2022 2 ** 3\nnext"},
            {"- a **b\nnext", "\u2022 a **b\nnext"},
            {"**plain paragraph\nnext", "**plain paragraph\nnext"},
        };
        for (String[] literal : literals) {
            AnswerMarkdownParser.Result result = AnswerMarkdownParser.parse(literal[0], true, false);
            equal(literal[1], result.text);
            for (AnswerMarkdownParser.Mark mark : result.marks) {
                if (mark.kind == AnswerMarkdownParser.BOLD) throw new AssertionError("Bold: " + literal[0]);
            }
        }
        // A bold span that does close on a later line, or sits inside code, is left to the parser.
        for (boolean provisional : new boolean[] {false, true}) {
            AnswerMarkdownParser.Result spanning = AnswerMarkdownParser.parse(
                    "- **bold\ncontinued**\nend", true, provisional);
            equal("\u2022 bold\ncontinued\nend", spanning.text);
            mark(spanning, "bold\ncontinued", AnswerMarkdownParser.BOLD);
            equal(1, spanning.marks.size());
            AnswerMarkdownParser.Result code = AnswerMarkdownParser.parse(
                    "`code\n- **literal\nend`\nafter", true, provisional);
            equal("code\n\u2022 **literal\nend\nafter", code.text);
            mark(code, "code\n\u2022 **literal\nend", AnswerMarkdownParser.CODE);
            equal(1, code.marks.size());
        }
        String[][] more = {
            {"- **", "\u2022 **"},
            {"- **\nnext", "\u2022 **\nnext"},
            {"- \\*\\*text\nnext", "\u2022 **text\nnext"},
            {"- **a\\*b\nnext", "\u2022 **a*b\nnext"},
            {"- **`code` lead\nnext", "\u2022 **code lead\nnext"},
            {"- **a\\_b\nnext", "\u2022 **a_b\nnext"},
            {"- **\u00a0x\nnext", "\u2022 **\u00a0x\nnext"},
        };
        for (String[] literal : more) {
            AnswerMarkdownParser.Result result = AnswerMarkdownParser.parse(literal[0], true, false);
            equal(literal[1], result.text);
            for (AnswerMarkdownParser.Mark mark : result.marks) {
                if (mark.kind == AnswerMarkdownParser.BOLD) throw new AssertionError("Bold: " + literal[0]);
            }
        }
        // Many unclosed lead-ins in one long answer: every one is repaired.
        StringBuilder many = new StringBuilder();
        int items = 2_000;
        for (int i = 0; i < items; i++) {
            many.append(i == 0 ? "" : "\n").append("- **Step ").append(i).append(" lead");
            many.append("\nA *second* line.");
        }
        AnswerMarkdownParser.Result manyResult = AnswerMarkdownParser.parse(many.toString(), true, false);
        int bolds = 0;
        for (AnswerMarkdownParser.Mark mark : manyResult.marks) {
            if (mark.kind == AnswerMarkdownParser.BOLD) {
                bolds++;
                if (manyResult.text.substring(mark.start, mark.end).contains("*")) {
                    throw new AssertionError("Asterisks inside a bold lead-in");
                }
            }
        }
        equal(items, bolds);
        mark(manyResult, "Step 1999 lead", AnswerMarkdownParser.BOLD);
        mark(manyResult, "second", AnswerMarkdownParser.ITALIC);
        // The streaming last line is the inline parser's: a non-breaking space after the stars keeps them.
        AnswerMarkdownParser.Result streamingTail = AnswerMarkdownParser.parse("- **\u00a0x", true, true);
        equal("\u2022 **\u00a0x", streamingTail.text);
        equal(0, streamingTail.marks.size());
        // Later lists and quotes keep their ranges once the asterisks are removed.
        AnswerMarkdownParser.Result later = AnswerMarkdownParser.parse(
                "- **first\n- second *italic*\n> quoted", true, false);
        equal("\u2022 first\n\u2022 second italic\nquoted", later.text);
        mark(later, "first", AnswerMarkdownParser.BOLD);
        mark(later, "italic", AnswerMarkdownParser.ITALIC);
        equal(2, later.lists.size());
        equal(0, later.lists.get(0).start);
        equal(8, later.lists.get(0).end);
        equal(8, later.lists.get(1).start);
        equal(1, later.quotes.size());
        equal(later.text.indexOf("quoted"), later.quotes.get(0).start);
        equal("\u2022 **x\nnext", AnswerMarkdownParser.parse("- **x\nnext", false).text);
        AnswerMarkdownParser.Result closed = AnswerMarkdownParser.parse(
                "1. **Introduction**: the parts\nnext", true, false);
        equal("1. Introduction: the parts\nnext", closed.text);
        mark(closed, "Introduction", AnswerMarkdownParser.BOLD);
        equal(1, closed.marks.size());
    }

    private static void inline(String raw, String text, String styled, int kind) {
        AnswerMarkdownParser.Result result = AnswerMarkdownParser.parse(raw);
        equal(text, result.text);
        mark(result, styled, kind);
        equal(1, result.marks.size());
    }

    private static void mark(AnswerMarkdownParser.Result result, String content, int kind) {
        int start = result.text.indexOf(content);
        if (start < 0) throw new AssertionError("Missing content: " + content);
        for (AnswerMarkdownParser.Mark mark : result.marks) {
            if (mark.kind == kind && mark.start == start && mark.end == start + content.length()) {
                return;
            }
        }
        throw new AssertionError("Missing style range: " + content + " kind=" + kind);
    }

    private static void listItem(AnswerMarkdownParser.Result result, int index,
                                 String prefix, int start) {
        AnswerMarkdownParser.ListItem item = result.lists.get(index);
        equal(prefix, item.prefix);
        equal(start, item.start);
        int newline = result.text.indexOf('\n', start);
        equal(newline < 0 ? result.text.length() : newline + 1, item.end);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + " but got " + actual);
        }
    }

    private static void codeSpansThatEndInABackslash() {
        equal("C:\\", AnswerMarkdownParser.parse("`C:\\`", true, false).text);
        equal("\\ and x", AnswerMarkdownParser.parse("`\\` and `x`", true, false).text);
        equal("\\", AnswerMarkdownParser.parse("**`\\`**", true, false).text);
    }
}
