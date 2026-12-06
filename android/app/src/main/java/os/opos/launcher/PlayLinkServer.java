// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.net.ssl.SSLEngine;

/** Lifecycle calls, periodic ticks and NSD callbacks run on the same owner thread. */
final class PlayLinkServer {
    private static final int PORT = 8767; // docs/PLAY-FLAVOR.md, transport design.

    /** Opens a fresh socket already bound to one eligible address on the Play link port. */
    interface SocketSource { ServerSocket open() throws IOException; }

    /** Fresh, owned executors per start. Accept must run off the owner thread. */
    record Executors(ExecutorService accept, ExecutorService readers, ExecutorService requests,
                     ExecutorService handshakes, ScheduledExecutorService timers) {
        void close() {
            accept.shutdownNow();
            readers.shutdownNow();
            requests.shutdownNow();
            handshakes.shutdownNow();
            timers.shutdownNow();
        }
    }

    private static final class Run {
        final Executors executors;
        final PlayLinkListener listener;
        final PlayLinkSocketRunner runner;
        final PlayEnrolBridge enrol;
        final InterfacePollState.Binding binding;
        volatile Throwable failure;

        Run(Executors executors, PlayLinkListener listener, PlayLinkSocketRunner runner,
            PlayEnrolBridge enrol, InterfacePollState.Binding binding) {
            this.executors = executors;
            this.listener = listener;
            this.runner = runner;
            this.enrol = enrol;
            this.binding = binding;
        }

        void serve() {
            try {
                runner.serve();
            } catch (IOException | RuntimeException error) {
                failure = error;
            }
        }
    }

    final PlayLinkRuntime runtime;
    private final PairingState pairing;
    private final SocketSource sockets;
    private final Supplier<SSLEngine> engines;
    private final PlayLinkSocketRunner.Interfaces interfaces;
    private final Supplier<Executors> executors;
    private final NsdRegistrationState nsd;
    private final InterfacePollState discovery = new InterfacePollState();
    private final LongSupplier clock;
    private final long pairWindowDuration;
    private final PlayLinkListener.TlsPort testTls;
    private Run run;

    PlayLinkServer(PairingFiles files, AnswerHost host, LinkLanes lanes, DoubleSupplier runtimeClock,
                   IntFunction<byte[]> random, String phoneLabel, SocketSource sockets,
                   Supplier<SSLEngine> engines, PlayLinkSocketRunner.Interfaces interfaces,
                   NsdRegistrationState.Port nsd, byte[] fingerprint, LongSupplier clock,
                   BooleanSupplier unlocked, Supplier<Executors> executors, long pairWindowDuration)
            throws IOException {
        this(files.load().computers, files, host, lanes, runtimeClock, random, phoneLabel, sockets, engines,
                interfaces, nsd, fingerprint, clock, unlocked, executors, pairWindowDuration, null);
    }

    PlayLinkServer(List<PairingState.Computer> saved, PairingState.Saver saver, AnswerHost host,
                   LinkLanes lanes, DoubleSupplier runtimeClock, IntFunction<byte[]> random,
                   String phoneLabel, SocketSource sockets, Supplier<SSLEngine> engines,
                   PlayLinkSocketRunner.Interfaces interfaces, NsdRegistrationState.Port nsd,
                   byte[] fingerprint, LongSupplier clock, BooleanSupplier unlocked,
                   Supplier<Executors> executors, long pairWindowDuration, PlayLinkListener.TlsPort testTls) {
        if (pairWindowDuration <= 0 || pairWindowDuration == Long.MAX_VALUE)
            throw new IllegalArgumentException("finite positive pairing duration required");
        pairing = new PairingState(saved, pairWindowDuration, Objects.requireNonNull(clock),
                Objects.requireNonNull(random), Objects.requireNonNull(unlocked),
                new PlayPairChecks(fingerprint), Objects.requireNonNull(saver));
        runtime = new PlayLinkRuntime(pairing, host, lanes, runtimeClock, random, phoneLabel);
        this.sockets = Objects.requireNonNull(sockets);
        this.engines = Objects.requireNonNull(engines);
        this.interfaces = Objects.requireNonNull(interfaces);
        this.executors = Objects.requireNonNull(executors);
        this.nsd = new NsdRegistrationState(Objects.requireNonNull(nsd), clock);
        this.clock = clock;
        this.pairWindowDuration = pairWindowDuration;
        this.testTls = testTls;
    }

    boolean wanted(boolean visible) throws IOException {
        return visible || pairing.windowActive() || runtime.hasQueuedOrLeasedTurn();
    }

    void reconcile(boolean visible) throws IOException {
        if (wanted(visible)) start();
        else stop();
    }

    void start() throws IOException {
        checkAccept();
        if (run != null) return;
        ServerSocket socket = null;
        Executors threads = null;
        try {
            socket = Objects.requireNonNull(sockets.open());
            List<PeerAdmission.Interface> current = interfaces.current();
            var address = socket.getInetAddress();
            List<InterfacePollState.Binding> bindings = new ArrayList<>();
            for (var binding : InterfacePollState.available(current).bindings()) {
                if (matches(address, binding.prefix())) bindings.add(binding);
            }
            if (socket.getLocalPort() != PORT || bindings.size() != 1)
                throw new IOException("No unique eligible Play link binding on port " + PORT);
            var binding = bindings.get(0);
            var owner = current.stream().filter(iface -> iface != null
                    && binding.interfaceName().equals(iface.name())).findFirst().orElseThrow();
            threads = Objects.requireNonNull(executors.get());
            var tls = new PlayLinkTlsAdapter(engines, threads.handshakes());
            var enrol = new PlayEnrolBridge(pairing);
            var listener = new PlayLinkListener(clock::getAsLong, () -> { },
                    testTls == null ? tls : testTls, new PlayLinkRequests(runtime.core, enrol),
                    owner, binding.prefix(), enrol, pairWindowDuration);
            var runner = new PlayLinkSocketRunner(socket, interfaces, listener, tls,
                    threads.readers(), threads.requests(), threads.timers(), false);
            Run next = new Run(threads, listener, runner, enrol, binding);
            run = next;
            long deadline = pairing.windowDeadline();
            if (deadline != Long.MIN_VALUE) listener.openWindow(deadline);
            applyDiscovery(bindings);
            threads.accept().execute(next::serve);
        } catch (IOException | RuntimeException failure) {
            try {
                if (run != null) stop();
                else {
                    pairing.stop();
                    try { if (socket != null) socket.close(); }
                    finally { if (threads != null) threads.close(); }
                }
            } catch (IOException | RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private static boolean matches(java.net.InetAddress address, PeerAdmission.Prefix prefix) {
        return address != null && address.equals(prefix.address())
                && (!(address instanceof Inet6Address v6) || v6.getScopeId() == prefix.scopeId());
    }

    private void applyDiscovery(List<InterfacePollState.Binding> bindings) {
        // The NSD port advertises the injected socket only while its binding is eligible.
        nsd.apply(discovery.update(bindings));
    }

    boolean discoveryFailed() { return nsd.failed(); }

    /** The owner calls this on the design's two-second interface cadence and on network changes. */
    void tick(boolean visible) throws IOException {
        checkAccept();
        try {
            runtime.tick();
        } finally {
            try {
                if (run != null) {
                    List<PeerAdmission.Interface> current;
                    try { current = interfaces.current(); }
                    catch (RuntimeException unavailable) { current = null; }
                    run.runner.poll(current);
                    var bindings = InterfacePollState.available(current).bindings();
                    applyDiscovery(bindings.contains(run.binding)
                            ? Collections.singletonList(run.binding) : Collections.emptyList());
                }
                reconcile(visible);
            } finally { nsd.retryDue(); }
        }
    }

    private void checkAccept() throws IOException {
        if (run == null || run.failure == null) return;
        var error = new IOException("Play link accept failed", run.failure);
        try { stop(); }
        catch (IOException | RuntimeException cleanup) { error.addSuppressed(cleanup); }
        throw error;
    }

    void stop() throws IOException {
        Run previous = run;
        if (previous == null) return;
        run = null;
        try {
            previous.runner.close();
        } finally {
            previous.executors.accept().shutdownNow();
            discovery.stop();
            try { nsd.stop(); }
            finally { runtime.listenerStopped(); }
        }
    }

    PairingState.Open openPairingWindow() throws IOException {
        checkAccept();
        if (run == null) {
            PairingState.Open result = pairing.openWindow();
            if (result == PairingState.Open.OPENED) start();
            return result;
        }
        synchronized (run.listener) {
            run.listener.expireWindow();
            PairingState.Open result = pairing.openWindow();
            if (result == PairingState.Open.OPENED) {
                try { run.listener.openWindow(pairing.windowDeadline()); }
                catch (RuntimeException failure) {
                    run.listener.ownerEvict();
                    throw failure;
                }
            }
            return result;
        }
    }

    boolean approve(byte[] request) { return run != null && run.enrol.approve(request); }

    boolean decline(byte[] request) { return run != null && run.enrol.decline(request); }

    void cancelPairingWindow() {
        if (run != null) run.listener.ownerEvict();
    }

    PlayLinkListener listener() { return run == null ? null : run.listener; }
}
