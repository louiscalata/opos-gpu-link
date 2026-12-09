package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

final class TopicChipRow {
    private static final class State {
        int selected = TopicFilter.ALL;
        List<TopicClusters.Cluster> groups = Collections.emptyList();
        TopicFilter filter = new TopicFilter(Collections.emptyList());
    }

    private final TopicGroupsCache cache = new TopicGroupsCache();
    private final java.util.Map<String, State> states = new java.util.HashMap<>();
    private String currentScope;

    synchronized TopicGroupsCache.Request startRequest(String scope, List<TopicGroupsCache.Entry> entries) {
        Objects.requireNonNull(scope, "scope");
        currentScope = scope;
        ensure(scope);
        return cache.begin(scope, entries);
    }

    synchronized boolean applyResult(TopicGroupsCache.Request request, List<TopicClusters.Cluster> groups) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(groups, "groups");
        if (!cache.commit(request, groups)) return false;
        State state = ensure(request.scope());
        state.groups = groups.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(groups));
        state.filter = new TopicFilter(state.groups);
        if (state.selected >= state.filter.chips().size()) state.selected = TopicFilter.ALL;
        currentScope = request.scope();
        return true;
    }

    synchronized List<TopicFilter.Chip> chips() {
        State state = current();
        return state == null || state.groups.isEmpty() ? Collections.emptyList() : state.filter.chips();
    }

    synchronized void select(int chipIndex) {
        State state = current();
        if (state == null || state.groups.isEmpty()) return;
        state.selected = (chipIndex >= 0 && chipIndex < state.filter.chips().size())
                ? state.filter.chips().get(chipIndex).clusterIndex() : TopicFilter.ALL;
    }

    synchronized int selectedIndex() {
        State state = current();
        return state == null ? TopicFilter.ALL : state.selected;
    }

    synchronized List<String> filter(List<String> ids, Predicate<String> queryMatches) {
        State state = current();
        if (state == null || ids == null || ids.isEmpty()) return ids == null ? Collections.emptyList() : ids;
        List<String> out = new ArrayList<>(ids.size());
        for (String id : ids) if (state.filter.matches(id, state.selected, queryMatches)) out.add(id);
        return out;
    }

    synchronized void resetSelection() {
        State state = current();
        if (state != null) state.selected = TopicFilter.ALL;
    }

    synchronized void invalidate(String scope) {
        Objects.requireNonNull(scope, "scope");
        cache.invalidate(scope);
        states.remove(scope);
        if (scope.equals(currentScope)) currentScope = null;
    }

    synchronized void clearAll() {
        cache.clearAll();
        states.clear();
        currentScope = null;
    }

    private State current() {
        return currentScope == null ? null : states.get(currentScope);
    }

    private State ensure(String scope) {
        State state = states.get(scope);
        if (state == null) states.put(scope, state = new State());
        return state;
    }
}
