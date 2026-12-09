package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

final class TopicClusters {
    private static final int MAX_ITERATIONS = 25;
    private static final long SEED = 0x0F05L;
    private static final Set<String> LABEL_STOPWORDS = new HashSet<>(Arrays.asList(
            "a", "about", "an", "and", "are", "as", "at", "be", "been", "but", "by", "can",
            "could", "did", "do", "does", "for", "from", "had", "has", "have", "he", "her",
            "here", "him", "his", "how", "i", "if", "in", "into", "is", "it", "its", "me",
            "my", "no", "not", "of", "on", "or", "our", "out", "she", "so", "some", "than",
            "that", "the", "their", "them", "then", "there", "these", "they", "this", "those",
            "to", "too", "up", "us", "was", "we", "were", "what", "when", "where", "which",
            "who", "why", "will", "with", "would", "you", "your"));

    record Entry(String id, float[] vector, String text) {}

    record Cluster(String label, List<String> entryIds) {
        Cluster {
            entryIds = Collections.unmodifiableList(new ArrayList<>(entryIds));
        }
    }

    private TopicClusters() {}

    /**
     * Groups entries with unique IDs and same-dimension unit vectors. The embedder's zero
     * vectors are also accepted. Members are ordered by ID, and topics by size and first ID.
     */
    static List<Cluster> group(List<Entry> entries) {
        int size = entries.size();
        if (size < 6) return Collections.emptyList();
        int count = Math.min(Math.min(8, size / 2), Math.max(2, (int) Math.round(Math.sqrt(size / 2.0))));
        List<Entry> ordered = new ArrayList<>(entries);
        ordered.sort(Comparator.comparing(Entry::id));

        int[] assignments = assign(ordered, count);
        List<List<Entry>> topics = new ArrayList<>(count);
        for (int i = 0; i < count; i++) topics.add(new ArrayList<>());
        for (int i = 0; i < size; i++) topics.get(assignments[i]).add(ordered.get(i));
        topics.sort(Comparator.comparingInt((List<Entry> topic) -> topic.size()).reversed()
                .thenComparing(topic -> topic.get(0).id()));
        return labelTopics(topics, size);
    }

    private static int[] assign(List<Entry> entries, int count) {
        double[][] centers = initialCenters(entries, count);
        int[] assignments = new int[entries.size()];
        int[] previous = new int[entries.size()];
        Arrays.fill(previous, -1);
        double[] similarities = new double[entries.size()];

        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
            int[] sizes = new int[count];
            for (int i = 0; i < entries.size(); i++) {
                float[] point = entries.get(i).vector();
                int best = 0;
                double similarity = dot(point, centers[0]);
                for (int candidate = 1; candidate < count; candidate++) {
                    double score = dot(point, centers[candidate]);
                    if (score > similarity) {
                        best = candidate;
                        similarity = score;
                    }
                }
                assignments[i] = best;
                similarities[i] = similarity;
                sizes[best]++;
            }
            reseedEmptyClusters(assignments, sizes, similarities);
            if (Arrays.equals(assignments, previous) || iteration + 1 == MAX_ITERATIONS) break;
            centers = updateCenters(entries, count, assignments);
            System.arraycopy(assignments, 0, previous, 0, assignments.length);
        }
        return assignments;
    }

    private static double[][] initialCenters(List<Entry> entries, int count) {
        Random random = new Random(SEED);
        double[][] centers = new double[count][];
        boolean[] chosen = new boolean[entries.size()];
        double[] closest = new double[entries.size()];
        Arrays.fill(closest, 2.0);
        int next = random.nextInt(entries.size());

        for (int i = 0; i < count; i++) {
            float[] point = entries.get(next).vector();
            double[] center = new double[point.length];
            for (int j = 0; j < point.length; j++) center[j] = point[j];
            centers[i] = center;
            if (i + 1 == count) break;
            chosen[next] = true;
            closest[next] = 0;

            double total = 0;
            for (int j = 0; j < entries.size(); j++) {
                if (chosen[j]) continue;
                double similarity = dot(entries.get(j).vector(), center);
                double distance = 1 - Math.max(-1, Math.min(1, similarity));
                closest[j] = Math.min(closest[j], distance);
                total += closest[j] * closest[j];
            }
            if (total == 0) {
                next = 0;
                while (chosen[next]) next++;
            } else {
                double target = random.nextDouble() * total;
                double cumulative = 0;
                for (int j = 0; j < entries.size(); j++) {
                    if (closest[j] == 0) continue;
                    cumulative += closest[j] * closest[j];
                    next = j;
                    if (target < cumulative) break;
                }
            }
        }
        return centers;
    }

    private static void reseedEmptyClusters(int[] assignments, int[] sizes, double[] similarities) {
        for (int empty = 0; empty < sizes.length; empty++) {
            if (sizes[empty] != 0) continue;
            int farthest = -1;
            for (int i = 0; i < assignments.length; i++) {
                if (sizes[assignments[i]] > 1
                        && (farthest < 0 || similarities[i] < similarities[farthest])) {
                    farthest = i;
                }
            }
            sizes[assignments[farthest]]--;
            assignments[farthest] = empty;
            sizes[empty] = 1;
        }
    }

    private static double[][] updateCenters(List<Entry> entries, int count, int[] assignments) {
        double[][] centers = new double[count][entries.get(0).vector().length];
        for (int i = 0; i < entries.size(); i++) {
            float[] point = entries.get(i).vector();
            double[] center = centers[assignments[i]];
            for (int j = 0; j < center.length; j++) center[j] += point[j];
        }
        for (double[] center : centers) {
            double squares = 0;
            for (double coordinate : center) squares += coordinate * coordinate;
            if (squares == 0) continue;
            double length = Math.sqrt(squares);
            for (int j = 0; j < center.length; j++) center[j] /= length;
        }
        return centers;
    }

    private static double dot(float[] point, double[] center) {
        double similarity = 0;
        for (int i = 0; i < point.length; i++) similarity += point[i] * center[i];
        return similarity;
    }

    private static List<Cluster> labelTopics(List<List<Entry>> topics, int entryCount) {
        Map<String, Integer> documentFrequencies = new HashMap<>();
        List<Map<String, Integer>> topicTerms = new ArrayList<>(topics.size());
        long totalLength = 0;
        for (List<Entry> topic : topics) {
            Map<String, Integer> terms = new HashMap<>();
            for (Entry entry : topic) {
                Map<String, Integer> entryTerms = new HashMap<>();
                TurnSearch.countTerms(entry.text(), entryTerms);
                entryTerms.keySet().removeAll(LABEL_STOPWORDS);
                for (Map.Entry<String, Integer> term : entryTerms.entrySet()) {
                    terms.merge(term.getKey(), term.getValue(), Integer::sum);
                    documentFrequencies.merge(term.getKey(), 1, Integer::sum);
                    totalLength += term.getValue();
                }
            }
            topicTerms.add(terms);
        }

        double averageLength = (double) totalLength / entryCount;
        List<Cluster> groups = new ArrayList<>(topics.size());
        for (int i = 0; i < topics.size(); i++) {
            List<String> ids = new ArrayList<>(topics.get(i).size());
            for (Entry entry : topics.get(i)) ids.add(entry.id());
            Map<String, Integer> terms = topicTerms.get(i);
            String label = terms.isEmpty() ? "Topic " + (i + 1)
                    : label(terms, documentFrequencies, entryCount, averageLength);
            groups.add(new Cluster(label, ids));
        }
        return Collections.unmodifiableList(groups);
    }

    private static String label(Map<String, Integer> terms, Map<String, Integer> documentFrequencies,
                                int entryCount, double averageLength) {
        long length = 0;
        for (int frequency : terms.values()) length += frequency;
        Map<String, Double> scores = new HashMap<>();
        for (Map.Entry<String, Integer> term : terms.entrySet()) {
            String word = term.getKey();
            double idf = TurnSearch.inverseDocumentFrequency(entryCount, documentFrequencies.get(word));
            scores.put(word, TurnSearch.termScore(idf, term.getValue(), length, averageLength));
        }
        List<String> ranked = new ArrayList<>(terms.keySet());
        ranked.sort(Comparator.comparingDouble((String word) -> scores.get(word)).reversed()
                .thenComparing(Comparator.naturalOrder()));
        return String.join(" ", ranked.subList(0, Math.min(3, ranked.size())));
    }
}
