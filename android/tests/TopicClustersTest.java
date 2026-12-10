package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class TopicClustersTest {
    public static void main(String[] args) {
        clusterCounts();
        separatedDirections();
        stableOrder();
        identicalDirections();
        zeroVectors();
        lowestIndexWinsTies();
        labels();
        filterAndCacheKey();
        measureGrouping();
    }

    private static void clusterCounts() {
        int[] sizes = {0, 5, 6, 12, 50, 128, 200};
        int[] counts = {0, 0, 2, 2, 5, 8, 8};
        for (int i = 0; i < sizes.length; i++) {
            List<TopicClusters.Entry> entries = new ArrayList<>();
            for (int j = 0; j < sizes[i]; j++) {
                entries.add(entry(j, new float[]{1, 0}, "orchard"));
            }
            List<TopicClusters.Cluster> groups = TopicClusters.group(entries);
            equal(counts[i], groups.size());
            if (!groups.isEmpty()) {
                List<String> members = new ArrayList<>();
                for (TopicClusters.Cluster group : groups) {
                    if (group.entryIds().isEmpty()) throw new AssertionError("Empty cluster");
                    members.addAll(group.entryIds());
                }
                Collections.sort(members);
                equal(ids(0, sizes[i]), members);
            }
        }
    }

    private static void separatedDirections() {
        // Same six normalized directions as test_spherical_kmeans_finds_directions_deterministically.
        List<TopicClusters.Entry> entries = List.of(
                entry(0, unit(1, 0), "The orchard orchard apple soil"),
                entry(1, unit(0.99, 0.1), "and orchard apple common"),
                entry(2, unit(0.99, -0.1), "ORCHARD pear soil"),
                entry(3, unit(-1, 0), "the comet comet orbit soil"),
                entry(4, unit(-0.99, 0.1), "and comet orbit common"),
                entry(5, unit(-0.99, -0.1), "COMET moon soil"));
        List<TopicClusters.Cluster> expected = List.of(
                new TopicClusters.Cluster("apple orchard pear", ids(0, 3)),
                new TopicClusters.Cluster("orbit comet moon", ids(3, 6)));
        equal(expected, TopicClusters.group(entries));
        equal(expected, TopicClusters.group(entries));
        List<TopicClusters.Entry> shuffled = new ArrayList<>(entries);
        Collections.shuffle(shuffled, new Random(42));
        equal(expected, TopicClusters.group(shuffled));
    }

    private static void stableOrder() {
        List<TopicClusters.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 18; i++) {
            float[] point = new float[3];
            point[i < 5 ? 0 : i < 10 ? 1 : 2] = 1;
            entries.add(entry(i, point, ""));
        }
        equal(List.of(
                new TopicClusters.Cluster("Topic 1", ids(10, 18)),
                new TopicClusters.Cluster("Topic 2", ids(0, 5)),
                new TopicClusters.Cluster("Topic 3", ids(5, 10))), TopicClusters.group(entries));
    }

    private static void identicalDirections() {
        List<TopicClusters.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 50; i++) entries.add(entry(i, new float[]{1, 0}, ""));
        List<TopicClusters.Cluster> groups = TopicClusters.group(entries);
        equal(List.of(ids(4, 50), ids(0, 1), ids(1, 2), ids(2, 3), ids(3, 4)), memberships(groups));
        Collections.reverse(entries);
        equal(groups, TopicClusters.group(entries));
    }

    private static void zeroVectors() {
        List<TopicClusters.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 50; i++) entries.add(entry(i, new float[]{i < 25 ? 1 : 0, 0}, ""));
        List<String> largest = ids(0, 25);
        largest.addAll(ids(29, 50));
        equal(List.of(largest, ids(25, 26), ids(26, 27), ids(27, 28), ids(28, 29)),
                memberships(TopicClusters.group(entries)));
    }

    private static void lowestIndexWinsTies() {
        List<TopicClusters.Entry> entries = List.of(
                entry(0, new float[]{1, 0}, ""), entry(1, new float[]{0, 0}, ""),
                entry(2, new float[]{0, 0}, ""), entry(3, new float[]{0, 1}, ""),
                entry(4, new float[]{0, 1}, ""), entry(5, new float[]{0, -1}, ""));
        equal(List.of(ids(0, 5), ids(5, 6)), memberships(TopicClusters.group(entries)));
    }

    private static void labels() {
        List<TopicClusters.Entry> entries = List.of(
                entry(0, unit(1, 0), "The Café, 東京!"),
                entry(1, unit(1, 0), "and CAFÉ 東京"),
                entry(2, unit(1, 0), "café 東京"),
                entry(3, unit(-1, 0), "orchard orchard"),
                entry(4, unit(-1, 0), "An orchard"),
                entry(5, unit(-1, 0), "the AND, a!"));
        equal(List.of("café 京 東", "orchard"),
                TopicClusters.group(entries).stream().map(TopicClusters.Cluster::label).toList());

        List<TopicClusters.Entry> twoTerms = new ArrayList<>(entries);
        twoTerms.set(5, entry(5, unit(-1, 0), "An orchard and a seed."));
        equal("seed orchard", TopicClusters.group(twoTerms).get(1).label());

        List<TopicClusters.Entry> noTerms = new ArrayList<>(entries);
        noTerms.set(3, entry(3, unit(-1, 0), ""));
        noTerms.set(4, entry(4, unit(-1, 0), "is it?"));
        equal("Topic 2", TopicClusters.group(noTerms).get(1).label());
    }

    private static void filterAndCacheKey() {
        TopicFilter filter = new TopicFilter(List.of(
                new TopicClusters.Cluster("field", List.of("a", "d")),
                new TopicClusters.Cluster("field", List.of("b"))));
        equal(List.of(new TopicFilter.Chip(TopicFilter.ALL, "All"),
                new TopicFilter.Chip(0, "field"), new TopicFilter.Chip(1, "field")), filter.chips());
        equal(0, filter.clusterIndex("a"));
        equal(1, filter.clusterIndex("b"));
        equal(TopicFilter.ALL, filter.clusterIndex("c"));

        List<String> ids = List.of("c", "b", "a", "d");
        List<String> queryMatches = List.of("a", "b", "c");
        equal(List.of("c", "b", "a"), ids.stream()
                .filter(id -> filter.matches(id, TopicFilter.ALL, queryMatches::contains)).toList());
        equal(List.of("a"), ids.stream()
                .filter(id -> filter.matches(id, 0, queryMatches::contains)).toList());
        equal(List.of("b"), ids.stream()
                .filter(id -> filter.matches(id, 1, queryMatches::contains)).toList());
        equal(List.of(), ids.stream().filter(id -> filter.matches(id, 2, ignored -> true)).toList());
        equal(List.of(new TopicFilter.Chip(TopicFilter.ALL, "All")), new TopicFilter(List.of()).chips());

        String key = TopicFilter.entrySetHash(List.of("a", "b"));
        equal(key, TopicFilter.entrySetHash(List.of("b", "a", "b")));
        different(key, TopicFilter.entrySetHash(List.of("a")));
        different(key, TopicFilter.entrySetHash(List.of("a", "b", "c")));
        different(TopicFilter.entrySetHash(List.of()), TopicFilter.entrySetHash(List.of("")));
        different(TopicFilter.entrySetHash(List.of("a", "bc")), TopicFilter.entrySetHash(List.of("ab", "c")));
    }

    private static void measureGrouping() {
        List<TopicClusters.Entry> entries = new ArrayList<>();
        Random random = new Random(17);
        for (int i = 0; i < 250; i++) {
            float[] point = new float[256];
            for (int j = 0; j < point.length; j++) point[j] = (random.nextFloat() - 0.5f) / 50;
            point[i % 8] = 1;
            double squares = 0;
            for (float value : point) squares += (double) value * value;
            double norm = Math.sqrt(squares);
            for (int j = 0; j < point.length; j++) point[j] /= norm;
            entries.add(entry(i, point, "Topic" + (i % 8) + " note " + i));
        }
        long start = System.nanoTime();
        List<TopicClusters.Cluster> groups = TopicClusters.group(entries);
        double millis = (System.nanoTime() - start) / 1_000_000.0;
        equal(8, groups.size());
        equal(250, groups.stream().mapToInt(group -> group.entryIds().size()).sum());
        System.out.printf(Locale.ROOT, "TopicClusters 250 entries x 256 dimensions: %.2f ms%n", millis);
    }

    private static float[] unit(double x, double y) {
        double norm = Math.hypot(x, y);
        return new float[]{(float) (x / norm), (float) (y / norm)};
    }

    private static TopicClusters.Entry entry(int index, float[] point, String text) {
        return new TopicClusters.Entry(id(index), point, text);
    }

    private static List<List<String>> memberships(List<TopicClusters.Cluster> groups) {
        return groups.stream().map(TopicClusters.Cluster::entryIds).toList();
    }

    private static List<String> ids(int start, int end) {
        List<String> ids = new ArrayList<>();
        for (int i = start; i < end; i++) ids.add(id(i));
        return ids;
    }

    private static String id(int index) {
        return Integer.toString(1000 + index);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void different(String first, String second) {
        if (first.equals(second)) throw new AssertionError("Different entry sets produced the same key");
    }
}
