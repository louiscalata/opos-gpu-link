package os.opos.launcher;

/** Host-tested rewrite panel state transitions. */
final class RewritePanelState {
    enum State { CLOSED, OPTIONS, RUNNING, PREVIEW }
    private RewritePanelState() {}
    static State run() { return State.RUNNING; }
    static State result(boolean success) { return success ? State.PREVIEW : State.OPTIONS; }
    static State cancel() { return State.OPTIONS; }
    static State discard() { return State.CLOSED; }
}
