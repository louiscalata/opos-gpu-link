package os.opos.launcher;

/**
 * Cleans model summary rewrites.
 */
final class SummaryPostProcess {
    private SummaryPostProcess() {
    }

    static String clean(String raw) {
        if (raw == null) {
            return "";
        }

        String text = raw.trim();
        if (text.length() == 0) {
            return "";
        }

        String[] lines = splitLines(text);
        if (lines.length >= 2 && lines[0].startsWith("```") && "```".equals(lines[lines.length - 1])) {
            lines = slice(lines, 1, lines.length - 1);
        }

        int index = 0;
        int removed = 0;
        while (removed < 2) {
            while (index < lines.length && isBlankLine(lines[index])) {
                index++;
            }
            if (index >= lines.length) {
                break;
            }
            if (!isPreambleLine(lines[index])) {
                break;
            }
            removed++;
            index++;
            while (index < lines.length && isBlankLine(lines[index])) {
                index++;
            }
        }

        StringBuilder out = new StringBuilder();
        for (int i = index; i < lines.length; i++) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(lines[i]);
        }
        return out.toString().trim();
    }

    private static String[] splitLines(String text) {
        int count = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                count++;
            }
        }

        String[] lines = new String[count];
        int lineStart = 0;
        int lineIndex = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i == text.length() || text.charAt(i) == '\n') {
                lines[lineIndex++] = rtrim(text.substring(lineStart, i));
                lineStart = i + 1;
            }
        }
        return lines;
    }

    private static String rtrim(String text) {
        int end = text.length();
        while (end > 0) {
            char c = text.charAt(end - 1);
            if (c != '\r' && c != ' ' && c != '\t' && c != '\f') {
                break;
            }
            end--;
        }
        return text.substring(0, end);
    }

    private static String[] slice(String[] lines, int from, int toExclusive) {
        int size = toExclusive - from;
        String[] out = new String[size];
        for (int i = 0; i < size; i++) {
            out[i] = lines[from + i];
        }
        return out;
    }

    private static boolean isBlankLine(String line) {
        return line.length() == 0;
    }

    private static boolean isPreambleLine(String line) {
        if (containsDigit(line)) {
            return false;
        }

        String lower = line.trim().toLowerCase();
        if (lower.length() == 0) {
            return false;
        }

        boolean starts = lower.startsWith("here is")
                || lower.startsWith("here's")
                || lower.startsWith("here are")
                || lower.startsWith("sure")
                || lower.startsWith("certainly")
                || lower.startsWith("of course")
                || lower.startsWith("okay")
                || lower.startsWith("ok,");

        if (!starts) {
            return false;
        }

        if (lower.endsWith(":")) {
            return true;
        }

        return lower.length() < 80
                && (contains(lower, "summary")
                || contains(lower, "rewrite")
                || contains(lower, "version")
                || contains(lower, "tidied"));
    }

    private static boolean containsDigit(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(String text, String needle) {
        return text.indexOf(needle) >= 0;
    }
}
