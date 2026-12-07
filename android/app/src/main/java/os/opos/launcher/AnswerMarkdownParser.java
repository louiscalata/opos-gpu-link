package os.opos.launcher;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** A deliberately small, text-only Markdown parser for model answers. */
final class AnswerMarkdownParser {
    static final int BOLD = 1;
    static final int ITALIC = 2;
    static final int CODE = 3;
    private static final int MAX_NESTING = 8;
    private static final String TABLE_CELL_SEPARATOR = "  ·  ";

    static final class Mark {
        final int start;
        final int end;
        final int kind;

        Mark(int start, int end, int kind) {
            this.start = start;
            this.end = end;
            this.kind = kind;
        }
    }

    static final class ListItem {
        final int start;
        final int end;
        final String prefix;
        final int depth;
        final int indent;

        ListItem(int start, int end, String prefix, int indent, int depth) {
            this.start = start;
            this.end = end;
            this.prefix = prefix;
            this.indent = indent;
            this.depth = depth;
        }
    }

    static final class Quote {
        final int start;
        final int end;

        Quote(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    static final class Result {
        final String text;
        final List<Mark> marks;
        final List<ListItem> lists;
        final List<Quote> quotes;

        Result(String text, List<Mark> marks, List<ListItem> lists, List<Quote> quotes) {
            this.text = text;
            this.marks = marks;
            this.lists = lists;
            this.quotes = quotes;
        }
    }

    private static final class LineFormat {
        final boolean heading;
        final boolean tableHeader;
        final boolean code;
        final boolean quote;
        final String listPrefix;
        final int listIndent;
        final int listDepth;
        final int blockStart;

        LineFormat(boolean heading, boolean tableHeader, boolean code, boolean quote,
                   String listPrefix, int listIndent, int listDepth, int blockStart) {
            this.heading = heading;
            this.tableHeader = tableHeader;
            this.code = code;
            this.quote = quote;
            this.listPrefix = listPrefix;
            this.listIndent = listIndent;
            this.listDepth = listDepth;
            this.blockStart = blockStart;
        }
    }

    private AnswerMarkdownParser() {}

    /** Only built when translating between a reader layout and the original answer. */
    private static final class SourceMap {
        final AnswerSource source;
        final List<Integer> blockOffsets = new ArrayList<>();
        final BitSet kept = new BitSet();
        final BitSet dropped = new BitSet();
        int lineEnd;

        SourceMap(AnswerSource source) {
            this.source = source;
            lineEnd = source.starts[0];
        }

        void addLine(int line, int bodyStart, int length, int prefixLength, boolean newline) {
            if (newline) blockOffsets.add(lineEnd);
            int start = source.starts[line];
            lineEnd = source.lineEnd(line);
            if (bodyStart < 0) {
                String row = source.lines[line].trim();
                start += source.lines[line].indexOf('|');
                int left = 0;
                for (int right = row.indexOf('|', 1); right >= 0; right = row.indexOf('|', left + 1)) {
                    if (left > 0) {
                        for (int i = 0; i < TABLE_CELL_SEPARATOR.length(); i++) blockOffsets.add(start + left);
                    }
                    int from = left + 1;
                    int to = right;
                    while (from < to && row.charAt(from) <= ' ') from++;
                    while (from < to && row.charAt(to - 1) <= ' ') to--;
                    for (int i = from; i < to; i++) blockOffsets.add(start + i);
                    left = right;
                }
                return;
            }
            for (int i = 0; i < prefixLength; i++) {
                blockOffsets.add(start + Math.min(i, bodyStart - 1));
            }
            for (int i = 0; i < length - prefixLength; i++) {
                blockOffsets.add(start + bodyStart + i);
            }
        }

        int[] offsets() {
            int[] result = new int[kept.cardinality() - dropped.cardinality() + 1];
            int rendered = 0;
            int output = 0;
            for (int i = kept.nextSetBit(0); i >= 0; i = kept.nextSetBit(i + 1)) {
                if (!dropped.get(rendered++)) result[output++] = blockOffsets.get(i);
            }
            result[output] = lineEnd;
            return result;
        }
    }

    static Result parse(String raw) {
        return parse(raw, true, true);
    }

    static Result parse(String raw, boolean answer) {
        return parse(raw, answer, false);
    }

    static Result parse(String raw, boolean answer, boolean provisional) {
        return parse(raw, answer, provisional, true);
    }

    static Result parse(String raw, boolean answer, boolean provisional, boolean answerStart) {
        return parse(new AnswerSource(raw, answerStart), answer, provisional, null);
    }

    static int[] sourceOffsets(String raw, boolean provisional, boolean answerStart) {
        AnswerSource source = new AnswerSource(raw, answerStart);
        SourceMap mapping = new SourceMap(source);
        parse(source, true, provisional, mapping);
        return mapping.offsets();
    }

    private static Result parse(AnswerSource source, boolean answer, boolean provisional, SourceMap mapping) {
        StringBuilder blockText = new StringBuilder(source.lineEnd(source.lines.length - 1) - source.starts[0]);
        List<LineFormat> lines = new ArrayList<>();
        BitSet leadStars = new BitSet();
        String[] sourceLines = source.lines;
        boolean previousNestedOrNumbered = false;
        char fence = 0;
        int fenceWidth = 0;
        int tableColumns = 0;
        for (int lineIndex = 0; lineIndex < sourceLines.length; lineIndex++) {
            String line = sourceLines[lineIndex];
            boolean provisionalLine = provisional && lineIndex == sourceLines.length - 1;
            if (fence != 0) {
                if (provisionalLine && fenceLength(line, fence, 1, true) > 0) {
                    addLine(blockText, lines, "", false, false, true, false, null, 0, 0,
                            mapping, lineIndex, 0);
                } else if (fenceLength(line, fence, fenceWidth, true) > 0) {
                    fence = 0;
                    fenceWidth = 0;
                } else {
                    addLine(blockText, lines, line, false, false, true, false,
                            null, 0, 0, mapping, lineIndex, 0);
                }
                previousNestedOrNumbered = false;
                continue;
            }
            int openingWidth = fenceLength(line, (char) 0, 3, false);
            if (openingWidth > 0) {
                fence = LeadingWhitespace.strip(line).charAt(0);
                fenceWidth = openingWidth;
                tableColumns = 0;
                previousNestedOrNumbered = false;
                if (provisionalLine) {
                    addLine(blockText, lines, "", false, false, false, false, null, 0, 0,
                            mapping, lineIndex, 0);
                }
                continue;
            }
            if (provisionalLine && fenceLength(line, (char) 0, 1, true) > 0) {
                addLine(blockText, lines, "", false, false, false, false, null, 0, 0,
                        mapping, lineIndex, 0);
                continue;
            }
            if (isHorizontalRule(line)) {
                addLine(blockText, lines, "", false, false, false, false,
                        null, 0, 0, mapping, lineIndex, 0);
                tableColumns = 0;
                previousNestedOrNumbered = false;
                continue;
            }
            List<String> cells = tableCells(line);
            if (tableColumns > 0) {
                if (cells != null && cells.size() == tableColumns) {
                    addLine(blockText, lines, String.join(TABLE_CELL_SEPARATOR, cells), false,
                            false, false, false, null, 0, 0, mapping, lineIndex, -1);
                    previousNestedOrNumbered = false;
                    continue;
                }
                tableColumns = 0;
            }
            if (cells != null && lineIndex + 1 < sourceLines.length
                    && isTableSeparator(sourceLines[lineIndex + 1], cells.size())) {
                addLine(blockText, lines, String.join(TABLE_CELL_SEPARATOR, cells), false,
                        true, false, false, null, 0, 0, mapping, lineIndex, -1);
                tableColumns = cells.size();
                previousNestedOrNumbered = false;
                lineIndex++;
                continue;
            }
            boolean quote = line.startsWith("> ");
            if (quote) line = line.substring(2);
            int bodyStart = 0;
            boolean heading = false;
            String listPrefix = null;
            int listIndent = 0;
            int listDepth = 0;
            boolean numbered = false;

            int hashes = 0;
            if (!quote) {
                while (hashes < line.length() && hashes < 6 && line.charAt(hashes) == '#') {
                    hashes++;
                }
                if (hashes > 0 && hashes < line.length() && line.charAt(hashes) == ' ') {
                    heading = true;
                    bodyStart = hashes + 1;
                } else {
                    int indent = 0;
                    while (indent < line.length() && line.charAt(indent) == ' ') {
                        indent++;
                    }
                    if (indent <= 4) {
                        int markerEnd = indent;
                        boolean bullet = false;
                        if (markerEnd < line.length()
                                && (line.charAt(markerEnd) == '-'
                                || line.charAt(markerEnd) == '*'
                                || line.charAt(markerEnd) == '+')) {
                            bullet = true;
                            markerEnd++;
                        } else {
                            while (markerEnd < line.length()
                                    && Character.isDigit(line.charAt(markerEnd))) {
                                markerEnd++;
                            }
                            if (markerEnd > indent && markerEnd < line.length()
                                    && (line.charAt(markerEnd) == '.'
                                    || line.charAt(markerEnd) == ')')) {
                                markerEnd++;
                            } else {
                                markerEnd = indent;
                            }
                        }
                        if ((indent != 1 || bullet) && markerEnd > indent
                                && markerEnd < line.length()
                                && isListSpace(line.charAt(markerEnd))) {
                            bodyStart = markerEnd + 1;
                            while (bodyStart < line.length()
                                    && isListSpace(line.charAt(bodyStart))) {
                                bodyStart++;
                            }
                            listPrefix = line.substring(0, indent)
                                    + (bullet ? "• " : line.substring(indent, markerEnd) + " ");
                            listIndent = indent;
                            listDepth = bullet && indent >= 1 && indent <= 3
                                    ? (previousNestedOrNumbered ? 1 : 0) : indent / 2;
                            numbered = !bullet;
                        }
                    }
                }
            }

            if (listPrefix != null && !provisionalLine && plainBoldLead(line, bodyStart)) {
                leadStars.set(lines.size());
            }
            addLine(blockText, lines, (listPrefix == null ? "" : listPrefix)
                    + line.substring(bodyStart), heading, false, false, quote,
                    listPrefix, listIndent, listDepth, mapping, lineIndex, bodyStart + (quote ? 2 : 0));
            previousNestedOrNumbered = listPrefix != null && (numbered || listDepth > 0);
        }

        // Inline markers can span lines; block prefixes cannot. Parsing the joined
        // text lets an unfinished span keep its style while the answer grows.
        // Fenced code segments bypass inline parsing entirely.
        StringBuilder text = new StringBuilder(blockText.length());
        List<Mark> marks = new ArrayList<>();
        List<ListItem> lists = new ArrayList<>();
        List<Quote> quotes = new ArrayList<>();
        String joined = blockText.toString();
        int lastContent = joined.length();
        while (lastContent > 0 && Character.isWhitespace(joined.charAt(lastContent - 1))) {
            lastContent--;
        }
        int tailStart = joined.lastIndexOf('\n', lastContent - 1) + 1;
        if (!lines.isEmpty()) {
            int segmentStart = 0;
            boolean code = lines.get(0).code;
            for (int i = 1; i <= lines.size(); i++) {
                if (i < lines.size() && lines.get(i).code == code) continue;
                int segmentEnd = i == lines.size() ? joined.length() : lines.get(i).blockStart;
                if (code) {
                    int start = text.length();
                    append(text, joined, segmentStart, segmentEnd, mapping);
                    if (text.length() > start) marks.add(new Mark(start, text.length(), CODE));
                } else {
                    appendInline(joined, segmentStart, segmentEnd, text, marks, 0,
                            provisional && i == lines.size() ? tailStart : joined.length(), answer, mapping);
                }
                if (i < lines.size()) {
                    segmentStart = segmentEnd;
                    code = lines.get(i).code;
                }
            }
        }
        int renderedStart = 0;
        int lineIndex = -1;
        List<int[]> unclosedLeads = new ArrayList<>();
        for (LineFormat format : lines) {
            lineIndex++;
            int newline = text.indexOf("\n", renderedStart);
            int renderedEnd = newline < 0 ? text.length() : newline;
            if ((format.heading || format.tableHeader) && renderedEnd > renderedStart) {
                marks.add(new Mark(renderedStart, renderedEnd, BOLD));
            }
            int paragraphEnd = newline < 0 ? renderedEnd : newline + 1;
            if (answer && format.listPrefix != null && leadStars.get(lineIndex)) {
                int lead = unclosedLead(text, renderedEnd,
                        renderedStart + format.listPrefix.length());
                if (lead >= 0) unclosedLeads.add(new int[] {renderedStart, lead, renderedEnd});
            }
            if (format.listPrefix != null) {
                if (paragraphEnd > renderedStart) {
                    lists.add(new ListItem(renderedStart, paragraphEnd,
                                           format.listPrefix, format.listIndent,
                                           format.listDepth));
                }
            }
            if (format.quote && paragraphEnd > renderedStart) {
                quotes.add(new Quote(renderedStart, paragraphEnd));
            }
            if (newline < 0) break;
            renderedStart = newline + 1;
        }
        if (!unclosedLeads.isEmpty()) closeLeads(text, marks, lists, quotes, unclosedLeads, mapping);
        return new Result(text.toString(), marks, lists, quotes);
    }

    /** A source list body that is "**" then text with no other asterisk, backtick or backslash. */
    private static boolean plainBoldLead(String line, int bodyStart) {
        if (!line.startsWith("**", bodyStart) || bodyStart + 2 >= line.length()) return false;
        char first = line.charAt(bodyStart + 2);
        if (Character.isWhitespace(first) || Character.isSpaceChar(first)) return false;
        for (int i = bodyStart + 2; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '*' || ch == '`' || ch == '\\') return false;
        }
        return true;
    }

    /**
     * Where a finished answer's list item still shows a literal "**" that opens bold with text
     * after it, or -1. Lines with more asterisks, backticks or backslashes are not touched.
     */
    private static int unclosedLead(StringBuilder text, int lineEnd, int body) {
        if (body + 2 >= lineEnd || text.charAt(body) != '*' || text.charAt(body + 1) != '*'
                || Character.isWhitespace(text.charAt(body + 2))
                || Character.isSpaceChar(text.charAt(body + 2))) return -1;
        for (int i = body + 2; i < lineEnd; i++) {
            char ch = text.charAt(i);
            if (ch == '*' || ch == '`' || ch == '\\') return -1;
        }
        return body;
    }

    /**
     * Drops the literal "**" of each candidate (lineStart, body, lineEnd, in text order) and bolds
     * the rest of its line, in one pass. A candidate that any span already covers is skipped: the
     * parser left its stars literal because a code span or another span owns the line.
     */
    private static void closeLeads(StringBuilder text, List<Mark> marks, List<ListItem> lists,
                                   List<Quote> quotes, List<int[]> candidates, SourceMap mapping) {
        int[] covered = new int[text.length() + 2];
        for (Mark mark : marks) {
            covered[Math.min(mark.start, text.length())]++;
            covered[Math.min(mark.end, text.length())]--;
        }
        int running = 0;
        int[] before = new int[text.length() + 2];
        for (int i = 0; i <= text.length(); i++) {
            running += covered[i];
            before[i + 1] = before[i] + (running > 0 ? 1 : 0);
        }
        List<int[]> leads = new ArrayList<>();
        for (int[] candidate : candidates) {
            if (before[candidate[2]] - before[candidate[0]] == 0) leads.add(candidate);
        }
        if (leads.isEmpty()) return;
        int[] bodies = new int[leads.size()];
        StringBuilder result = new StringBuilder(text.length());
        List<Mark> bold = new ArrayList<>();
        int copied = 0;
        for (int k = 0; k < bodies.length; k++) {
            int body = leads.get(k)[1];
            int end = leads.get(k)[2];
            while (end > body + 2 && Character.isWhitespace(text.charAt(end - 1))) end--;
            bodies[k] = body;
            if (mapping != null) mapping.dropped.set(body, body + 2);
            result.append(text, copied, body);
            copied = body + 2;
            bold.add(new Mark(body - 2 * k, end - 2 * (k + 1), BOLD));
        }
        result.append(text, copied, text.length());
        for (int i = 0; i < marks.size(); i++) {
            Mark mark = marks.get(i);
            marks.set(i, new Mark(shifted(mark.start, bodies), shifted(mark.end, bodies), mark.kind));
        }
        for (int i = 0; i < lists.size(); i++) {
            ListItem item = lists.get(i);
            lists.set(i, new ListItem(shifted(item.start, bodies), shifted(item.end, bodies),
                    item.prefix, item.indent, item.depth));
        }
        for (int i = 0; i < quotes.size(); i++) {
            Quote quote = quotes.get(i);
            quotes.set(i, new Quote(shifted(quote.start, bodies), shifted(quote.end, bodies)));
        }
        marks.addAll(bold);
        text.setLength(0);
        text.append(result);
    }

    /** Index after the removed "**" pairs that end at or before it. */
    private static int shifted(int index, int[] bodies) {
        int low = 0;
        int high = bodies.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (bodies[mid] + 2 <= index) low = mid + 1; else high = mid;
        }
        return index - 2 * low;
    }

    private static void addLine(StringBuilder text, List<LineFormat> lines, String body,
                                boolean heading, boolean tableHeader, boolean code,
                                boolean quote, String listPrefix, int listIndent,
                                int listDepth, SourceMap mapping, int lineIndex, int bodyStart) {
        if (mapping != null) mapping.addLine(lineIndex, bodyStart, body.length(),
                listPrefix == null ? 0 : listPrefix.length(), !lines.isEmpty());
        if (!lines.isEmpty()) text.append('\n');
        int start = text.length();
        text.append(body);
        lines.add(new LineFormat(heading, tableHeader, code, quote, listPrefix,
                listIndent, listDepth, start));
    }

    private static void append(StringBuilder text, String source, int start, int end, SourceMap mapping) {
        text.append(source, start, end);
        if (mapping != null) mapping.kept.set(start, end);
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

    private static List<String> tableCells(String line) {
        String trimmed = line.trim();
        if (trimmed.length() < 5 || trimmed.charAt(0) != '|'
                || trimmed.charAt(trimmed.length() - 1) != '|') return null;
        String[] parts = trimmed.substring(1, trimmed.length() - 1).split("\\|", -1);
        if (parts.length < 2) return null;
        List<String> cells = new ArrayList<>(parts.length);
        for (String part : parts) cells.add(part.trim());
        return cells;
    }

    private static boolean isTableSeparator(String line, int columns) {
        List<String> cells = tableCells(line);
        if (cells == null || cells.size() != columns) return false;
        for (String cell : cells) {
            if (!cell.matches(":?-{3,}:?")) return false;
        }
        return true;
    }

    private static void appendInline(String line, int from, int end, StringBuilder text,
                                     List<Mark> marks, int depth, int tailStart, boolean answer,
                                     SourceMap mapping) {
        if (depth >= MAX_NESTING) {
            append(text, line, from, end, mapping);
            return;
        }
        int i = from;
        int unclosed = 0;
        int lastBoldClose = answer ? lastPossibleBoldClose(line, from, end) : -1;
        boolean[] noBoldClose = {false};
        int trailingRun = end;
        if (end > tailStart) {
            char last = line.charAt(end - 1);
            if (last == '*' || last == '_' || last == '`') {
                while (trailingRun > tailStart && line.charAt(trailingRun - 1) == last) {
                    trailingRun--;
                }
                if (depth == 0 && last != '`' && ((last == '_' && end - trailingRun > 1)
                        || (trailingRun > from && !opensEmphasisAfter(
                                line.codePointBefore(trailingRun))))) {
                    trailingRun = end;
                }
            }
        }
        while (i < end) {
            char ch = line.charAt(i);
            if (ch == '\\' && i + 1 < end && escapable(line.charAt(i + 1), answer)) {
                append(text, line, i + 1, i + 2, mapping);
                i += 2;
                continue;
            }
            if (i >= trailingRun) return;
            int kind;
            String marker;
            if (ch == '`') {
                kind = CODE;
                marker = "`";
            } else if (ch == '*' && i + 1 < end && line.charAt(i + 1) == '*') {
                kind = BOLD;
                marker = "**";
            } else if (ch == '*' || (answer && ch == '_' && !adjacentMarker(line, i, from, end)
                    && (i == from || !Character.isLetterOrDigit(line.charAt(i - 1))))) {
                kind = ITALIC;
                marker = String.valueOf(ch);
            } else {
                append(text, line, i, i + 1, mapping);
                i++;
                continue;
            }

            int content = i + marker.length();
            boolean atTail = answer && i >= tailStart;
            if (kind != CODE && (content >= end
                    || Character.isWhitespace(line.charAt(content)))) {
                append(text, line, i, content, mapping);
                i += marker.length();
                continue;
            }

            // An unmatched backtick ends the text findClose skipped as code, so earlier
            // failed searches no longer hold after one.
            int flag = 1 << (ch == '_' ? CODE + 1 : kind);
            int close = (unclosed & flag) != 0 ? -1
                    : findClose(line, marker, content, end, tailStart, answer, lastBoldClose, noBoldClose);
            boolean canExtend = atTail && content < end && (kind == CODE
                    || (!Character.isWhitespace(line.charAt(content))
                    && !Character.isSpaceChar(line.charAt(content))
                    && (i == from || opensEmphasisAfter(line.codePointBefore(i)))));
            if (close < 0 && !canExtend) {
                if (kind == CODE) {
                    unclosed = 0;
                    noBoldClose[0] = false;
                } else {
                    unclosed |= flag;
                }
                append(text, line, i, content, mapping);
                i += marker.length();
                continue;
            }
            if (kind == CODE && close == content) {
                append(text, line, i, i + 2, mapping);
                i += 2;
                continue;
            }
            int start = text.length();
            int spanEnd = close < 0 ? end : close;
            if (kind == CODE) {
                append(text, line, content, spanEnd, mapping);
            } else {
                appendInline(line, content, spanEnd, text, marks, depth + 1,
                        close < 0 ? tailStart : end, answer, mapping);
            }
            if (text.length() > start) marks.add(new Mark(start, text.length(), kind));
            i = close < 0 ? end : close + marker.length();
        }
    }

    private static int lastPossibleBoldClose(String line, int from, int end) {
        for (int i = end - 2; i > from; i--) {
            if (line.startsWith("**", i) && (!Character.isWhitespace(line.charAt(i - 1))
                    || (i + 2 < end && line.charAt(i + 2) == '*'))) return i;
        }
        return -1;
    }

    private static int findClose(String line, String marker, int from, int end, int tailStart,
                                 boolean answer, int lastBoldClose, boolean[] noBoldClose) {
        boolean inCode = false;
        boolean innerItalic = false;
        for (int i = from; i + marker.length() <= end; i++) {
            if (line.charAt(i) == '\\' && i + 1 < end) {
                i++;
                continue;
            }
            if (marker.charAt(0) != '`' && line.charAt(i) == '`') {
                inCode = !inCode;
                continue;
            }
            if (inCode) continue;
            if (answer && marker.equals("**") && line.charAt(i) == '*') {
                if (innerItalic && line.startsWith("**", i)) {
                    if (i + 2 < end && line.charAt(i + 2) == '*') return i + 1;
                    if (i >= tailStart && i + 2 == end) return -1;
                }
                if (!adjacentMarker(line, i, from, end)) {
                    if (innerItalic && i > from && !Character.isWhitespace(line.charAt(i - 1))) {
                        innerItalic = false;
                    } else if (i + 1 < end && !Character.isWhitespace(line.charAt(i + 1))) {
                        innerItalic = true;
                    }
                }
            }
            if (answer && marker.equals("*") && line.startsWith("**", i) && i + 2 < end
                    && !Character.isWhitespace(line.charAt(i + 2))) {
                int boldEnd = noBoldClose[0] || i + 2 > lastBoldClose ? -1
                        : findClose(line, "**", i + 2, end, end, true, lastBoldClose, noBoldClose);
                if (boldEnd >= 0) {
                    i = boldEnd + 1;
                    continue;
                }
                noBoldClose[0] = true;
                if (i >= tailStart && line.charAt(end - 1) == '*') return -1;
            }
            if (!line.startsWith(marker, i)) continue;
            if (marker.length() == 1 && marker.charAt(0) != '`'
                    && adjacentMarker(line, i, from, end)) continue;
            if (marker.equals("_") && i + 1 < end
                    && Character.isLetterOrDigit(line.charAt(i + 1))) continue;
            if (marker.charAt(0) != '`' && (i == from
                    || Character.isWhitespace(line.charAt(i - 1)))) continue;
            return i;
        }
        return -1;
    }

    private static boolean opensEmphasisAfter(int before) {
        int type = Character.getType(before);
        return Character.isWhitespace(before) || Character.isSpaceChar(before)
                || type == Character.START_PUNCTUATION || type == Character.INITIAL_QUOTE_PUNCTUATION
                || before == '"' || before == '\'';
    }

    private static boolean adjacentMarker(String line, int i, int from, int end) {
        char marker = line.charAt(i);
        return (i > from && line.charAt(i - 1) == marker)
                || (i + 1 < end && line.charAt(i + 1) == marker);
    }

    private static boolean escapable(char ch, boolean answer) {
        return ch == '*' || (answer && ch == '_') || ch == '`' || ch == '\\';
    }

    private static boolean isListSpace(char ch) {
        return ch == ' ' || ch == '\t';
    }

    private static boolean isHorizontalRule(String line) {
        char marker = 0;
        int count = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (isListSpace(ch)) continue;
            if (ch != '-' && ch != '*' && ch != '_') return false;
            if (marker != 0 && ch != marker) return false;
            marker = ch;
            count++;
        }
        return count >= 3;
    }
}
