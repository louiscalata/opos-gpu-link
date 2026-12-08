package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class WordPieceTokenizerTest {
    public static void main(String[] args) {
        WordPieceTokenizer tokenizer = new WordPieceTokenizer(Map.ofEntries(
                Map.entry("[UNK]", 0), Map.entry("gpu", 1), Map.entry("link", 2),
                Map.entry("##s", 3), Map.entry("!", 4), Map.entry("cafe", 5),
                Map.entry("東", 6), Map.entry("京", 7), Map.entry("𠀀", 8),
                Map.entry("—", 9), Map.entry("$", 10), Map.entry("a", 11),
                Map.entry("##a", 12), Map.entry("οσ", 13), Map.entry("i", 14),
                Map.entry("li", 15), Map.entry("##nk", 16), Map.entry("café", 17)));

        equal(List.of(1, 2, 3, 4), ids(tokenizer, "GPU LINKS!"));
        equal(List.of(5, 9, 6, 7, 8, 10, 1), ids(tokenizer, "CAFÉ—東京𠀀$g\u0000p\u200Du"));
        equal(List.of(1, 2, 5), ids(tokenizer, "gpu\u00a0link\tcafé\r\n"));
        equal(List.of(5, 5, 5), ids(tokenizer, "café cafe\u0301 cafe"));
        equal(List.of(13, 14, 14), ids(tokenizer, "ΟΣ İ I\u0307"));
        equal(List.of(1, 2), ids(tokenizer, "linkz GPU link"));
        equal(List.of(), ids(tokenizer, "\u0301 未知"));
        equal(List.of(), ids(tokenizer, ""));
        equal(100, ids(tokenizer, "a".repeat(100)).size());
        equal(100, ids(tokenizer, "a\u0301".repeat(100)).size());
        equal(List.of(1), ids(tokenizer, "a".repeat(101) + " gpu"));
    }

    private static List<Integer> ids(WordPieceTokenizer tokenizer, String text) {
        List<Integer> ids = new ArrayList<>();
        tokenizer.forEachToken(text, ids::add);
        return ids;
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }
}
