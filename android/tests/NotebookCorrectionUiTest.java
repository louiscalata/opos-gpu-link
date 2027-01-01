package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class NotebookCorrectionUiTest {
    public static void main(String[] args) throws Exception {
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

        String noon = "The pickup is at noon.";
        String one = "The pickup is at 1 PM.";
        String two = "The pickup is at 2 PM.";
        memory.write("6", noon);
        var firstPickup = new NotebookCorrectionUi.Draft("6", noon, one);
        var updatedPickup = new NotebookCorrectionUi.Draft("6", noon, two);
        for (int count = 1; count <= promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, firstPickup.save(memory, corrections, count));
        }
        equal(one, memory.read("6"));
        for (int count = 1; count < promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED,
                    updatedPickup.save(memory, corrections, promoteAt + count));
            equal(one, memory.read("6"));
        }
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                updatedPickup.save(memory, corrections, 2L * promoteAt));
        String question = "When is the pickup?";
        equal("Notebook memory:\n" + two + "\n\nQuestion:\n" + question,
                NotebookContext.forNotebook(memory, corrections, "6", question));
        equal(two, memory.read("6"));
        memory.write("6", noon + "\n  " + one + "  \n" + noon);
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                updatedPickup.save(memory, corrections, 2L * promoteAt + 1));
        equal(two + "\n  " + two + "  \n" + two, memory.read("6"));

        memory.write("7", "Pickup is at noon.\nLunch is at 1 PM.");
        var pickupFragment = new NotebookCorrectionUi.Draft("7", "noon", "1 PM");
        var updatedFragment = new NotebookCorrectionUi.Draft("7", "noon", "2 PM");
        for (int count = 1; count <= promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, pickupFragment.save(memory, corrections, count));
        }
        String fragmentMemory = "Pickup is at 1 PM.\nLunch is at 1 PM.";
        equal(fragmentMemory, memory.read("7"));
        for (int count = 1; count <= promoteAt; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED,
                    updatedFragment.save(memory, corrections, promoteAt + count));
        }
        String updatedFragmentMemory = fragmentMemory + "\n\n2 PM";
        equal(updatedFragmentMemory, memory.read("7"));
        equal("Notebook memory:\n" + updatedFragmentMemory + "\n\nQuestion:\n" + question,
                NotebookContext.forNotebook(memory, corrections, "7", question));

        checkSupersession(memory, corrections);

        corruptAfterRecord[0] = true;
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, 100));
        equal(null, NotebookCorrectionUi.read(corrections, "1"));
        equal(false, NotebookCorrectionUi.enabled(memory.read("1"), NotebookCorrectionUi.read(corrections, "1")));
        equal(NotebookCorrectionUi.SaveResult.NOT_MEASURED, draft.save(memory, corrections, 101));
        equal("invalid!", values.get(correctionsKey));
        equal("Call the computer Jo.\n\nSave 25% on local orders", memory.read("1"));
        corruptAfterRecord[0] = false;
        memory.write("9", "Keep");
        String wide = "字".repeat(86);
        equal(NotebookCorrectionUi.SaveResult.TOO_LONG,
                new NotebookCorrectionUi.Draft("9", wide, "short").save(memory, corrections, 200));
        equal(NotebookCorrectionUi.SaveResult.TOO_LONG,
                new NotebookCorrectionUi.Draft("9", "", wide).save(memory, corrections, 201));
        equal(0, corrections.list("9").size());
        equal("Keep", memory.read("9"));
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                new NotebookCorrectionUi.Draft("9", "", "x".repeat(NotebookCorrections.MAX_TEXT_BYTES))
                        .save(memory, corrections, 202));
        equal(NotebookCorrections.MAX_TEXT_BYTES, corrections.list("9").get(0).right.length());
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                new NotebookCorrectionUi.Draft("9", "", "😀".repeat(64)).save(memory, corrections, 203));
        equal(64, corrections.list("9").get(0).right.codePointCount(0, corrections.list("9").get(0).right.length()));
        equal(NotebookCorrectionUi.SaveResult.TOO_LONG,
                new NotebookCorrectionUi.Draft("9", "", "😀".repeat(65)).save(memory, corrections, 204));
        equal(2, corrections.list("9").size());
        memory.write("10", "Keep");
        String pasted = "x".repeat(NotebookCorrections.MAX_TEXT_BYTES) + "é";
        equal(NotebookCorrectionUi.SaveResult.TOO_LONG,
                new NotebookCorrectionUi.Draft("10", "", pasted).save(memory, corrections, 300));
        equal(0, corrections.list("10").size());
        equal("Keep", memory.read("10"));
        String ui = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int field = ui.indexOf("private EditText correctionField(");
        int fieldEnd = ui.indexOf("private void setNoteTextFromStore(", field);
        String correctionField = field < 0 || fieldEnd < 0 ? "" : ui.substring(field, fieldEnd);
        if (!ui.contains("case TOO_LONG -> R.string.notebook_correction_too_long;")
                || !correctionField.contains("LengthFilter(NotebookStore.MAX_TEXT_BYTES)")
                || correctionField.contains("LengthFilter(NotebookCorrections.MAX_TEXT_BYTES)")) {
            throw new AssertionError("A correction past 256 UTF-8 bytes must be rejected");
        }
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

    private static void checkSupersession(NotebookMemory memory, NotebookCorrections corrections) {
        memory.write("11", "Sam\nPat");
        promote(memory, corrections, new NotebookCorrectionUi.Draft("11", "Sam", "Jo"), 100);
        promote(memory, corrections, new NotebookCorrectionUi.Draft("11", "Pat", "Jo"), 200);
        equal("Jo\nJo", memory.read("11"));
        var shared = new NotebookCorrectionUi.Draft("11", "Sam", "Alex");
        promote(memory, corrections, shared, 300);
        String sharedMemory = memory.read("11");
        String sharedContext = NotebookContext.forNotebook(memory, corrections, "11", "Who?");
        equal(NotebookCorrectionUi.SaveResult.SAVED, shared.save(memory, corrections, 400));

        memory.write("12", "Sam");
        promote(memory, corrections, new NotebookCorrectionUi.Draft("12", "Sam", "Jo"), 100);
        equal("Jo", memory.read("12"));
        equal(NotebookCorrectionUi.SaveResult.SAVED,
                new NotebookCorrectionUi.Draft("12", "sam", "Alex").save(memory, corrections, 200));
        for (int count = 1; count < NotebookCorrections.PROMOTE_AT; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED,
                    new NotebookCorrectionUi.Draft("12", "Sam", "Alex").save(memory, corrections, 200 + count));
        }

        memory.write("13", "Sam\nCall Sam.");
        promote(memory, corrections, new NotebookCorrectionUi.Draft("13", "Sam", "Sam Jr."), 100);
        equal("Sam Jr.\nCall Sam Jr..", memory.read("13"));
        var overlap = new NotebookCorrectionUi.Draft("13", "Sam", "Alex");
        promote(memory, corrections, overlap, 200);

        equal(Map.of("shared memory", "Jo\nJo", "shared memory after repeat save", "Jo\nJo",
                        "shared context", "Notebook memory:\nJo\nJo\n\nQuestion:\nWho?",
                        "different case", "Alex", "overlapping wording", "Alex\nCall Sam Jr.."),
                Map.of("shared memory", sharedMemory, "shared memory after repeat save", memory.read("11"),
                        "shared context", sharedContext,
                        "different case", memory.read("12"), "overlapping wording", memory.read("13")));

        memory.write("13", memory.read("13") + "\nFind Sam.");
        equal(NotebookCorrectionUi.SaveResult.SAVED, overlap.save(memory, corrections, 300));
        equal("Alex\nCall Sam Jr..\nFind Alex.", memory.read("13"));

        promote(memory, corrections, new NotebookCorrectionUi.Draft("14", "Sam", "Jo"), 100);
        promote(memory, corrections, new NotebookCorrectionUi.Draft("14", "Pat", "Jo"), 200);
        memory.write("14", "Sam and Pat.");
        var updated = new NotebookCorrectionUi.Draft("14", "Sam", "Alex");
        promote(memory, corrections, updated, 300);
        equal("Alex and Jo.", memory.read("14"));
        equal("Notebook memory:\nAlex and Jo.\n\nQuestion:\nWho?",
                NotebookContext.forNotebook(memory, corrections, "14", "Who?"));
        equal(NotebookCorrectionUi.SaveResult.SAVED, updated.save(memory, corrections, 400));
        equal("Alex and Jo.", memory.read("14"));

        memory.write("13", "Sam and Sam Jr.");
        equal(NotebookCorrectionUi.SaveResult.SAVED, overlap.save(memory, corrections, 400));
        equal("Alex and Sam Jr.", memory.read("13"));
    }

    private static void promote(NotebookMemory memory, NotebookCorrections corrections,
            NotebookCorrectionUi.Draft draft, long firstSaveAt) {
        for (int count = 0; count < NotebookCorrections.PROMOTE_AT; count++) {
            equal(NotebookCorrectionUi.SaveResult.SAVED, draft.save(memory, corrections, firstSaveAt + count));
        }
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
