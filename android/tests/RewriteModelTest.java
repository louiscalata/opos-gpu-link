package os.opos.launcher;

import java.io.IOException;
import java.util.List;

public final class RewriteModelTest {
    public static void main(String[] args) throws Exception {
        headingsCarriedBetweenParts();
        requestBuilding();
        chunking();
        parsingAndPostProcessing();
        rejectsTruncatedChoice();
        requiresBulletsForStructuredShorten();
        rewritesText();
        rewriteUndo();
        System.out.println("RewriteModelTest: OK");
    }

    private static void requestBuilding() {
        RewriteRequest tidy = new RewriteRequest(RewriteRequest.Mode.TIDY,
                RewriteRequest.Shape.STRUCTURED, "Line \"one\"\\path", "Notes");
        String body = RewriteModel.requestJson(tidy);
        contains(body, "\"model\":\"AceInstruct 1.5B\"");
        contains(body, "\"max_tokens\":900");
        contains(body, "Use Markdown ## headings");
        contains(body, "Continue this section under the heading: Notes");
        contains(body, "Line \\\"one\\\"\\\\path");
        check(tidy.instruction().length() + tidy.chunk.length()
                + tidy.maxTokens() * RewriteRequest.CHARS_PER_TOKEN
                <= tidy.contextCharacterBudget());
        equal(RewriteRequest.CONTEXT_TOKENS, 2048);
        equal(RewriteRequest.TIDY_SOURCE_CHARS + RewriteRequest.INSTRUCTION_CHARS
                + RewriteRequest.TIDY_MAX_TOKENS * RewriteRequest.CHARS_PER_TOKEN, 5500);
        equal(RewriteRequest.SHORTEN_SOURCE_CHARS + RewriteRequest.INSTRUCTION_CHARS
                + RewriteRequest.SHORTEN_MAX_TOKENS * RewriteRequest.CHARS_PER_TOKEN, 5500);
        equal(RewriteRequest.MAX_CALLS, 16);
        equal(10, RewriteModel.estimatedCalls(20_000, RewriteRequest.Mode.SHORTEN));
        equal(10, RewriteModel.estimatedCalls(20_000, RewriteRequest.Mode.TIDY));
        for (RewriteRequest.Mode mode : RewriteRequest.Mode.values()) {
            for (RewriteRequest.Shape shape : RewriteRequest.Shape.values()) {
                RewriteRequest request = new RewriteRequest(mode, shape, "Source note.", "");
                String json = RewriteModel.requestJson(request);
                contains(json, mode == RewriteRequest.Mode.TIDY
                        ? "Preserve every fact" : "about 40 percent");
                contains(json, shape == RewriteRequest.Shape.PROSE
                        ? "plain paragraphs" : mode == RewriteRequest.Mode.SHORTEN
                            ? "Markdown bullet list" : "Markdown ## headings");
                contains(json, "\"max_tokens\":" + request.maxTokens());
            }
        }
    }

    private static void chunking() {
        String text = "First sentence. Second sentence.\n\nThird paragraph with enough words.";
        List<String> chunks = RewriteChunker.split(text, 22);
        equal(text, String.join("", chunks));
        for (String chunk : chunks) check(!chunk.isEmpty() && chunk.length() <= 22);
        check(chunks.get(0).endsWith("."));
        String astral = "1234567\ud83d\ude00tail";
        List<String> pair = RewriteChunker.split(astral, 8);
        equal(astral, String.join("", pair));
        check(!Character.isHighSurrogate(pair.get(0).charAt(pair.get(0).length() - 1)));
        String fenced = "head\n```txt\n0123456789\n```\nend";
        List<String> fencedChunks = RewriteChunker.split(fenced, 24);
        equal(fenced, String.join("", fencedChunks));
        check(fencedChunks.get(1).contains("```txt\n0123456789\n```"));
        try {
            RewriteChunker.split("x", 0);
            throw new AssertionError("zero limit accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static void parsingAndPostProcessing() throws Exception {
        equal("A \"quote\"\nand snowman ☃", RewriteModel.parseReply(
                "{\"choices\":[{\"message\":{\"content\":\"A \\\"quote\\\"\\nand snowman \\u2603\"}}]}"));
        try {
            RewriteModel.parseReply("{\"choices\":[]}");
            throw new AssertionError("missing choice accepted");
        } catch (IOException expected) { }
        String source = "Avery might arrive at 6.";
        equal("Avery might arrive at 6.", RewritePostProcess.clean(
                "Here is the tidied version:\n```\nAvery might arrive at 6.\n```", source));
        equal("Here are the 3 actions:\nDone", RewritePostProcess.clean(
                "Here are the 3 actions:\nDone", "Other"));
        equal("```\ncode\n```", RewritePostProcess.clean("```\ncode\n```", "```\ncode\n```"));
    }

    private static void rejectsTruncatedChoice() throws Exception {
        String complete = "{\"message\":{\"content\":\"Finished.\"},\"finish_reason\":\"stop\"}";
        String truncated = "{\"finish_reason\":\"length\",\"message\":{\"content\":\"Partial\"}}";
        equal("Finished.", RewriteModel.parseReply(
                "{\"choices\":[" + complete + "," + truncated + "]}"));
        try {
            RewriteModel.rewrite("Original text.", RewriteRequest.Mode.TIDY,
                    RewriteRequest.Shape.PROSE, body -> RewriteModel.parseReply(
                            "{\"choices\":[" + truncated + "," + complete + "]}"));
            throw new AssertionError("Truncated reply reached the preview");
        } catch (RewriteModel.IncompleteReply expected) { }
        equal("Finished.", RewriteModel.parseReply(
                "{\"choices\":[{\"message\":{\"content\":\"Finished.\","
                + "\"finish_reason\":\"length\"},\"finish_reason\":null}]}"));
    }

    private static void requiresBulletsForStructuredShorten() throws Exception {
        try {
            RewriteModel.rewrite("Original text.", RewriteRequest.Mode.SHORTEN,
                    RewriteRequest.Shape.STRUCTURED, body -> "Shorter prose.");
            throw new AssertionError("Prose reply reached the bullet preview");
        } catch (RewriteModel.MissingBullets expected) { }
        equal("- Shorter item.", RewriteModel.rewrite("Original text.", RewriteRequest.Mode.SHORTEN,
                RewriteRequest.Shape.STRUCTURED, body -> "- Shorter item."));
    }

    private static void rewritesText() throws Exception {
        String original = "Original text.";
        String result = RewriteModel.rewrite(original, RewriteRequest.Mode.TIDY,
                RewriteRequest.Shape.PROSE, body -> {
                    contains(body, "Original text.");
                    return RewriteModel.parseReply(
                            "{\"choices\":[{\"message\":{\"content\":\"Rewritten text.\"}}]}");
                });
        equal("Rewritten text.", result);
    }

    private static void rewriteUndo() {
        String original = "  first line\r\n\r\nsecond line  ";
        RewriteUndo undo = new RewriteUndo(original);
        equal(original, undo.restore());
    }

    private static void contains(String whole, String part) {
        if (!whole.contains(part)) throw new AssertionError("missing " + part + " in " + whole);
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static void headingsCarriedBetweenParts() throws Exception {
        int[] calls = {0};
        String longHeading = RewriteModel.rewrite("a".repeat(4400), RewriteRequest.Mode.TIDY,
                RewriteRequest.Shape.STRUCTURED,
                request -> ++calls[0] == 1 ? "## " + "h".repeat(400) + "\n- part one" : "- part two");
        equal(2, calls[0]);
        contains(longHeading, "- part two");

        java.util.List<String> requests = new java.util.ArrayList<>();
        RewriteModel.rewrite("a".repeat(5000), RewriteRequest.Mode.TIDY, RewriteRequest.Shape.STRUCTURED,
                request -> {
                    requests.add(request);
                    return requests.size() == 1 ? "## Architecture\n- one" : "- next";
                });
        equal(3, requests.size());
        contains(requests.get(2), "Continue this section under the heading: Architecture");
    }
}
