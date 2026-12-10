package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** BM25 and optional turn vectors, owned by the TurnStore executor. */
final class TurnSearch {
    private static final double K1 = 1.2;
    private static final double B = 0.75;
    // KEXP hybrid retrieval: 0.5 * (BM25 / in-scope max BM25) + 0.5 * signed cosine.
    private static final double BM25_WEIGHT = 0.5;

    static final class Match {
        final TurnStore.Turn turn;
        final double score;

        Match(TurnStore.Turn turn, double score) {
            this.turn = turn;
            this.score = score;
        }
    }

    private static final class Document {
        final TurnStore.Turn turn;
        final Map<String, Integer> frequencies = new HashMap<>();
        final int length;
        final float[] vector;

        Document(TurnStore.Turn turn, float[] vector) {
            this.turn = turn;
            this.vector = vector;
            int terms = countTerms(turn.question, frequencies);
            for (TurnStore.Lane lane : turn.lanes.values()) {
                terms += countTerms(lane.text, frequencies);
            }
            length = terms;
        }
    }

    private final Map<String, Document> documents = new HashMap<>();
    private final Map<String, Map<Document, Integer>> postings = new HashMap<>();
    private final TurnVectorIndex vectors;
    private long totalLength;

    TurnSearch() {
        this(null);
    }

    TurnSearch(TurnVectorIndex vectors) {
        this.vectors = vectors;
    }

    void rebuild(Iterable<TurnStore.Turn> turns) {
        clear();
        for (TurnStore.Turn turn : turns) upsert(turn);
    }

    void sync(TurnStore store) {
        List<TurnStore.Turn> turns = store.list();
        for (TurnStore.Turn turn : turns) {
            Document indexed = documents.get(turn.id);
            if (indexed == null || indexed.turn != turn) upsert(turn);
        }
        if (documents.size() != turns.size()) {
            for (String id : new ArrayList<>(documents.keySet())) {
                if (store.get(id) == null) {
                    remove(id);
                    if (vectors != null) vectors.remove(id);
                }
            }
        }
    }

    void clear() {
        documents.clear();
        postings.clear();
        totalLength = 0;
    }

    void upsert(TurnStore.Turn turn) {
        Document document = new Document(turn, vectors == null ? null : vectors.vector(turn));
        remove(turn.id);
        documents.put(turn.id, document);
        totalLength += document.length;
        for (Map.Entry<String, Integer> term : document.frequencies.entrySet()) {
            postings.computeIfAbsent(term.getKey(), key -> new HashMap<>())
                    .put(document, term.getValue());
        }
    }

    void remove(String id) {
        Document document = documents.remove(id);
        if (document == null) return;
        totalLength -= document.length;
        for (String term : document.frequencies.keySet()) {
            Map<Document, Integer> posting = postings.get(term);
            posting.remove(document);
            if (posting.isEmpty()) postings.remove(term);
        }
    }

    List<Match> search(String query, Predicate<TurnStore.Turn> scope, int limit) {
        if (limit <= 0 || documents.isEmpty()) return new ArrayList<>();
        Map<Document, Double> scores = bm25(query);
        float[] queryVector = vectors == null ? null : vectors.query(query);
        List<Match> matches = new ArrayList<>();
        if (queryVector == null) {
            for (Map.Entry<Document, Double> entry : scores.entrySet()) {
                TurnStore.Turn turn = entry.getKey().turn;
                if (scope.test(turn)) matches.add(new Match(turn, entry.getValue()));
            }
        } else {
            List<Document> inScope = new ArrayList<>();
            double maximum = 0;
            for (Document document : documents.values()) {
                if (!scope.test(document.turn)) continue;
                inScope.add(document);
                maximum = Math.max(maximum, scores.getOrDefault(document, 0.0));
            }
            for (Document document : inScope) {
                double lexical = maximum == 0 ? 0 : scores.getOrDefault(document, 0.0) / maximum;
                double cosine = dot(queryVector, document.vector);
                matches.add(new Match(document.turn, BM25_WEIGHT * lexical + (1 - BM25_WEIGHT) * cosine));
            }
        }
        matches.sort(Comparator.comparingDouble((Match match) -> match.score).reversed()
                .thenComparing(Comparator.comparingLong((Match match) -> match.turn.askedAtMs).reversed())
                .thenComparing(match -> match.turn.id));
        return new ArrayList<>(matches.subList(0, Math.min(limit, matches.size())));
    }

    private Map<Document, Double> bm25(String query) {
        if (totalLength == 0) return Collections.emptyMap();
        Map<String, Integer> queryTerms = new java.util.TreeMap<>();
        countTerms(query, queryTerms);
        int size = documents.size();
        double averageLength = (double) totalLength / size;
        Map<Document, Double> scores = new HashMap<>();
        for (String term : queryTerms.keySet()) {
            Map<Document, Integer> posting = postings.get(term);
            if (posting == null) continue;
            int frequency = posting.size();
            double idf = Math.log1p((size - frequency + 0.5) / (frequency + 0.5));
            for (Map.Entry<Document, Integer> hit : posting.entrySet()) {
                Document document = hit.getKey();
                double normalization = K1 * (1 - B + B * document.length / averageLength);
                int occurrences = hit.getValue();
                double score = idf * occurrences * (K1 + 1) / (occurrences + normalization);
                scores.merge(document, score, Double::sum);
            }
        }
        return scores;
    }

    private static double dot(float[] left, float[] right) {
        double sum = 0;
        for (int i = 0; i < left.length; i++) sum += (double) left[i] * right[i];
        return sum;
    }

    private static int countTerms(String text, Map<String, Integer> terms) {
        String lower = text.toLowerCase(Locale.ROOT);
        int count = 0;
        int start = -1;
        for (int offset = 0; offset < lower.length();) {
            int codePoint = lower.codePointAt(offset);
            boolean cjk = isCjk(codePoint);
            if (Character.isLetterOrDigit(codePoint) && !cjk) {
                if (start < 0) start = offset;
            } else {
                if (start >= 0) {
                    terms.merge(lower.substring(start, offset), 1, Integer::sum);
                    count++;
                    start = -1;
                }
                if (cjk) {
                    terms.merge(lower.substring(offset, offset + Character.charCount(codePoint)),
                            1, Integer::sum);
                    count++;
                }
            }
            offset += Character.charCount(codePoint);
        }
        if (start >= 0) {
            terms.merge(lower.substring(start), 1, Integer::sum);
            count++;
        }
        return count;
    }

    private static boolean isCjk(int codePoint) {
        if (!Character.isLetter(codePoint)) return false;
        switch (Character.UnicodeScript.of(codePoint)) {
            case HAN:
            case HIRAGANA:
            case KATAKANA:
            case HANGUL:
                return true;
            default:
                return false;
        }
    }
}
