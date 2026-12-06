package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NotebookCorrectionsTest {
    public static void main(String[] args) {
        Map<String, String> values = new HashMap<>();
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) { return values.get(key); }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                for (String key : removals) values.remove(key);
                values.putAll(writes);
            }
        };
        NotebookCorrections corrections = new NotebookCorrections(store);

        String wrong = "Name: \"Sam\"\nFirst line";
        String right = "Name: \"Jo\"\nSecond\0line";
        corrections.record("1", " " + wrong + " ", right, 1000);
        corrections.record("1", "name: \"sam\"\nfirst line", " NAME: \"JO\"\nSECOND\0LINE ", 2000);
        corrections.record("1", "ignored", " \n ", 3000);
        corrections.record("1", " Same ", "sAME", 4000);
        List<NotebookCorrections.Entry> entries = new NotebookCorrections(store).list("1");
        equal(1, entries.size());
        equal(wrong, entries.get(0).wrong);
        equal(right, entries.get(0).right);
        equal(2, entries.get(0).count);
        equal(2000L, entries.get(0).lastAtMs);
        try {
            entries.clear();
            throw new AssertionError("expected an unmodifiable list");
        } catch (UnsupportedOperationException expected) {
        }

        equal(0, corrections.list("2").size());
        for (int i = 0; i <= NotebookCorrections.MAX_ENTRIES; i++) {
            corrections.record("2", "wrong", "right " + i, i);
        }
        corrections.record("2", "WRONG", "RIGHT 1", NotebookCorrections.MAX_ENTRIES + 1);
        corrections.record("2", "too old", "discarded", -1);
        entries = corrections.list("2");
        equal(NotebookCorrections.MAX_ENTRIES, entries.size());
        equal("right 1", entries.get(0).right);
        equal(2, entries.get(0).count);
        equal(NotebookCorrections.MAX_ENTRIES + 1L, entries.get(0).lastAtMs);
        equal("right 2", entries.get(NotebookCorrections.MAX_ENTRIES - 1).right);

        String emoji = "😀".repeat(63);
        corrections.record("3", "a" + emoji + "😀", emoji + "😀extra", 1);
        NotebookCorrections.Entry capped = corrections.list("3").get(0);
        equal("a" + emoji, capped.wrong);
        equal(emoji + "😀", capped.right);
        equal(256, NotebookMemory.bytes(capped.right));

        String sharedPrefix = "x".repeat(NotebookCorrections.MAX_TEXT_BYTES);
        equal(0, corrections.record("4", sharedPrefix + "a", sharedPrefix + "b", 1));
        equal(0, corrections.list("4").size());

        String key = "notebook_corrections_v1_1";
        String encoded = values.get(key);
        values.put(key, encoded.substring(0, 8));
        equal(0, corrections.list("1").size());
        values.put(key, "invalid!");
        equal(NotebookCorrections.UNREADABLE, corrections.record("1", "Sam", "Jo", 5000));
        equal("invalid!", values.get(key));
        equal(null, corrections.measuredList("1"));
        equal(0, corrections.list("1").size());
        corrections.clear("1");
        check(!values.containsKey(key));
        equal(NotebookCorrections.MAX_ENTRIES, corrections.list("2").size());

        int promoteAt = NotebookCorrections.PROMOTE_AT;
        NotebookCorrections.Entry first = new NotebookCorrections.Entry("wrong", "right", promoteAt, 10);
        NotebookCorrections.Entry next = new NotebookCorrections.Entry("right", "better", promoteAt, 20);
        NotebookCorrections.Entry append = new NotebookCorrections.Entry("", "😀", promoteAt, 30);
        NotebookCorrections.Entry pending = new NotebookCorrections.Entry("better", "ignored", promoteAt - 1, 40);
        entries = List.of(next, pending, first, append);
        String newest = "- Say \"😀\".\n";
        String second = "- Say \"better\", not \"right\".\n";
        String oldest = "- Say \"right\", not \"wrong\".\n";
        equal(newest + second + oldest, NotebookCorrections.rules(entries, 100));
        equal(newest + second, NotebookCorrections.rules(entries, NotebookMemory.bytes(newest + second)));
        equal(newest, NotebookCorrections.rules(entries, NotebookMemory.bytes(newest + second) - 1));
        equal("", NotebookCorrections.rules(entries, NotebookMemory.bytes(newest) - 1));
        equal("", NotebookCorrections.rules(List.of(pending), 100));
        equal("better better\n\n😀", NotebookCorrections.improve("wrong wrong", entries));

        NotebookCorrections.Entry hours =
                new NotebookCorrections.Entry("", "Office opens at nine", 2, 10);
        NotebookCorrections.Entry entrance =
                new NotebookCorrections.Entry("", "Use the side entrance", 2, 20);
        equal("Office opens at nine\n\nUse the side entrance",
                NotebookCorrections.improve("", List.of(entrance, hours)));

        String office = "The office is in Paris";
        NotebookCorrections.Entry lyon = new NotebookCorrections.Entry("Paris", "Lyon", 2, 1);
        NotebookCorrections.Entry nantes = new NotebookCorrections.Entry("Paris", "Nantes", 2, 2);
        NotebookCorrections.Entry newerPending =
                new NotebookCorrections.Entry("Paris", "Berlin", 1, 3);
        equal("The office is in Nantes",
                NotebookCorrections.improve(office, List.of(nantes, newerPending, lyon)));

        NotebookCorrections.Entry chain = new NotebookCorrections.Entry("Lyon", "Nantes", 2, 2);
        equal("The office is in Nantes", NotebookCorrections.improve(office, List.of(chain, lyon)));

        refused(() -> corrections.record("inbox", "wrong", "", 5000));
        refused(() -> corrections.list(null));
        refused(() -> corrections.clear("12345678901234567890"));

        System.out.println("NotebookCorrectionsTest: OK");
    }

    private static void refused(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("expected a refusal");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
