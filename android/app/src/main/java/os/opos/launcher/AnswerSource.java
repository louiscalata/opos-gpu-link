package os.opos.launcher;

import java.util.regex.Pattern;

final class AnswerSource {
    private static final Pattern MIXED_NEWLINES = Pattern.compile("\\r\\n|\\r|\\n");

    final String[] lines;
    final int[] starts;
    private final String raw;

    AnswerSource(String raw, boolean answerStart) {
        this.raw = raw == null ? "" : raw;
        String source = answerStart ? LeadingWhitespace.stripAnswerStart(this.raw) : this.raw;
        lines = splitLines(source);
        starts = new int[lines.length];
        starts[0] = this.raw.length() - source.length();
        for (int i = 1; i < lines.length; i++) {
            int newline = lineEnd(i - 1);
            starts[i] = newline + (this.raw.charAt(newline) == '\r'
                    && newline + 1 < this.raw.length() && this.raw.charAt(newline + 1) == '\n' ? 2 : 1);
        }
    }

    static String[] splitLines(String source) {
        return source.indexOf('\r') < 0 ? source.split("\n", -1) : MIXED_NEWLINES.split(source, -1);
    }

    int lineEnd(int line) {
        return starts[line] + lines[line].length();
    }

    String slice(int start, int end) {
        return start == end ? "" : raw.substring(starts[start], lineEnd(end - 1));
    }
}
