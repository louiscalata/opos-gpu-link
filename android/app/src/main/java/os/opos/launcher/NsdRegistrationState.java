package os.opos.launcher;

/** Single-thread only: the port delivers callbacks on the thread that calls apply, retry and stop. */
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
    private boolean unregistering;
    private boolean cleanupNeeded;
    private boolean failed;

    NsdRegistrationState(Port port) { this.port = port; }

    void apply(InterfacePollState.Decision decision) {
        if (decision.withdraw()) {
            wanted = false;
            withdraw();
        }
        if (decision.register()) {
            wanted = true;
            attempt();
        }
    }

    void retry() {
        if (!failed) return;
        failed = false;
        if (cleanupNeeded) unregister();
        else if (wanted) attempt();
    }

    boolean failed() { return failed; }
    boolean active() { return active; }

    void stop() {
        wanted = false;
        withdraw();
    }

    private void withdraw() {
        if (unregistering) return;
        generation++;
        active = false;
        pending = false;
        if (cleanupNeeded) unregister();
        else failed = false;
    }

    private void unregister() {
        if (!cleanupNeeded || unregistering) return;
        unregistering = true;
        int current = ++generation;
        port.unregister(new Callback() {
            public void success() {
                if (current != generation) return;
                unregistering = false;
                cleanupNeeded = false;
                failed = false;
                attempt();
            }
            public void failure() {
                if (current != generation) return;
                unregistering = false;
                failed = true;
            }
        });
    }

    private void attempt() {
        if (!wanted || active || pending || cleanupNeeded || unregistering || failed) return;
        pending = true;
        cleanupNeeded = true;
        int current = ++generation;
        port.register(new Callback() {
            public void success() {
                if (current != generation) return;
                pending = false;
                active = true;
                cleanupNeeded = true;
            }
            public void failure() {
                if (current != generation) return;
                pending = false;
                failed = true;
                cleanupNeeded = false;
            }
        });
    }
}
