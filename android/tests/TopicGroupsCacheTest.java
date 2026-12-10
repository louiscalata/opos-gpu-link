package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class TopicGroupsCacheTest {
    public static void main(String[] args) throws Exception {
        cacheHitAndMiss();
        invalidateScope();
        clearAllScopes();
        staleResultDrop();
        noVectorEntries();
        fewerThanSixEntries();
    }

    private static void cacheHitAndMiss() {
        TopicGroupsCache cache = new TopicGroupsCache();
        List<TopicGroupsCache.Entry> orchardComet = sixOrchardCometEntries();
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, orchardComet) == null,
                "Expected cache miss before first computation");

        List<TopicClusters.Cluster> computed =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, orchardComet);
        List<TopicClusters.Cluster> expected = List.of(
                new TopicClusters.Cluster("apple orchard pear", ids(0, 3)),
                new TopicClusters.Cluster("orbit comet moon", ids(3, 6)));
        equal(expected, computed);
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, orchardComet) == computed,
                "Expected cached instance on identical entry set");

        List<TopicGroupsCache.Entry> reversed = new ArrayList<>(orchardComet);
        Collections.reverse(reversed);
        check(cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, reversed) == computed,
                "Expected cache hit regardless of input order");

        List<TopicGroupsCache.Entry> sameIdsEditedText = sixRiverDesertEntries();
        check(cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, sameIdsEditedText) == computed,
                "Expected cache hit without recomputing when IDs are unchanged");

        List<TopicGroupsCache.Entry> expanded = new ArrayList<>(orchardComet);
        expanded.add(entry(6, "orchard apple soil", unit(0.98, 0.05)));
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, expanded) == null,
                "Expected cache miss when entry set changes");
        List<TopicClusters.Cluster> recomputed =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, expanded);
        check(recomputed != computed, "Expected fresh clusters after entry-set change");
        equal(ids(0, 7), allClusteredIds(recomputed));
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, expanded) == recomputed,
                "Expected updated clusters to be cached");

        check(cache.getCached("notebook-1", sameIdsEditedText) == null,
                "Expected separate notebook scope to start empty");
        List<TopicClusters.Cluster> notebookGroups =
                cache.getOrCompute("notebook-1", sameIdsEditedText);
        equal(TopicGroupsCache.compute(sameIdsEditedText), notebookGroups);
        check(!notebookGroups.equals(computed),
                "Expected independent notebook scope to compute its own labels");
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, expanded) == recomputed,
                "Expected history scope cache to remain intact");
    }

    private static void invalidateScope() {
        TopicGroupsCache cache = new TopicGroupsCache();
        List<TopicGroupsCache.Entry> initial = sixOrchardCometEntries();
        List<TopicGroupsCache.Entry> edited = sixRiverDesertEntries();

        List<TopicClusters.Cluster> historyBefore =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, initial);
        List<TopicClusters.Cluster> notebookBefore =
                cache.getOrCompute("notebook-1", initial);

        cache.invalidate(TopicGroupsCache.SCOPE_HISTORY);
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, initial) == null,
                "Expected invalidated scope to miss");
        check(cache.getCached("notebook-1", initial) == notebookBefore,
                "Expected other scope to remain cached after single-scope invalidate");

        List<TopicClusters.Cluster> historyAfter =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, edited);
        equal(TopicGroupsCache.compute(edited), historyAfter);
        check(!historyAfter.equals(historyBefore),
                "Expected recomputation after invalidate");

        cache.invalidate("unknown-scope");
        check(cache.getCached("notebook-1", initial) == notebookBefore,
                "Invalidating unknown scope must not affect existing scopes");
    }

    private static void clearAllScopes() {
        TopicGroupsCache cache = new TopicGroupsCache();
        List<TopicGroupsCache.Entry> initial = sixOrchardCometEntries();
        List<TopicGroupsCache.Entry> edited = sixRiverDesertEntries();

        cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, initial);
        cache.getOrCompute("notebook-1", initial);
        cache.getOrCompute("notebook-2", initial);

        cache.clearAll();
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, initial) == null,
                "Expected history cache cleared");
        check(cache.getCached("notebook-1", initial) == null,
                "Expected notebook-1 cache cleared");
        check(cache.getCached("notebook-2", initial) == null,
                "Expected notebook-2 cache cleared");

        List<TopicClusters.Cluster> recomputed =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, edited);
        equal(TopicGroupsCache.compute(edited), recomputed);
    }

    private static void staleResultDrop() throws Exception {
        TopicGroupsCache cache = new TopicGroupsCache();
        List<TopicGroupsCache.Entry> initial = sixOrchardCometEntries();
        List<TopicGroupsCache.Entry> expanded = new ArrayList<>(initial);
        expanded.add(entry(6, "orchard apple soil", unit(0.98, 0.05)));

        List<TopicClusters.Cluster> initialGroups = TopicGroupsCache.compute(initial);
        List<TopicClusters.Cluster> expandedGroups = TopicGroupsCache.compute(expanded);

        TopicGroupsCache.Request stale = cache.begin(TopicGroupsCache.SCOPE_HISTORY, initial);
        TopicGroupsCache.Request fresh = cache.begin(TopicGroupsCache.SCOPE_HISTORY, expanded);
        check(stale.generation() < fresh.generation(), "Expected monotonic generation counter");
        check(!cache.isCurrent(stale), "Superseded request must not be current");
        check(cache.isCurrent(fresh), "Latest request must be current");

        check(!cache.commit(stale, initialGroups), "Superseded result must be dropped");
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, initial) == null,
                "Dropped result must not populate cache");

        List<TopicClusters.Cluster> mutableCopy = new ArrayList<>(expandedGroups);
        check(cache.commit(fresh, mutableCopy), "Current result must commit");
        mutableCopy.clear();
        equal(expandedGroups, cache.getCached(TopicGroupsCache.SCOPE_HISTORY, expanded));

        check(!cache.commit(stale, initialGroups),
                "Late stale commit after fresh commit must still be dropped");
        equal(expandedGroups, cache.getCached(TopicGroupsCache.SCOPE_HISTORY, expanded));

        TopicGroupsCache.Request historyReq = cache.begin(TopicGroupsCache.SCOPE_HISTORY, initial);
        TopicGroupsCache.Request notebookReq = cache.begin("notebook-1", initial);
        cache.invalidate(TopicGroupsCache.SCOPE_HISTORY);
        check(!cache.isCurrent(historyReq), "Invalidated scope request must be stale");
        check(cache.isCurrent(notebookReq), "Other scope request must remain current");
        check(!cache.commit(historyReq, initialGroups),
                "Result for invalidated scope must be dropped");
        check(cache.commit(notebookReq, initialGroups),
                "Result for non-invalidated scope must commit");

        TopicGroupsCache.Request clearedHistory = cache.begin(TopicGroupsCache.SCOPE_HISTORY, initial);
        TopicGroupsCache.Request clearedNotebook = cache.begin("notebook-1", initial);
        cache.clearAll();
        check(!cache.isCurrent(clearedHistory), "clearAll must invalidate history request");
        check(!cache.isCurrent(clearedNotebook), "clearAll must invalidate notebook request");
        check(!cache.commit(clearedHistory, initialGroups),
                "History result started before clearAll must be dropped");
        check(!cache.commit(clearedNotebook, initialGroups),
                "Notebook result started before clearAll must be dropped");

        TopicGroupsCache.Request afterClear = cache.begin(TopicGroupsCache.SCOPE_HISTORY, initial);
        check(afterClear.generation() > clearedNotebook.generation(),
                "Generation counter must stay monotonic across clearAll");
        check(!cache.commit(clearedHistory, initialGroups),
                "Pre-clearAll request must still be dropped after new request starts");
        check(cache.commit(afterClear, initialGroups),
                "Post-clearAll request must commit");

        TopicGroupsCache.Request backgroundStale =
                cache.begin(TopicGroupsCache.SCOPE_HISTORY, initial);
        CountDownLatch workerComputed = new CountDownLatch(1);
        CountDownLatch allowStaleCommit = new CountDownLatch(1);
        AtomicBoolean staleCommitted = new AtomicBoolean(true);
        AtomicReference<Throwable> workerError = new AtomicReference<>();

        Thread worker = new Thread(() -> {
            try {
                List<TopicClusters.Cluster> computed = TopicGroupsCache.compute(initial);
                workerComputed.countDown();
                if (!allowStaleCommit.await(5, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting to attempt stale commit");
                }
                staleCommitted.set(cache.commit(backgroundStale, computed));
            } catch (Throwable t) {
                workerError.set(t);
            }
        });
        worker.start();
        check(workerComputed.await(5, TimeUnit.SECONDS), "Worker did not finish compute in time");

        TopicGroupsCache.Request foregroundFresh =
                cache.begin(TopicGroupsCache.SCOPE_HISTORY, expanded);
        check(cache.commit(foregroundFresh, expandedGroups), "Fresh request must commit");
        allowStaleCommit.countDown();
        worker.join(5000);
        check(!worker.isAlive(), "Worker thread did not terminate");
        if (workerError.get() != null) {
            throw new AssertionError("Worker failed", workerError.get());
        }
        check(!staleCommitted.get(), "Background stale commit must be dropped");
        equal(expandedGroups, cache.getCached(TopicGroupsCache.SCOPE_HISTORY, expanded));
    }

    private static void noVectorEntries() {
        TopicGroupsCache cache = new TopicGroupsCache();
        List<TopicGroupsCache.Entry> mixed = new ArrayList<>(sixOrchardCometEntries());
        mixed.add(entry(6, "unembedded note", null));
        mixed.add(entry(7, "empty vector note", new float[0]));

        List<TopicClusters.Cluster> groups =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, mixed);
        equal(2, groups.size());
        equal(ids(0, 6), allClusteredIds(groups));

        TopicFilter filter = new TopicFilter(groups);
        equal(TopicFilter.ALL, filter.clusterIndex(id(6)));
        equal(TopicFilter.ALL, filter.clusterIndex(id(7)));
        check(filter.matches(id(6), TopicFilter.ALL, ignored -> true),
                "Entry without vector must still appear under All");
        check(filter.matches(id(7), TopicFilter.ALL, ignored -> true),
                "Entry with empty vector must still appear under All");
        check(!filter.matches(id(6), 0, ignored -> true),
                "Entry without vector must not appear under topic 0");
        check(!filter.matches(id(6), 1, ignored -> true),
                "Entry without vector must not appear under topic 1");

        List<TopicGroupsCache.Entry> extraNoVector = new ArrayList<>(mixed);
        extraNoVector.add(entry(8, "another unembedded note", null));
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, extraNoVector) == groups,
                "Adding a no-vector entry must keep clusterable entry-set hash unchanged");

        List<TopicGroupsCache.Entry> nowEmbedded = new ArrayList<>(mixed);
        nowEmbedded.set(6, entry(6, "orchard apple soil", unit(0.98, 0.05)));
        check(cache.getCached(TopicGroupsCache.SCOPE_HISTORY, nowEmbedded) == null,
                "Gaining a vector must miss the cache so the entry can be clustered");
        List<TopicClusters.Cluster> updated =
                cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, nowEmbedded);
        equal(ids(0, 7), allClusteredIds(updated));

        List<TopicGroupsCache.Entry> nullTextEntries = new ArrayList<>(sixOrchardCometEntries());
        nullTextEntries.set(0, entry(0, null, unit(1, 0)));
        equal(2, TopicGroupsCache.compute(nullTextEntries).size());
    }

    private static void fewerThanSixEntries() {
        TopicGroupsCache cache = new TopicGroupsCache();
        equal(List.of(), cache.getOrCompute(TopicGroupsCache.SCOPE_HISTORY, List.of()));

        List<TopicGroupsCache.Entry> fiveVectorized = new ArrayList<>(sixOrchardCometEntries().subList(0, 5));
        equal(List.of(), cache.getOrCompute("notebook-small", fiveVectorized));

        List<TopicGroupsCache.Entry> fiveClusterableThreeNull = new ArrayList<>(fiveVectorized);
        fiveClusterableThreeNull.add(entry(5, "pending embed 1", null));
        fiveClusterableThreeNull.add(entry(6, "pending embed 2", null));
        fiveClusterableThreeNull.add(entry(7, "pending embed 3", null));

        List<TopicClusters.Cluster> groups =
                cache.getOrCompute("notebook-mixed", fiveClusterableThreeNull);
        equal(List.of(), groups);
        List<TopicClusters.Cluster> cachedEmpty =
                cache.getCached("notebook-mixed", fiveClusterableThreeNull);
        check(cachedEmpty != null && cachedEmpty.isEmpty(),
                "Expected empty group list to be cached when fewer than 6 entries are clusterable");

        TopicFilter filter = new TopicFilter(groups);
        equal(List.of(new TopicFilter.Chip(TopicFilter.ALL, "All")), filter.chips());
        for (TopicGroupsCache.Entry item : fiveClusterableThreeNull) {
            check(filter.matches(item.id(), TopicFilter.ALL, ignored -> true),
                    "All entries must still match All when filter is hidden");
        }

        List<TopicGroupsCache.Entry> sixClusterable = new ArrayList<>(fiveClusterableThreeNull);
        sixClusterable.set(5, entry(5, "COMET moon soil", unit(-0.99, -0.1)));
        check(cache.getCached("notebook-mixed", sixClusterable) == null,
                "Reaching 6 clusterable entries must miss the cache");
        List<TopicClusters.Cluster> populated =
                cache.getOrCompute("notebook-mixed", sixClusterable);
        equal(2, populated.size());
        equal(ids(0, 6), allClusteredIds(populated));

        List<TopicGroupsCache.Entry> backToFive = new ArrayList<>(sixClusterable.subList(0, 5));
        check(cache.getCached("notebook-mixed", backToFive) == null,
                "Dropping below 6 clusterable entries must miss the cache");
        equal(List.of(), cache.getOrCompute("notebook-mixed", backToFive));
    }

    private static List<TopicGroupsCache.Entry> sixOrchardCometEntries() {
        return List.of(
                entry(0, "The orchard orchard apple soil", unit(1, 0)),
                entry(1, "and orchard apple common", unit(0.99, 0.1)),
                entry(2, "ORCHARD pear soil", unit(0.99, -0.1)),
                entry(3, "the comet comet orbit soil", unit(-1, 0)),
                entry(4, "and comet orbit common", unit(-0.99, 0.1)),
                entry(5, "COMET moon soil", unit(-0.99, -0.1)));
    }

    private static List<TopicGroupsCache.Entry> sixRiverDesertEntries() {
        return List.of(
                entry(0, "river river", unit(1, 0)),
                entry(1, "river", unit(0.99, 0.1)),
                entry(2, "river", unit(0.99, -0.1)),
                entry(3, "desert desert", unit(-1, 0)),
                entry(4, "desert", unit(-0.99, 0.1)),
                entry(5, "desert", unit(-0.99, -0.1)));
    }

    private static TopicGroupsCache.Entry entry(int index, String text, float[] vector) {
        return new TopicGroupsCache.Entry(id(index), text, vector);
    }

    private static float[] unit(double x, double y) {
        double norm = Math.hypot(x, y);
        return new float[]{(float) (x / norm), (float) (y / norm)};
    }

    private static List<String> allClusteredIds(List<TopicClusters.Cluster> groups) {
        List<String> members = new ArrayList<>();
        for (TopicClusters.Cluster group : groups) {
            members.addAll(group.entryIds());
        }
        Collections.sort(members);
        return members;
    }

    private static List<String> ids(int start, int end) {
        List<String> ids = new ArrayList<>();
        for (int i = start; i < end; i++) {
            ids.add(id(i));
        }
        return ids;
    }

    private static String id(int index) {
        return Integer.toString(1000 + index);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
