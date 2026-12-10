package os.opos.launcher;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntConsumer;

final class WordPieceTokenizer {
    private static final int MAX_WORD_CODE_POINTS = 100;
    private final Map<String, Integer> vocabulary;
    private final int unknownId;

    WordPieceTokenizer(Map<String, Integer> vocabulary) {
        this.vocabulary = new HashMap<>(vocabulary);
        this.unknownId = vocabulary.get("[UNK]");
    }

    void forEachToken(String text, IntConsumer accept) {
        String normalized = fold(text);
        StringBuilder word = new StringBuilder();
        for (int offset = 0; offset < normalized.length();) {
            int codePoint = normalized.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint == '\t' || codePoint == '\n' || codePoint == '\r'
                    || Character.isSpaceChar(codePoint)) {
                flush(word, accept);
            } else if (codePoint == 0xfffd || isControl(codePoint)) {
                continue;
            } else if (isPunctuation(codePoint) || isChinese(codePoint)) {
                flush(word, accept);
                emitWord(new String(Character.toChars(codePoint)), accept);
            } else {
                word.appendCodePoint(codePoint);
            }
        }
        flush(word, accept);
    }

    static String fold(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFD);
        StringBuilder folded = new StringBuilder(normalized.length());
        for (int offset = 0; offset < normalized.length();) {
            int point = normalized.codePointAt(offset);
            if (Character.getType(point) != Character.NON_SPACING_MARK) {
                folded.appendCodePoint(Character.toLowerCase(point));
            }
            offset += Character.charCount(point);
        }
        return folded.toString();
    }

    private void flush(StringBuilder word, IntConsumer accept) {
        if (word.length() == 0) return;
        emitWord(word.toString(), accept);
        word.setLength(0);
    }

    private void emitWord(String word, IntConsumer accept) {
        int codePoints = word.codePointCount(0, word.length());
        if (codePoints > MAX_WORD_CODE_POINTS) return;

        Integer whole = vocabulary.get(word);
        if (whole != null) {
            emitKnown(whole, accept);
            return;
        }

        int[] pieces = new int[codePoints];
        int count = 0;
        for (int start = 0; start < word.length();) {
            int end = word.length();
            String prefix = start == 0 ? "" : "##";
            Integer id = null;
            for (; end > start; end = word.offsetByCodePoints(end, -1)) {
                id = vocabulary.get(prefix + word.substring(start, end));
                if (id != null) break;
            }
            if (id == null) return;
            pieces[count++] = id;
            start = end;
        }
        for (int i = 0; i < count; i++) emitKnown(pieces[i], accept);
    }

    private void emitKnown(int id, IntConsumer accept) {
        if (id != unknownId) accept.accept(id);
    }

    private static boolean isControl(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE -> true;
            default -> false;
        };
    }

    private static boolean isPunctuation(int c) {
        if ((c >= 33 && c <= 47) || (c >= 58 && c <= 64)
                || (c >= 91 && c <= 96) || (c >= 123 && c <= 126)) return true;
        return switch (Character.getType(c)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }

    private static boolean isChinese(int c) {
        return (c >= 0x4e00 && c <= 0x9fff) || (c >= 0x3400 && c <= 0x4dbf)
                || (c >= 0x20000 && c <= 0x2a6df) || (c >= 0x2a700 && c <= 0x2b73f)
                || (c >= 0x2b740 && c <= 0x2b81f) || (c >= 0x2b820 && c <= 0x2ceaf)
                || (c >= 0xf900 && c <= 0xfaff) || (c >= 0x2f800 && c <= 0x2fa1f);
    }
}
