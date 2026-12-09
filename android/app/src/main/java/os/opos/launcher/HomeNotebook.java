package os.opos.launcher;

/** Resolves the notebook used for questions asked from Home. */
final class HomeNotebook {
    static final String HOME_NOTEBOOK_ID = "1000000";

    private HomeNotebook() {}

    static NotebookStore.Notebook ensure(NotebookStore store, NotebookChats chats, NotebookMemory memory,
                                         NotebookCorrections corrections, String title, long nowMs) {
        NotebookStore.Notebook byTitle = null;
        for (NotebookStore.Notebook book : store.notebooks()) {
            if (HOME_NOTEBOOK_ID.equals(book.id)) return book;
            if (byTitle == null && title.equals(book.title)) byTitle = book;
        }
        if (byTitle != null) return byTitle;
        if (store.validateNotebookTitle(HOME_NOTEBOOK_ID, title)
                != NotebookStore.TitleValidation.VALID) return null;

        NotebookStore.Notebook home = new NotebookStore.Notebook(HOME_NOTEBOOK_ID, nowMs, title);
        NotebookCleanup.clearOwnedRecords(chats, memory, corrections, home.id);
        store.upsert(home);
        return home;
    }

    /** An open Notes page without a selection has no target. */
    static String targetForAsk(boolean notesPageOpen, String selectedNotebookId,
                               NotebookStore.Notebook home) {
        if (!notesPageOpen) return home == null ? null : home.id;
        return selectedNotebookId == null || selectedNotebookId.isEmpty()
                ? null : selectedNotebookId;
    }
}
