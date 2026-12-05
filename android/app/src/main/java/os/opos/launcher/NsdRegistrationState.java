package os.opos.launcher;

/** Serial NSD registration with callback identity so stale results cannot restart it. */
final class NsdRegistrationState {
    interface Port {
        void register(Callback callback);
        void unregister(Callback callback);
    }
    interface Callback {
        void success();
        void failure();
    }

    private final Port port;
    private int generation;
    private boolean wanted;
    private boolean active;
    private boolean pending;
    private boolean failed;

    NsdRegistrationState(Port port) { this.port = port; }

    void apply(InterfacePollState.Decision decision) {
        if (decision.withdraw()) withdraw();
        if (decision.register()) {
            wanted = true;
            attempt();
        }
    }

    void retry() {
        if (failed && wanted) attempt();
    }

    boolean failed() { return failed; }
    boolean active() { return active; }

    void stop() {
        withdraw();
        wanted = false;
    }

    private void withdraw() {
        generation++;
        wanted = false;
        failed = false;
        if (active || pending) port.unregister(new Callback() {
            public void success() { }
            public void failure() { }
        });
        active = false;
        pending = false;
    }

    private void attempt() {
        if (!wanted || active || pending) return;
        failed = false;
        pending = true;
        int current = ++generation;
        port.register(new Callback() {
            public void success() {
                if (current != generation || !wanted) return;
                pending = false;
                active = true;
            }
            public void failure() {
                if (current != generation || !wanted) return;
                pending = false;
                failed = true;
            }
        });
    }
}
