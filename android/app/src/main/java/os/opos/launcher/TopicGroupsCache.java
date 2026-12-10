package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * In-memory cache of topic clusters keyed by scope ("history" or a notebook ID) and
 * clusterable entry-set hash, with a monotonic generation counter to drop stale results.
 */
final class TopicGroupsCache {
    static final String SCOPE_HISTORY = "history";
    static final int MIN_CLUSTERABLE_ENTRIES = 6;

    record Entry(String id, String text, float[] vector) {
        Entry {
            Objects.requireNonNull(id, "id");
        }
    }

    record Request(String scope, String entrySetHash, long generation) {
        Request {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(entrySetHash, "entrySetHash");
        }
    }

    private static final class ScopeState {
        final long generation;
        final String expectedHash;
        String cachedHash;
        List<TopicClusters.Cluster> cachedGroups;

        ScopeState(long generation, String expectedHash) {
            this.generation = generation;
            this.expectedHash = expectedHash;
        }
    }

    private final Map<String, ScopeState> scopes = new HashMap<>();
    private long generationCounter;

    /** Pure clustering function suitable for running on a background executor. */
    static List<TopicClusters.Cluster> compute(List<Entry> entries) {
        List<TopicClusters.Entry> clusterable = clusterableEntries(entries);
        if (clusterable.size() < MIN_CLUSTERABLE_ENTRIES) {
            return Collections.emptyList();
        }
        return TopicClusters.group(clusterable);
    }

    static String entrySetHash(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return TopicFilter.entrySetHash(Collections.emptyList());
        }
        List<String> ids = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            if (isClusterable(entry)) {
                ids.add(entry.id());
            }
        }
        return TopicFilter.entrySetHash(ids);
    }

    synchronized List<TopicClusters.Cluster> getCached(String scope, List<Entry> entries) {
        Objects.requireNonNull(scope, "scope");
        ScopeState state = scopes.get(scope);
        if (state == null || state.cachedHash == null) {
            return null;
        }
        return state.cachedHash.equals(entrySetHash(entries)) ? state.cachedGroups : null;
    }

    synchronized Request begin(String scope, List<Entry> entries) {
        Objects.requireNonNull(scope, "scope");
        return beginLocked(scope, entrySetHash(entries));
    }

    synchronized boolean commit(Request request, List<TopicClusters.Cluster> groups) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(groups, "groups");
        return commitLocked(request, groups) != null;
    }

    synchronized boolean isCurrent(Request request) {
        if (request == null) {
            return false;
        }
        return matchesState(scopes.get(request.scope()), request);
    }

    List<TopicClusters.Cluster> getOrCompute(String scope, List<Entry> entries) {
        Objects.requireNonNull(scope, "scope");
        String hash = entrySetHash(entries);
        Request request;
        synchronized (this) {
            ScopeState state = scopes.get(scope);
            if (state != null && hash.equals(state.cachedHash)) {
                return state.cachedGroups;
            }
            request = beginLocked(scope, hash);
        }
        List<TopicClusters.Cluster> groups = compute(entries);
        List<TopicClusters.Cluster> stored = commitLocked(request, groups);
        return stored != null ? stored : groups;
    }

    synchronized void invalidate(String scope) {
        Objects.requireNonNull(scope, "scope");
        scopes.remove(scope);
    }

    synchronized void clearAll() {
        scopes.clear();
    }

    private Request beginLocked(String scope, String hash) {
        long generation = ++generationCounter;
        scopes.put(scope, new ScopeState(generation, hash));
        return new Request(scope, hash, generation);
    }

    private synchronized List<TopicClusters.Cluster> commitLocked(
            Request request, List<TopicClusters.Cluster> groups) {
        ScopeState state = scopes.get(request.scope());
        if (!matchesState(state, request)) {
            return null;
        }
        List<TopicClusters.Cluster> stored = groups.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(groups));
        state.cachedHash = request.entrySetHash();
        state.cachedGroups = stored;
        return stored;
    }

    private static boolean matchesState(ScopeState state, Request request) {
        return state != null
                && state.generation == request.generation()
                && state.expectedHash.equals(request.entrySetHash());
    }

    private static List<TopicClusters.Entry> clusterableEntries(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return Collections.emptyList();
        }
        List<TopicClusters.Entry> clusterable = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            if (!isClusterable(entry)) {
                continue;
            }
            String text = entry.text() == null ? "" : entry.text();
            clusterable.add(new TopicClusters.Entry(entry.id(), entry.vector(), text));
        }
        return clusterable;
    }

    private static boolean isClusterable(Entry entry) {
        return entry != null && entry.vector() != null && entry.vector().length > 0;
    }
}
