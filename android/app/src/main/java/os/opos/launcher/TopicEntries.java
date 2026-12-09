package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Pure helpers for topic-filter scope keys, entry text, chip display, and typed list filtering. */
final class TopicEntries {
    private static final String NOTEBOOK_SCOPE_PREFIX = "notebook:";

    private TopicEntries() {}

    static String notebookScope(String notebookId) {
        return NOTEBOOK_SCOPE_PREFIX + Objects.requireNonNull(notebookId, "notebookId");
    }

    static String issueText(HistoryStore.Issue issue) {
        if (issue == null) return "";
        StringBuilder out = new StringBuilder(issue.question);
        for (HistoryStore.Lane lane : issue.lanes) {
            if (lane != null && !lane.text.isEmpty()) {
                if (out.length() > 0) out.append('\n');
                out.append(lane.text);
            }
        }
        return out.toString();
    }

    static String noteText(NotebookStore.Note note) {
        if (note == null) return "";
        StringBuilder out = new StringBuilder();
        appendNonEmpty(out, note.title);
        appendNonEmpty(out, note.text);
        for (String tag : note.tags) appendNonEmpty(out, tag);
        return out.toString();
    }

    static String noteEmbedText(NotebookStore.Notebook notebook, NotebookStore.Note note) {
        if (note == null) return "";
        StringBuilder out = new StringBuilder();
        if (notebook != null) appendNonEmpty(out, notebook.title);
        appendNonEmpty(out, note.title);
        appendNonEmpty(out, note.text);
        for (String tag : note.tags) appendNonEmpty(out, tag);
        return out.toString();
    }

    static boolean canCompute(int entryCount) {
        return entryCount >= TopicGroupsCache.MIN_CLUSTERABLE_ENTRIES;
    }

    static boolean shouldShowChips(List<TopicFilter.Chip> chips) {
        return chips != null && chips.size() > 1;
    }

    static boolean isChipSelected(TopicChipRow chipRow, String scope, TopicFilter.Chip chip) {
        return chipRow != null && scope != null && chip != null
                && chipRow.selectedIndex(scope) == chip.clusterIndex();
    }

    static String chipLabel(TopicFilter.Chip chip, String allLabel) {
        Objects.requireNonNull(chip, "chip");
        return chip.clusterIndex() == TopicFilter.ALL ? Objects.requireNonNull(allLabel, "allLabel")
                : chip.label();
    }

    static <T> List<T> filterItems(TopicChipRow chipRow, String scope, List<T> items,
                                   Function<T, String> idExtractor, Predicate<String> queryMatches) {
        Objects.requireNonNull(chipRow, "chipRow");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(idExtractor, "idExtractor");
        Objects.requireNonNull(queryMatches, "queryMatches");
        if (items == null || items.isEmpty()) return Collections.emptyList();
        List<String> ids = new ArrayList<>(items.size());
        for (T item : items) ids.add(idExtractor.apply(item));
        List<String> kept = chipRow.filter(scope, ids, queryMatches);
        if (kept.isEmpty()) return Collections.emptyList();
        if (kept.size() == items.size()) return new ArrayList<>(items);
        Set<String> allowed = new HashSet<>(kept);
        List<T> filtered = new ArrayList<>(kept.size());
        for (int i = 0; i < items.size(); i++) {
            if (allowed.contains(ids.get(i))) filtered.add(items.get(i));
        }
        return filtered;
    }

    static <T> List<T> replaceById(List<T> items, T replacement, Function<T, String> idOf) {
        Objects.requireNonNull(idOf, "idOf");
        if (items == null || items.isEmpty()) return new ArrayList<>();
        List<T> copy = new ArrayList<>(items.size());
        String targetId = replacement == null ? null : idOf.apply(replacement);
        for (T item : items) {
            if (targetId != null && item != null && targetId.equals(idOf.apply(item))) {
                copy.add(replacement);
            } else {
                copy.add(item);
            }
        }
        return copy;
    }

    private static void appendNonEmpty(StringBuilder out, String value) {
        if (value == null || value.isEmpty()) return;
        if (out.length() > 0) out.append('\n');
        out.append(value);
    }
}
