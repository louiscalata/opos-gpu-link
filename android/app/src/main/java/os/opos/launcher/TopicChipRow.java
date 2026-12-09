package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

final class TopicChipRow {
    private static final class State {
        int selected = TopicFilter.ALL;
        String appliedEntrySetHash;
        List<TopicClusters.Cluster> groups = Collections.emptyList();
        TopicFilter filter = new TopicFilter(Collections.emptyList());
    }

    private final TopicGroupsCache cache = new TopicGroupsCache();
    private final java.util.Map<String, State> states = new java.util.HashMap<>();

    synchronized TopicGroupsCache.Request startRequest(String scope, List<TopicGroupsCache.Entry> entries) {
        Objects.requireNonNull(scope, "scope");
        ensure(scope);
        return cache.begin(scope, entries);
    }

    synchronized boolean applyResult(TopicGroupsCache.Request request, List<TopicClusters.Cluster> groups) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(groups, "groups");
        if (!cache.commit(request, groups)) return false;

        State state = ensure(request.scope());
        String entrySetHash = request.entrySetHash();
        boolean entrySetChanged = !Objects.equals(state.appliedEntrySetHash, entrySetHash);

        state.groups = groups.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(groups));
        state.filter = new TopicFilter(state.groups);
        state.appliedEntrySetHash = entrySetHash;

        if (entrySetChanged || state.selected >= state.filter.chips().size()) {
            state.selected = TopicFilter.ALL;
        }
        return true;
    }

    synchronized List<TopicFilter.Chip> chips(String scope) {
        State state = states.get(requireScope(scope));
        return state == null || state.groups.isEmpty() ? Collections.emptyList() : state.filter.chips();
    }

    synchronized void select(String scope, int chipIndex) {
        State state = states.get(requireScope(scope));
        if (state == null || state.groups.isEmpty()) return;
        state.selected = (chipIndex >= 0 && chipIndex < state.filter.chips().size())
                ? state.filter.chips().get(chipIndex).clusterIndex()
                : TopicFilter.ALL;
    }

    synchronized int selectedIndex(String scope) {
        State state = states.get(requireScope(scope));
        return state == null ? TopicFilter.ALL : state.selected;
    }

    synchronized List<String> filter(String scope, List<String> ids, Predicate<String> queryMatches) {
        Objects.requireNonNull(queryMatches, "queryMatches");
        State state = states.get(requireScope(scope));
        List<String> safeIds = ids == null ? Collections.emptyList() : ids;
        if (state == null || safeIds.isEmpty()) return safeIds;
        List<String> out = new ArrayList<>(safeIds.size());
        for (String id : safeIds) if (state.filter.matches(id, state.selected, queryMatches)) out.add(id);
        return out;
    }

    synchronized void resetSelection(String scope) {
        State state = states.get(requireScope(scope));
        if (state != null) state.selected = TopicFilter.ALL;
    }

    synchronized void invalidate(String scope) {
        Objects.requireNonNull(scope, "scope");
        cache.invalidate(scope);
        states.remove(scope);
    }

    synchronized void clearAll() {
        cache.clearAll();
        states.clear();
    }

    private String requireScope(String scope) {
        return Objects.requireNonNull(scope, "scope");
    }

    private State ensure(String scope) {
        State state = states.get(scope);
        if (state == null) states.put(scope, state = new State());
        return state;
    }
}
