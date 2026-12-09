package os.opos.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

public final class TopicChipRowTest {
    public static void main(String[] args) {
        hiddenWhenLessThanSix();
        chipsAllPlusLabels();
        selectionAndOutOfRange();
        filterAndQuery();
        allIdentityOrder();
        resetOnChange();
        staleResultDropped();
        invalidateAndClearAll();
        System.out.println("OK");
    }

    private static void hiddenWhenLessThanSix() {
        TopicChipRow row = new TopicChipRow();
        row.applyResult(row.startRequest("history", entries(5)), TopicGroupsCache.compute(entries(5)));
        equal(Collections.emptyList(), row.chips());
    }

    private static void chipsAllPlusLabels() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e = entries(6);
        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        List<TopicFilter.Chip> chips = row.chips();
        equal("All", chips.get(0).label());
        equal(TopicFilter.ALL, chips.get(0).clusterIndex());
        for (int i = 1; i < chips.size(); i++) equal(i - 1, chips.get(i).clusterIndex());
    }

    private static void selectionAndOutOfRange() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e = entries(6);
        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        row.select(1);
        equal(0, row.selectedIndex());
        row.select(999);
        equal(TopicFilter.ALL, row.selectedIndex());
    }

    private static void filterAndQuery() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e = entries(6);
        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        row.select(1);
        List<String> ids = Arrays.asList("a", "b", "c", "d", "e", "f");
        Predicate<String> query = id -> id.compareTo("d") >= 0;
        List<String> filtered = row.filter(ids, query);
        for (String id : filtered) {
            if (!(id.equals("d") || id.equals("e") || id.equals("f"))) throw new AssertionError(id);
        }
    }

    private static void allIdentityOrder() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e = entries(6);
        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        List<String> ids = Arrays.asList("z", "a", "m");
        equal(ids, row.filter(ids, x -> true));
    }

    private static void resetOnChange() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e = entries(6);
        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        row.select(1);
        row.resetSelection();
        equal(TopicFilter.ALL, row.selectedIndex());
    }

    private static void staleResultDropped() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e1 = entries(6);
        List<TopicGroupsCache.Entry> e2 = entries(7);
        TopicGroupsCache.Request r1 = row.startRequest("history", e1);
        TopicGroupsCache.Request r2 = row.startRequest("history", e2);
        equal(false, row.applyResult(r1, TopicGroupsCache.compute(e1)));
        equal(true, row.applyResult(r2, TopicGroupsCache.compute(e2)));
    }

    private static void invalidateAndClearAll() {
        TopicChipRow row = new TopicChipRow();
        List<TopicGroupsCache.Entry> e = entries(6);
        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        row.select(1);
        row.invalidate("history");
        equal(Collections.emptyList(), row.chips());
        equal(TopicFilter.ALL, row.selectedIndex());

        row.applyResult(row.startRequest("history", e), TopicGroupsCache.compute(e));
        row.clearAll();
        equal(Collections.emptyList(), row.chips());
        equal(TopicFilter.ALL, row.selectedIndex());
    }

    private static List<TopicGroupsCache.Entry> entries(int count) {
        List<TopicGroupsCache.Entry> list = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) list.add(new TopicGroupsCache.Entry("id" + i, "t" + i, new float[]{1, 0}));
        return list;
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("expected=" + expected + " actual=" + actual);
        }
    }
}
