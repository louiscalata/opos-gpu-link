package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/** Lossless, non-overlapping chunk boundaries for Notes Rewrite. */
final class RewriteChunker {
    private RewriteChunker() {}

    static List<String> split(String source, int limit) {
        if (limit <= 0) throw new IllegalArgumentException("limit must be positive");
        List<String> chunks = new ArrayList<>();
        if (source == null || source.isEmpty()) return chunks;
        int start = 0;
        while (source.length() - start > limit) {
            int end = preferredBoundary(source, start, start + limit);
            end = preserveFence(source, start, end, limit);
            if (end <= start) end = safeBoundary(source, start + limit);
            chunks.add(source.substring(start, end));
            start = end;
        }
        chunks.add(source.substring(start));
        return chunks;
    }

    private static int preferredBoundary(String text, int start, int limit) {
        int paragraph = -1;
        int sentence = -1;
        int whitespace = -1;
        for (int i = start; i < limit; i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                whitespace = i + 1;
                if (c == '\n') {
                    int next = i + 1;
                    while (next < limit && (text.charAt(next) == ' ' || text.charAt(next) == '\t')) next++;
                    if (next < limit && text.charAt(next) == '\n') {
                        while (next < limit && text.charAt(next) == '\n') next++;
                        paragraph = next;
                    }
                }
            }
            if ((c == '.' || c == '?' || c == '!') && i + 1 < text.length()
                    && (Character.isWhitespace(text.charAt(i + 1)))) sentence = i + 1;
        }
        int chosen = paragraph > start ? paragraph : sentence > start ? sentence : whitespace;
        return safeBoundary(text, chosen > start ? chosen : limit);
    }

    private static int preserveFence(String text, int start, int boundary, int limit) {
        int open = -1;
        int close = -1;
        boolean inFence = false;
        int lineStart = 0;
        while (lineStart < text.length()) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) lineEnd = text.length();
            String line = text.substring(lineStart, lineEnd).trim();
            if (line.startsWith("```") && !inFence) {
                open = lineStart;
                inFence = true;
            } else if (line.equals("```") && inFence) {
                close = lineEnd < text.length() ? lineEnd + 1 : lineEnd;
                if (boundary > open && boundary < close) {
                    if (open > start) return open;
                    if (close - start <= limit) return close;
                }
                inFence = false;
                open = -1;
            }
            lineStart = lineEnd + 1;
        }
        return boundary;
    }

    private static int safeBoundary(String text, int boundary) {
        int end = Math.max(1, Math.min(text.length(), boundary));
        if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))
                && Character.isLowSurrogate(text.charAt(end))) end--;
        return end;
    }
}
