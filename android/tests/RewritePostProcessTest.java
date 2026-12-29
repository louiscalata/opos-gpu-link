package os.opos.launcher;

import java.util.Locale;

final class RewritePostProcessTest {
    public static void main(String[] args) {
        linesFromTheNoteAreKept();
        whitespace();
        fences();
        sourceChecks();
        preambles();
        cap();
        digitRule();
        lengthRule();
        content();
        locale();
        System.out.println("RewritePostProcessTest: OK");
    }

    private static void whitespace() {
        expect(null, "");
        expect("", "");
        expect("\n  \n", "");
        expect("plain text", "plain text");
        // Only blank edge lines go; the lines themselves are kept verbatim.
        expect("  plain text  \n", "  plain text  ");
        expect("\n\n  indented\nhard break  \nnext\n\n", "  indented\nhard break  \nnext");
        expect("Here is the summary:\r\nfirst\r\nsecond\r\n", "first\nsecond");
        expect("first\rsecond", "first\nsecond");
    }

    private static void fences() {
        expect("```\nplain text\n```", "plain text");
        expect("```markdown\nplain text\n```", "plain text");
        expect("Here is the summary:\n```\ncontent\n```", "content");
        expect("Here is the summary:\n\n```md\n\ncontent\n\n```\n", "content");
        expect("```\nSure, here's a tidied version:\ncontent\n```", "content");
        // Two blocks with prose between them stay balanced.
        String two = "```\none\n```\nprose\n```\ntwo\n```";
        expect(two, two);
        expect("Here is the summary:\n" + two, two);
        expect("```\ncontent", "```\ncontent");
        expect("```js extra\ncontent\n```", "```js extra\ncontent\n```");
        expect("Intro\n```\ncode\n```", "Intro\n```\ncode\n```");
    }

    private static void sourceChecks() {
        expect("Here is the summary:\ncontent", "Here is the summary:", "Here is the summary:\ncontent");
        expect("```\ncode\n```", "```\ncode\n```", "```\ncode\n```");
    }

    private static void preambles() {
        expect("Here is:\ncontent", "content");
        expect("Sure, here it is:\ncontent", "content");
        expect("Okay.\ncontent", "content");
        expect("Sure, here's a tidied version:\ncontent", "content");
        expect("Here is the summary of the meeting:\ncontent", "content");
        expect("Here\u2019s the rewrite\ncontent", "content");
        expect("Sure, this is the new version!\ncontent", "content");
        expect("Here is the rewrite\n\nSure, here's a tidied version:\ncontent", "content");
        expect("Here is the summary:", "");
        expect("Sure.\n\nHere is the rewrite\n", "");
    }

    private static void cap() {
        // A third preamble line survives, whether or not a fence sits between them.
        expect("Sure.\nHere is the summary:\nOkay:\ncontent", "Okay:\ncontent");
        expect("Sure:\n```\nHere is the rewrite\nOkay.\ncontent\n```", "Okay.\ncontent");
    }

    private static void digitRule() {
        // The same line without a digit is a preamble, so only the digit keeps it.
        expect("Here is the summary for QA:\ncontent", "content");
        expect("Here is the summary for Q3:\ncontent", "Here is the summary for Q3:\ncontent");
        expect("Here is the summary for Q٣:\ncontent", "Here is the summary for Q٣:\ncontent");
        expect("Here is version 2 of the summary:\ncontent", "Here is version 2 of the summary:\ncontent");
    }

    private static void lengthRule() {
        int limit = RewritePostProcess.MAX_PREAMBLE_LENGTH;
        String colonUnder = "Here is the summary of " + pad(limit - 1 - 24) + ":";
        String colonAt = "Here is the summary of " + pad(limit - 24) + ":";
        eq(limit - 1, colonUnder.length());
        eq(limit, colonAt.length());
        expect(colonUnder + "\ncontent", "content");
        expect(colonAt + "\ncontent", colonAt + "\ncontent");

        String plainUnder = "Here is the " + pad(limit - 1 - 20) + " version";
        String plainAt = "Here is the " + pad(limit - 20) + " version";
        eq(limit - 1, plainUnder.length());
        eq(limit, plainAt.length());
        expect(plainUnder + "\ncontent", "content");
        expect(plainAt + "\ncontent", plainAt + "\ncontent");
    }

    private static void content() {
        // Content after a colon on the same line is never dropped.
        expect("Here is the summary: the build passed.", "Here is the summary: the build passed.");
        expect("Sure: the build passed.", "Sure: the build passed.");
        // Trigger phrases match whole words only.
        expect("Surely this version ships.\nmore", "Surely this version ships.\nmore");
        expect("Surefire tests are flaky in this version\nmore", "Surefire tests are flaky in this version\nmore");
        expect("Okayama office summary\nmore", "Okayama office summary\nmore");
        // A keyword that is not the last word does not make a sentence a preamble.
        expect("Sure, this version ships on Friday.\nmore", "Sure, this version ships on Friday.\nmore");
        // Question marks are not among the punctuation ignored by the last-word rule.
        expect("Okay, is this the final version?\nmore", "Okay, is this the final version?\nmore");
        // Section headings without a keyword are kept, at any length.
        expect("Here are the open questions:\n- one", "Here are the open questions:\n- one");
        expect("Here's the plan:\n- ship", "Here's the plan:\n- ship");
        String longHeading = "Here is what the team decided about the rollout plan and the open questions"
                + " we still need to resolve:";
        expect(longHeading + "\n- one", longHeading + "\n- one");
    }

    private static void locale() {
        Locale saved = Locale.getDefault();
        try {
            // Default-locale lowercasing would turn the I into a dotless i here.
            Locale.setDefault(new Locale("tr", "TR"));
            expect("CERTAINLY, HERE IS THE SUMMARY:\ncontent", "content");
        } finally {
            Locale.setDefault(saved);
        }
    }

    private static String pad(int length) {
        return "x".repeat(length);
    }

    private static void expect(String input, String expected) {
        expect(input, "", expected);
    }

    private static void expect(String input, String source, String expected) {
        String actual = RewritePostProcess.clean(input, source);
        if (!expected.equals(actual)) {
            throw new AssertionError("clean(" + quote(input) + ")\n  expected " + quote(expected)
                    + "\n  actual   " + quote(actual));
        }
    }

    private static void eq(int expected, int actual) {
        if (expected != actual) {
            throw new AssertionError(expected + " != " + actual);
        }
    }

    private static String quote(String text) {
        return text == null ? "null" : "\"" + text.replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }

    private static void linesFromTheNoteAreKept() {
        for (String line : new String[]{"OK 日本語", "Here is the summary — 重要事項"}) {
            String kept = line + "\n次の行";
            if (!kept.equals(RewritePostProcess.clean(kept, "別の内容"))) throw new AssertionError(line);
        }
        String note = "Here’s the summary:\nItem 1";
        if (!note.equals(RewritePostProcess.clean(note, note))) throw new AssertionError("apostrophe");
    }
}
