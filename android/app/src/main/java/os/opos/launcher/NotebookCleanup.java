package os.opos.launcher;

final class NotebookCleanup {
    private NotebookCleanup() {}

    static void clearOwnedRecords(NotebookChats chats, NotebookMemory memory,
                                  NotebookCorrections corrections, String notebookId) {
        if (!NotebookChats.isId(notebookId)) return;
        if (chats != null) chats.removeNotebook(notebookId);
        if (memory != null) memory.write(notebookId, "");
        if (corrections != null) corrections.clear(notebookId);
    }
}
