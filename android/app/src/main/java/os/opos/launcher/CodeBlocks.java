package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Copy is offered for every non-empty fenced block the parser recognises. */
final class CodeBlocks {
    static final int PREVIEW_CHARS = 40;

    static final class Part {
        final boolean code;
        final String raw, text;
        final boolean closed, copyable, provisional;
        final int position, count;

        private Part(boolean code, String raw, String text, boolean closed, boolean copyable,
                     boolean provisional, int position, int count) {
            this.code = code;
            this.raw = raw;
            this.text = text;
            this.closed = closed;
            this.copyable = copyable;
            this.provisional = provisional;
            this.position = position;
            this.count = count;
        }
    }

    private CodeBlocks() {}

    /** arriving: the answer is open. provisional: the renderer hides a partial closing fence on the last line. */
    static List<Part> parts(String raw, boolean arriving, boolean provisional) {
        return parts(raw, arriving, provisional, true);
    }

    static List<Part> parts(String raw, boolean arriving, boolean provisional, boolean split) {
        if (!split) {
            return Collections.singletonList(new Part(false, raw == null ? "" : raw, "",
                    false, false, provisional, 0, 0));
        }
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        String source = LeadingWhitespace.stripAnswerStart(
                raw.replace("\r\n", "\n").replace('\r', '\n'));
        List<String> lines = Arrays.asList(source.split("\n", -1));
        List<Part> parts = new ArrayList<>();
        int proseStart = 0;
        int codeStart = 0;
        int count = 0;
        char fence = 0;
        int width = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (fence == 0) {
                width = fenceLength(line, (char) 0, 3, false);
                if (width > 0) {
                    fence = LeadingWhitespace.strip(line).charAt(0);
                    codeStart = i;
                }
                continue;
            }
            boolean last = i == lines.size() - 1;
            boolean partial = last && (arriving || provisional) && fenceLength(line, fence, 1, true) > 0;
            boolean closed = !partial && fenceLength(line, fence, width, true) > 0;
            if (!closed && !last) continue;

            String body = trimmedLines(lines, codeStart + 1, closed || partial ? i : i + 1, true);
            if (!body.isEmpty()) {
                addProse(parts, lines, proseStart, codeStart, false);
                boolean copyable = closed || !arriving;
                parts.add(new Part(true, String.join("\n", lines.subList(codeStart, i + 1)),
                        body, closed, copyable, provisional && last, copyable ? ++count : 0, 0));
                proseStart = i + 1;
            }
            fence = 0;
        }
        addProse(parts, lines, proseStart, lines.size(), provisional);

        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            parts.set(i, new Part(part.code, part.raw, part.text, part.closed, part.copyable,
                    part.provisional, part.position, count));
        }
        return parts;
    }

    private static void addProse(List<Part> parts, List<String> lines, int start, int end,
                                 boolean provisional) {
        String raw = trimmedLines(lines, start, end, end < lines.size());
        if (!raw.isEmpty()) parts.add(new Part(false, raw, "", false, false, provisional, 0, 0));
    }

    private static String trimmedLines(List<String> lines, int start, int end, boolean trimEnd) {
        while (start < end && lines.get(start).trim().isEmpty()) start++;
        if (trimEnd) {
            while (end > start && lines.get(end - 1).trim().isEmpty()) end--;
        }
        return String.join("\n", lines.subList(start, end));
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
