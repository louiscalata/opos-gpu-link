package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class NotebookCorrectionUiTest {
    public static void main(String[] args) {
        Map<String, String> values = new HashMap<>();
        String memoryKey = "notebook_memory_v1_1";
        String correctionsKey = "notebook_corrections_v1_1";
        boolean[] unreadableMemory = {false};
        boolean[] rejectMemoryWrite = {false};
        boolean[] corruptAfterRecord = {false};
        HistoryStore.Store store = new HistoryStore.Store() {
            @Override public String get(String key) {
                if (unreadableMemory[0] && memoryKey.equals(key)) throw new ClassCastException();
                return values.get(key);
            }
            @Override public void update(Map<String, String> writes, List<String> removals) {
                if (rejectMemoryWrite[0] && writes.containsKey(memoryKey)) {
                    throw new IllegalStateException("Memory write rejected");
                }
                for (String key : removals) values.remove(key);
                values.putAll(writes);
                if (corruptAfterRecord[0] && writes.containsKey(correctionsKey)) {
                    values.put(correctionsKey, "invalid!");
                }
            }
        };
        NotebookMemory memory = new NotebookMemory(store);
        NotebookCorrections corrections = new NotebookCorrections(store);
        memory.write("1", "Call the computer Sam.");
        equal(true, NotebookCorrectionUi.enabled("", NotebookCorrectionUi.read(corrections, "1")));
        equal(false, NotebookCorrectionUi.enabled(null, List.of()));

        NotebookCorrectionUi.Draft draft = NotebookCorrectionUi.Draft.restore("1", " Sam ", " Jo ");
        equal(new NotebookCorrectionUi.Draft("1", " Sam ", " Jo "), draft);
        equal(new NotebookCorrectionUi.Draft("1234567890123456789", " 50% off ", " 25% off "),
                NotebookCorrectionUi.Draft.restore("1234567890123456789", " 50%\noff ", " 25%\r\noff "));
        equal(null, NotebookCorrectionUi.Draft.restore(" 1 ", "Sam", "Jo"));
        equal(null, NotebookCorrectionUi.Draft.restore("bad", "Sam", "Jo"));
        equal(null, NotebookCorrectionUi.Draft.restore("1", null, "Jo"));
        equal(NotebookCorrectionUi.SaveResult.MISSING_RIGHT,
                new NotebookCorrectionUi.Draft("1", "Sam", " \n ").save(memory, corrections, 1));
        equal(NotebookCorrectionUi.SaveResult.SAME_WORDING,
                new NotebookCorrectionUi.Draft("1", "Sam", "sam").save(memory, corrections, 1));
        equal(0, corrections.list("1").size());

        unreadableMemory[0] = true;
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, 1));
        equal(0, corrections.list("1").size());
        unreadableMemory[0] = false;

        int promoteAt = NotebookCorrections.PROMOTE_AT;
        for (int count = 1; count < promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, draft.save(memory, corrections, count));
            equal("Call the computer Sam.", memory.read("1"));
            equal(count, corrections.list("1").get(0).count);
        }
        rejectMemoryWrite[0] = true;
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, promoteAt));
        equal(promoteAt, corrections.list("1").get(0).count);
        equal("Call the computer Sam.", memory.read("1"));
        rejectMemoryWrite[0] = false;
        equal(NotebookCorrectionUi.SaveResult.SAVED, draft.save(memory, corrections, promoteAt + 1));
        equal("Call the computer Jo.", memory.read("1"));
        equal(NotebookCorrectionUi.SaveResult.SAVED, draft.save(memory, corrections, promoteAt + 2));
        equal("Call the computer Jo.", memory.read("1"));

        var addition = new NotebookCorrectionUi.Draft("1", "", "Save 25%\non local orders");
        equal(NotebookCorrectionUi.SaveResult.SAVED, addition.save(memory, corrections, promoteAt + 3));
        List<NotebookCorrections.Entry> entries = corrections.list("1");
        equal("Say \"Save 25% on local orders\". 1 time", label(entries.get(0), "time"));
        equal(promoteAt + 2, entries.get(1).count);
        equal(0, corrections.list("2").size());
        for (int count = 2; count <= promoteAt + 1; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, addition.save(memory, corrections, promoteAt + 3L + count));
            String expected = count < promoteAt ? "Call the computer Jo."
                    : "Call the computer Jo.\n\nSave 25% on local orders";
            equal(expected, memory.read("1"));
        }

        var replacement = new NotebookCorrectionUi.Draft("2", "Sam", "Sam Jr.");
        memory.write("2", "Sam and Sam");
        for (int count = 1; count <= promoteAt + 1; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, replacement.save(memory, corrections, count));
            equal(count < promoteAt ? "Sam and Sam" : "Sam Jr. and Sam Jr.", memory.read("2"));
        }

        memory.write("3", "Sam");
        var first = new NotebookCorrectionUi.Draft("3", "Sam", "Jo");
        var second = new NotebookCorrectionUi.Draft("3", "Jo", "Alex");
        for (int count = 1; count <= promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, first.save(memory, corrections, count));
        }
        equal("Jo", memory.read("3"));
        for (int count = 1; count <= promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED,
                    second.save(memory, corrections, promoteAt + count));
        }
        equal("Alex", memory.read("3"));
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                first.save(memory, corrections, 2L * promoteAt + 1));
        equal("Alex", memory.read("3"));
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                second.save(memory, corrections, 2L * promoteAt + 2));
        equal("Alex", memory.read("3"));
        equal(promoteAt + 1, corrections.list("3").get(0).count);
        equal(promoteAt + 1, corrections.list("3").get(1).count);

        checkPartialReplacementChain(memory, corrections, "4", false);
        checkPartialReplacementChain(memory, corrections, "5", true);

        corruptAfterRecord[0] = true;
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, 100));
        equal(null, NotebookCorrectionUi.read(corrections, "1"));
        equal(false, NotebookCorrectionUi.enabled(memory.read("1"), NotebookCorrectionUi.read(corrections, "1")));
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, 101));
        equal("invalid!", values.get(correctionsKey));
        equal("Call the computer Jo.\n\nSave 25% on local orders", memory.read("1"));
        System.out.println("NotebookCorrectionUiTest: OK");
    }

    private static void checkPartialReplacementChain(NotebookMemory memory,
            NotebookCorrections corrections, String notebookId, boolean repeatSecondFirst) {
        memory.write(notebookId, "Sam");
        var first = new NotebookCorrectionUi.Draft(notebookId, "Sam", "Jo Smith");
        var second = new NotebookCorrectionUi.Draft(notebookId, "Smith", "Jones");
        long at = 0;
        for (int i = 0; i < NotebookCorrections.PROMOTE_AT; i++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, first.save(memory, corrections, ++at));
        }
        equal("Jo Smith", memory.read(notebookId));
        for (int i = 0; i < NotebookCorrections.PROMOTE_AT; i++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, second.save(memory, corrections, ++at));
        }
        equal("Jo Jones", memory.read(notebookId));
        var repeatFirst = repeatSecondFirst ? second : first;
        var repeatSecond = repeatSecondFirst ? first : second;
        equal(NotebookCorrectionUi.SaveResult.SAVED, repeatFirst.save(memory, corrections, ++at));
        equal("Jo Jones", memory.read(notebookId));
        equal(NotebookCorrectionUi.SaveResult.SAVED, repeatSecond.save(memory, corrections, ++at));
        equal("Jo Jones", memory.read(notebookId));
    }

    private static String label(NotebookCorrections.Entry entry, String times) {
        return NotebookCorrectionUi.rowLabel(entry, Locale.US,
                "Say \"%1$s\", not \"%3$s\". %2$d " + times, "Say \"%1$s\". %2$d " + times);
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
