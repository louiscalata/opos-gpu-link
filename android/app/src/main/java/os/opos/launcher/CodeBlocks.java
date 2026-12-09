package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Copy is offered for every non-empty fenced block the parser recognises. */
final class CodeBlocks {
    static final int PREVIEW_CHARS = 40;

    static final class Part {
        final boolean code;
        final String raw, text;
        final boolean closed, copyable, provisional;
        final int position, count, sourceStart;

        private Part(boolean code, String raw, String text, boolean closed, boolean copyable,
                     boolean provisional, int position, int count, int sourceStart) {
            this.code = code;
            this.raw = raw;
            this.text = text;
            this.closed = closed;
            this.copyable = copyable;
            this.provisional = provisional;
            this.position = position;
            this.count = count;
            this.sourceStart = sourceStart;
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
                    false, false, provisional, 0, 0, 0));
        }
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        AnswerSource source = new AnswerSource(raw, true);
        String[] lines = source.lines;
        List<Part> parts = new ArrayList<>();
        int proseStart = 0;
        int codeStart = 0;
        int count = 0;
        char fence = 0;
        int width = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (fence == 0) {
                width = fenceLength(line, (char) 0, 3, false);
                if (width > 0) {
                    fence = LeadingWhitespace.strip(line).charAt(0);
                    codeStart = i;
                }
                continue;
            }
            boolean last = i == lines.length - 1;
            boolean partial = last && (arriving || provisional) && fenceLength(line, fence, 1, true) > 0;
            boolean closed = !partial && fenceLength(line, fence, width, true) > 0;
            if (!closed && !last) continue;

            String body = source.slice(codeStart + 1, closed || partial ? i : i + 1);
            if (!LeadingWhitespace.strip(body.trim()).isEmpty()) {
                addProse(parts, source, proseStart, codeStart, false);
                boolean copyable = closed || !arriving;
                parts.add(new Part(true, source.slice(codeStart, i + 1), body, closed, copyable,
                        provisional && last, copyable ? ++count : 0, 0, source.starts[codeStart]));
                proseStart = i + 1;
            }
            fence = 0;
        }
        addProse(parts, source, proseStart, lines.length, provisional);

        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            parts.set(i, new Part(part.code, part.raw, part.text, part.closed, part.copyable,
                    part.provisional, part.position, count, part.sourceStart));
        }
        return parts;
    }

    private static void addProse(List<Part> parts, AnswerSource source, int start, int end,
                                 boolean provisional) {
        while (start < end && source.lines[start].trim().isEmpty()) start++;
        if (end < source.lines.length) {
            while (end > start && source.lines[end - 1].trim().isEmpty()) end--;
        }
        if (start < end) parts.add(new Part(false, source.slice(start, end), "", false, false,
                provisional, 0, 0, source.starts[start]));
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
        for (String line : AnswerSource.splitLines(block)) {
            String preview = LeadingWhitespace.strip(line.trim());
            if (preview.isEmpty()) continue;
            if (preview.codePointCount(0, preview.length()) > PREVIEW_CHARS) {
                return preview.substring(0, preview.offsetByCodePoints(0, PREVIEW_CHARS - 1)) + "…";
            }
            return preview;
        }
        return "";
    }
}
