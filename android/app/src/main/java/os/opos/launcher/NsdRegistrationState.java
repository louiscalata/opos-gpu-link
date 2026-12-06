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
    private final java.util.function.LongSupplier clock;
    private int generation;
    private boolean wanted;
    private boolean active;
    private boolean pending;
    private boolean unregistering;
    private boolean cleanupNeeded;
    private boolean failed;
    // Chosen default; .design.md only requires a visible, retryable registration failure.
    static final long[] RETRY_BACKOFF_MS = {1_000, 2_000, 4_000, 8_000};
    private int retryFailures;
    private long retryAfter;

    NsdRegistrationState(Port port) { this(port, () -> System.nanoTime() / 1_000_000); }
    NsdRegistrationState(Port port, java.util.function.LongSupplier clock) {
        this.port = port;
        this.clock = clock;
    }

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

    void retryDue() {
        if (failed && clock.getAsLong() >= retryAfter) retry();
    }

    long retryDelayMs() {
        return RETRY_BACKOFF_MS[Math.min(retryFailures, RETRY_BACKOFF_MS.length - 1)];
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
                retryFailures = 0;
                attempt();
            }
            public void failure() {
                if (current != generation) return;
                unregistering = false;
                failed = true;
                retryAfter = clock.getAsLong() + retryDelayMs();
                retryFailures++;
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
                retryFailures = 0;
                cleanupNeeded = true;
            }
            public void failure() {
                if (current != generation) return;
                pending = false;
                failed = true;
                retryAfter = clock.getAsLong() + retryDelayMs();
                retryFailures++;
                cleanupNeeded = false;
            }
        });
    }
}
