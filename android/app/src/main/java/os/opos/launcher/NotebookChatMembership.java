package os.opos.launcher;

final class NotebookChatMembership {
    private NotebookChatMembership() {}

    static String ownerAtSend(boolean notesPageOpen, String notebookId) {
        return notesPageOpen && NotebookChats.isId(notebookId) ? notebookId : "";
    }

    static boolean recordIfOwned(NotebookChats chats, NotebookStore store,
                                 String ownerId, String chatId, long atMs) {
        return store != null && NotebookChats.isId(ownerId) && store.hasNotebookId(ownerId)
                && record(chats, ownerId, chatId, atMs);
    }

    static boolean record(NotebookChats chats, String notebookId, String chatId, long atMs) {
        if (chats == null || !NotebookChats.isId(notebookId) || !NotebookChats.isId(chatId)) return false;
        chats.add(notebookId, chatId, atMs);
        return true;
    }
}
