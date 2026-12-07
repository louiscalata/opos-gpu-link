package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Copy is offered for every non-empty fenced block the parser recognises. */
final class CodeBlocks {
    static final int PREVIEW_CHARS = 40;

    static final class Result {
        static final Result NONE = new Result(Collections.emptyList(), false);

        final List<String> blocks;
        final boolean openBlock;

        Result(List<String> blocks, boolean openBlock) {
            this.blocks = Collections.unmodifiableList(new ArrayList<>(blocks));
            this.openBlock = openBlock;
        }

        boolean visible() {
            return !blocks.isEmpty();
        }

        boolean needsChooser() {
            return blocks.size() > 1 || openBlock && visible();
        }

        boolean sameAs(Result other) {
            return other != null && openBlock == other.openBlock && blocks.equals(other.blocks);
        }
    }

    private CodeBlocks() {}

    /** arriving: the answer is open. provisional: the renderer hides a partial closing fence on the last line. */
    static Result read(String raw, boolean arriving, boolean provisional) {
        if (raw == null || raw.isEmpty()) return Result.NONE;
        String source = LeadingWhitespace.stripAnswerStart(
                raw.replace("\r\n", "\n").replace('\r', '\n'));
        String[] lines = source.split("\n", -1);
        List<String> blocks = new ArrayList<>();
        List<String> body = new ArrayList<>();
        char fence = 0;
        int width = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (fence == 0) {
                width = fenceLength(line, (char) 0, 3, false);
                if (width > 0) fence = LeadingWhitespace.strip(line).charAt(0);
                continue;
            }
            if ((arriving || provisional) && i == lines.length - 1 && fenceLength(line, fence, 1, true) > 0) {
                break;
            }
            if (fenceLength(line, fence, width, true) > 0) {
                addBlock(blocks, body);
                body.clear();
                fence = 0;
                continue;
            }
            if (!body.isEmpty() || !line.trim().isEmpty()) body.add(line);
        }

        if (!arriving) addBlock(blocks, body);
        boolean openBlock = arriving && !body.isEmpty();
        return blocks.isEmpty() && !openBlock ? Result.NONE : new Result(blocks, openBlock);
    }

    private static void addBlock(List<String> blocks, List<String> body) {
        int end = body.size();
        while (end > 0 && body.get(end - 1).trim().isEmpty()) end--;
        if (end == 0) return;

        blocks.add(String.join("\n", body.subList(0, end)));
    }

    private static int fenceLength(String line, char expected, int minimum,
                                   boolean closing) {
        int start = 0;
        while (start < line.length() && start < 4 && line.charAt(start) == ' ') start++;
        if (start > 3 || start == line.length()) return 0;
        char marker = line.charAt(start);
        if (expected == 0 ? marker != '`' && marker != '~' : marker != expected) return 0;
        int end = start;
        while (end < line.length() && line.charAt(end) == marker) end++;
        if (end - start < minimum || closing && !line.substring(end).trim().isEmpty()) return 0;
        return end - start;
    }

    static String preview(String block) {
        for (String line : block.split("\n", -1)) {
            String preview = line.trim();
            if (preview.isEmpty()) continue;
            if (preview.codePointCount(0, preview.length()) > PREVIEW_CHARS) {
                return preview.substring(0, preview.offsetByCodePoints(0, PREVIEW_CHARS - 1)) + "…";
            }
            return preview;
        }
        return "";
    }
}
