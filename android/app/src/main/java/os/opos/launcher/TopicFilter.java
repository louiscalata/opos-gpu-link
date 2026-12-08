package os.opos.launcher;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;

final class TopicFilter {
    static final int ALL = -1;

    record Chip(int clusterIndex, String label) {}

    private final Map<String, Integer> memberships = new HashMap<>();
    private final List<Chip> chips;

    TopicFilter(List<TopicClusters.Cluster> clusters) {
        List<Chip> options = new ArrayList<>();
        options.add(new Chip(ALL, "All"));
        for (int i = 0; i < clusters.size(); i++) {
            TopicClusters.Cluster cluster = clusters.get(i);
            options.add(new Chip(i, cluster.label()));
            for (String id : cluster.entryIds()) memberships.put(id, i);
        }
        chips = Collections.unmodifiableList(options);
    }

    List<Chip> chips() {
        return chips;
    }

    int clusterIndex(String entryId) {
        return memberships.getOrDefault(entryId, ALL);
    }

    boolean matches(String entryId, int selectedCluster, Predicate<String> queryMatches) {
        return (selectedCluster == ALL || clusterIndex(entryId) == selectedCluster)
                && queryMatches.test(entryId);
    }

    /** Hashes ID membership. Edits under the same ID require separate cache invalidation. */
    static String entrySetHash(Collection<String> entryIds) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            ByteBuffer length = ByteBuffer.allocate(Integer.BYTES);
            for (String id : new TreeSet<>(entryIds)) {
                byte[] bytes = id.getBytes(StandardCharsets.UTF_8);
                length.putInt(0, bytes.length);
                digest.update(length.array());
                digest.update(bytes);
            }
            StringBuilder key = new StringBuilder(64);
            for (byte value : digest.digest()) {
                key.append(Character.forDigit((value & 0xff) >>> 4, 16));
                key.append(Character.forDigit(value & 0xf, 16));
            }
            return key.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
