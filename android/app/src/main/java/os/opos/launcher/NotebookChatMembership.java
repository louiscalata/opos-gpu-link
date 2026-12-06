package os.opos.launcher;

final class NotebookChatMembership {
    private NotebookChatMembership() {}

    static void record(NotebookChats chats, String notebookId, String chatId, long atMs) {
        if (chats == null || !NotebookChats.isId(notebookId) || !NotebookChats.isId(chatId)) return;
        chats.add(notebookId, chatId, atMs);
    }
}
