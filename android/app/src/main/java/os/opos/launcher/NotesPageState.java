package os.opos.launcher;

/** Host-tested navigation and empty draft rules for Notes. */
final class NotesPageState {
    enum View { CLOSED, LIST, EDITOR }
    private NotesPageState() {}
    static View open() { return View.LIST; }
    static View edit() { return View.EDITOR; }
    static View back(View current) { return current == View.EDITOR ? View.LIST : View.CLOSED; }
    static boolean persist(String text) { return text != null && !text.isEmpty(); }
}
