package os.opos.launcher;

final class NotebookOwnedRecords {
    private NotebookOwnedRecords() {}

    static void clear(NotebookMemory memory, NotebookCorrections corrections, String notebookId) {
        if (notebookId == null || !notebookId.matches("[0-9]{1,19}")) return;
        if (memory != null) memory.write(notebookId, "");
        if (corrections != null) corrections.clear(notebookId);
    }
}
