package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/** BM25 and optional vectors, owned by one background executor. */
final class TurnSearch {
    private static final double K1 = 1.2;
    private static final double B = 0.75;
    // KEXP hybrid retrieval: 0.5 * (BM25 / in-scope max BM25) + 0.5 * signed cosine.
    private static final double BM25_WEIGHT = 0.5;

    enum Scope { HISTORY, NOTEBOOKS, ALL }

    record NoteDocument(NotebookStore.Notebook notebook, NotebookStore.Note note) {}

    static final class Match {
        final TurnStore.Turn turn;
        final NoteDocument note;
        final double score;
        final boolean keywordMatch;

        private Match(Document document, double score, boolean keywordMatch) {
            turn = document.turn;
            note = document.note;
            this.score = score;
            this.keywordMatch = keywordMatch;
        }

        private long time() { return turn == null ? note.note.createdAtMs : turn.askedAtMs; }
        private String id() { return turn == null ? note.note.id : turn.id; }
    }

    private static final class Document {
        final TurnStore.Turn turn;
        final NoteDocument note;
        final List<String> fields;
        final Map<String, Integer> frequencies = new HashMap<>();
        final int length;
        final float[] vector;

        Document(TurnStore.Turn turn, NoteDocument note, List<String> fields, float[] vector) {
            this.turn = turn;
            this.note = note;
            this.fields = fields;
            this.vector = vector;
            int terms = 0;
            for (String field : fields) terms += SearchQuery.countTerms(field, frequencies);
            length = terms;
        }
    }

    private static final class Corpus {
        final Map<String, Document> documents = new HashMap<>();
        final Map<String, Map<Document, Integer>> postings = new HashMap<>();
        long totalLength;

        void clear() {
            documents.clear();
            postings.clear();
            totalLength = 0;
        }

        void upsert(String id, Document document) {
            remove(id);
            documents.put(id, document);
            totalLength += document.length;
            for (Map.Entry<String, Integer> term : document.frequencies.entrySet()) {
                postings.computeIfAbsent(term.getKey(), key -> new HashMap<>()).put(document, term.getValue());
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
    }

    private final Corpus history = new Corpus();
    private final Corpus notes = new Corpus();
    private final TurnVectorIndex vectors;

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
            Document indexed = history.documents.get(turn.id);
            if (indexed == null || indexed.turn != turn) upsert(turn);
        }
        if (history.documents.size() != turns.size()) {
            for (String id : new ArrayList<>(history.documents.keySet())) {
                if (store.get(id) == null) {
                    remove(id);
                    if (vectors != null) vectors.remove(id);
                }
            }
        }
    }

    void clear() {
        history.clear();
    }

    void upsert(TurnStore.Turn turn) {
        List<String> fields = new ArrayList<>();
        fields.add(turn.question);
        for (TurnStore.Lane lane : turn.lanes.values()) fields.add(lane.text);
        history.upsert(turn.id, new Document(turn, null, fields, vectors == null ? null : vectors.vector(turn)));
    }

    void remove(String id) {
        history.remove(id);
    }

    /** Index a saved note, using the destination notebook when it moves. */
    void upsertNote(NotebookStore.Notebook notebook, NotebookStore.Note note) {
        if (!notebook.id.equals(note.notebookId)) throw new IllegalArgumentException("Mismatched notebook");
        List<String> fields = new ArrayList<>(Arrays.asList(notebook.title, note.title, note.text));
        fields.addAll(note.tags);
        float[] vector = vectors == null ? null : vectors.query(String.join("\n", fields));
        notes.upsert(note.id, new Document(null, new NoteDocument(notebook, note), fields, vector));
    }

    void removeNote(String id) {
        notes.remove(id);
    }

    void removeNotebook(String notebookId) {
        for (Document document : new ArrayList<>(notes.documents.values())) {
            if (document.note.notebook.id.equals(notebookId)) removeNote(document.note.note.id);
        }
    }

    void rebuildNotes(Iterable<NoteDocument> documents) {
        notes.clear();
        for (NoteDocument document : documents) upsertNote(document.notebook, document.note);
    }

    float[] historyVector(String id) {
        Document document = history.documents.get(id);
        return document == null ? null : document.vector;
    }

    float[] noteVector(String id) {
        Document document = notes.documents.get(id);
        return document == null ? null : document.vector;
    }

    /** Follow-up retrieval ranks by the original hybrid score across the history corpus. */
    List<Match> search(String query, Predicate<TurnStore.Turn> scope, int limit) {
        return rank(SearchQuery.keywords(query), Collections.singletonList(history),
                document -> scope.test(document.turn), false, limit);
    }

    /** Interactive search places lexical hits first, then semantic-only hits. */
    List<Match> search(SearchQuery query, Scope scope, int limit) {
        if (query.isEmpty()) return Collections.emptyList();
        List<Corpus> corpora = switch (scope) {
            case HISTORY -> Collections.singletonList(history);
            case NOTEBOOKS -> Collections.singletonList(notes);
            case ALL -> Arrays.asList(history, notes);
        };
        return rank(query, corpora, document -> true, true, limit);
    }

    private List<Match> rank(SearchQuery query, List<Corpus> corpora, Predicate<Document> scope,
                             boolean keywordFirst, int limit) {
        if (limit <= 0) return Collections.emptyList();
        boolean requiresPhrase = !query.phrases().isEmpty();
        Map<Document, Double> scores = bm25(query, corpora);
        if (requiresPhrase) scores.keySet().removeIf(document -> !query.matchesPhrases(document.fields));
        float[] queryVector = vectors == null ? null : vectors.query(query.text());
        List<Match> matches = new ArrayList<>();
        if (queryVector == null) {
            for (Map.Entry<Document, Double> entry : scores.entrySet()) {
                Document document = entry.getKey();
                if (scope.test(document)) matches.add(new Match(document, entry.getValue(), true));
            }
        } else {
            List<Document> inScope = new ArrayList<>();
            double maximum = 0;
            for (Corpus corpus : corpora) {
                for (Document document : corpus.documents.values()) {
                    if (!scope.test(document)) continue;
                    inScope.add(document);
                    maximum = Math.max(maximum, scores.getOrDefault(document, 0.0));
                }
            }
            for (Document document : inScope) {
                double lexical = maximum == 0 ? 0 : scores.getOrDefault(document, 0.0) / maximum;
                double cosine = dot(queryVector, document.vector);
                if (keywordFirst && lexical == 0 && (cosine <= 0 || requiresPhrase)) continue;
                matches.add(new Match(document, BM25_WEIGHT * lexical + (1 - BM25_WEIGHT) * cosine,
                        lexical > 0));
            }
        }
        Comparator<Match> order = Comparator.comparingDouble((Match match) -> match.score).reversed()
                .thenComparing(Comparator.comparingLong(Match::time).reversed())
                .thenComparing(Match::id)
                .thenComparing(match -> match.turn == null);
        if (keywordFirst) order = Comparator.comparing((Match match) -> !match.keywordMatch).thenComparing(order);
        matches.sort(order);
        return new ArrayList<>(matches.subList(0, Math.min(limit, matches.size())));
    }

    private static Map<Document, Double> bm25(SearchQuery query, List<Corpus> corpora) {
        Map<Document, Double> scores = new HashMap<>();
        int size = 0;
        long totalLength = 0;
        for (Corpus corpus : corpora) {
            size += corpus.documents.size();
            totalLength += corpus.totalLength;
        }
        if (totalLength == 0) return scores;
        double averageLength = (double) totalLength / size;
        for (String term : query.terms()) {
            int frequency = 0;
            for (Corpus corpus : corpora) {
                frequency += corpus.postings.getOrDefault(term, Collections.emptyMap()).size();
            }
            if (frequency == 0) continue;
            double idf = inverseDocumentFrequency(size, frequency);
            for (Corpus corpus : corpora) {
                for (Map.Entry<Document, Integer> hit :
                        corpus.postings.getOrDefault(term, Collections.emptyMap()).entrySet()) {
                    Document document = hit.getKey();
                    double score = termScore(idf, hit.getValue(), document.length, averageLength);
                    scores.merge(document, score, Double::sum);
                }
            }
        }
        return scores;
    }

    static double inverseDocumentFrequency(int documentCount, int frequency) {
        return Math.log1p((documentCount - frequency + 0.5) / (frequency + 0.5));
    }

    static double termScore(double idf, int occurrences, long length, double averageLength) {
        double normalization = K1 * (1 - B + B * length / averageLength);
        return idf * occurrences * (K1 + 1) / (occurrences + normalization);
    }

    /** Topic labels keep display spelling (lowercase, accents kept, CJK per character). */
    static int countTerms(String text, Map<String, Integer> terms) {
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

    private static double dot(float[] left, float[] right) {
        double sum = 0;
        for (int i = 0; i < left.length; i++) sum += (double) left[i] * right[i];
        return sum;
    }
}
