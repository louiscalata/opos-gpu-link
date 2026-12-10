package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

final class SearchQuery {
    /** Half-open code-point offsets in the original snippet. */
    record Span(int start, int end) {
        int utf16Start(String snippet) { return snippet.offsetByCodePoints(0, start); }
        int utf16End(String snippet) { return snippet.offsetByCodePoints(0, end); }
    }

    private record Token(String term, int start, int end) {}

    private final String text;
    private final Set<String> bareTerms;
    private final Set<String> terms;
    private final List<List<String>> phrases;

    private SearchQuery(String text, Set<String> bareTerms, List<List<String>> phrases) {
        this.text = text;
        this.bareTerms = bareTerms;
        this.phrases = Collections.unmodifiableList(phrases);
        Set<String> allTerms = new TreeSet<>(bareTerms);
        for (List<String> phrase : phrases) allTerms.addAll(phrase);
        terms = Collections.unmodifiableSet(allTerms);
    }

    static SearchQuery parse(String text) {
        Set<String> bare = new TreeSet<>();
        List<List<String>> phrases = new ArrayList<>();
        int start = 0;
        int open = -1;
        char closingQuote = 0;
        for (int i = 0; i < text.length(); i++) {
            char quote = text.charAt(i);
            if (open < 0) {
                if (quote == '"' || quote == '“') {
                    open = i;
                    closingQuote = quote == '"' ? '"' : '”';
                }
            } else if (quote == closingQuote) {
                bare.addAll(termsIn(text.substring(start, open)));
                List<String> phrase = termsIn(text.substring(open + 1, i));
                if (!phrase.isEmpty()) phrases.add(Collections.unmodifiableList(phrase));
                start = i + 1;
                open = -1;
            }
        }
        bare.addAll(termsIn(text.substring(start)));
        return new SearchQuery(text, bare, phrases);
    }

    static SearchQuery keywords(String text) {
        return new SearchQuery(text, new TreeSet<>(termsIn(text)), Collections.emptyList());
    }

    String text() { return text; }
    Set<String> terms() { return terms; }
    List<List<String>> phrases() { return phrases; }
    boolean isEmpty() { return terms.isEmpty(); }

    <T> List<T> resultsOr(List<T> existing, Supplier<List<T>> ranked) {
        return isEmpty() ? existing : ranked.get();
    }

    boolean matchesPhrases(List<String> fields) {
        if (phrases.isEmpty()) return true;
        List<List<Token>> tokensByField = new ArrayList<>();
        for (String field : fields) tokensByField.add(tokenize(field));
        for (List<String> phrase : phrases) {
            boolean found = false;
            for (List<Token> tokens : tokensByField) {
                if (findPhrase(tokens, phrase, 0) >= 0) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    List<Span> highlights(String snippet) {
        if (isEmpty()) return Collections.emptyList();
        List<Token> tokens = tokenize(snippet);
        List<Span> spans = new ArrayList<>();
        for (Token token : tokens) {
            if (bareTerms.contains(token.term)) spans.add(new Span(token.start, token.end));
        }
        for (List<String> phrase : phrases) {
            for (int i = findPhrase(tokens, phrase, 0); i >= 0; i = findPhrase(tokens, phrase, i + 1)) {
                spans.add(new Span(tokens.get(i).start, tokens.get(i + phrase.size() - 1).end));
            }
        }
        spans.sort(Comparator.comparingInt(Span::start));
        List<Span> merged = new ArrayList<>();
        for (Span span : spans) {
            int last = merged.size() - 1;
            if (last >= 0 && span.start <= merged.get(last).end) {
                Span previous = merged.get(last);
                merged.set(last, new Span(previous.start, Math.max(previous.end, span.end)));
            } else {
                merged.add(span);
            }
        }
        return merged;
    }

    static int countTerms(String text, Map<String, Integer> frequencies) {
        List<Token> tokens = tokenize(text);
        for (Token token : tokens) frequencies.merge(token.term, 1, Integer::sum);
        return tokens.size();
    }

    private static int findPhrase(List<Token> tokens, List<String> phrase, int start) {
        for (int i = start; i <= tokens.size() - phrase.size(); i++) {
            int j = 0;
            while (j < phrase.size() && tokens.get(i + j).term.equals(phrase.get(j))) j++;
            if (j == phrase.size()) return i;
        }
        return -1;
    }

    private static List<String> termsIn(String text) {
        List<String> terms = new ArrayList<>();
        for (Token token : tokenize(text)) terms.add(token.term);
        return terms;
    }

    private static List<Token> tokenize(String text) {
        List<Token> tokens = new ArrayList<>();
        int position = 0;
        for (int offset = 0; offset < text.length();) {
            int point = text.codePointAt(offset);
            if (!Character.isLetterOrDigit(point) && !isPictograph(point)) {
                offset += Character.charCount(point);
                position++;
                continue;
            }
            int end = tokenEnd(text, offset, point);
            int nextPosition = position + text.codePointCount(offset, end);
            tokens.add(new Token(WordPieceTokenizer.fold(text.substring(offset, end)), position, nextPosition));
            position = nextPosition;
            offset = end;
        }
        return tokens;
    }

    private static int tokenEnd(String text, int offset, int first) {
        boolean pictograph = isPictograph(first);
        boolean word = !pictograph && !isCjk(first);
        int end = offset + Character.charCount(first);
        if (isHangulLeading(first) && inRange(text, end, 0x1161, 0x1175)) {
            end++;
            if (inRange(text, end, 0x11a8, 0x11c2)) end++;
        } else if (first >= 0xac00 && first <= 0xd7a3 && (first - 0xac00) % 28 == 0
                && inRange(text, end, 0x11a8, 0x11c2)) {
            end++;
        }
        while (end < text.length()) {
            int next = text.codePointAt(end);
            if (pictograph && next == 0x200d && end + 1 < text.length()
                    && isPictograph(text.codePointAt(end + 1))) {
                end += 1 + Character.charCount(text.codePointAt(end + 1));
            } else if (isMark(next) || pictograph && next >= 0x1f3fb && next <= 0x1f3ff
                    || word && Character.isLetterOrDigit(next) && !isCjk(next)) {
                end += Character.charCount(next);
            } else {
                break;
            }
        }
        return end;
    }

    private static boolean inRange(String text, int offset, int low, int high) {
        return offset < text.length() && text.charAt(offset) >= low && text.charAt(offset) <= high;
    }

    private static boolean isHangulLeading(int point) {
        return point >= 0x1100 && point <= 0x1112;
    }

    private static boolean isMark(int point) {
        int type = Character.getType(point);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static boolean isPictograph(int point) {
        return Character.getType(point) == Character.OTHER_SYMBOL;
    }

    private static boolean isCjk(int point) {
        if (!Character.isLetter(point)) return false;
        return switch (Character.UnicodeScript.of(point)) {
            case HAN, HIRAGANA, KATAKANA, HANGUL -> true;
            default -> false;
        };
    }
}
