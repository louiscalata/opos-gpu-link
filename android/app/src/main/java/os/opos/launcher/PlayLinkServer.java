// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.net.BindException;
import java.net.Inet6Address;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    static final int PORT = 8767; // docs/PLAY-FLAVOR.md, transport design.

    /** Opens a fresh socket already bound to one eligible address on the Play link port. */
    interface SocketSource { ServerSocket open(InterfacePollState.Binding binding) throws IOException; }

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
        volatile Throwable failure;

        Run(Executors executors, PlayLinkListener listener, PlayLinkSocketRunner runner) {
            this.executors = executors;
            this.listener = listener;
            this.runner = runner;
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
    private volatile PlayEnrolBridge enrol;
    private final Map<InterfacePollState.Binding, Run> runs = new LinkedHashMap<>();
    private final List<InterfacePollState.Binding> collisions = new ArrayList<>();
    private List<String> tetherAddresses = Collections.emptyList();
    private boolean wifiOverlap;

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
        List<PeerAdmission.Interface> current = interfaces.current();
        var available = InterfacePollState.available(current);
        wifiOverlap = available.wifiOverlap();
        List<String> tether = new ArrayList<>();
        if (current != null) {
            for (var iface : current) {
                if (iface == null || !iface.up() || iface.kind() != PeerAdmission.Kind.USB
                        || iface.prefixes() == null) continue;
                for (var prefix : iface.prefixes()) {
                    if (prefix != null && PeerAdmission.eligible(prefix.address(), iface.kind()))
                        tether.add(prefix.address().getHostAddress());
                }
            }
        }
        tetherAddresses = tether;
        var bindings = available.bindings();
        boolean hadBindings = !runs.isEmpty();
        var iterator = runs.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Run run = entry.getValue();
            if (!bindings.contains(entry.getKey()) || run.failure != null) {
                iterator.remove();
                close(run);
            } else {
                run.runner.poll(current);
            }
        }
        if (enrol == null) enrol = new PlayEnrolBridge(pairing);
        collisions.clear();
        try {
            for (var binding : bindings) {
                if (runs.containsKey(binding)) continue;
                var owner = current.stream().filter(iface -> binding.interfaceName().equals(iface.name()))
                        .findFirst().orElseThrow();
                try {
                    runs.put(binding, bind(binding, owner));
                } catch (BindException collision) {
                    collisions.add(binding);
                }
            }
        } finally {
            nsd.apply(discovery.update(new ArrayList<>(runs.keySet())));
            if (hadBindings && runs.isEmpty()) runtime.listenerStopped();
        }
    }

    private Run bind(InterfacePollState.Binding binding, PeerAdmission.Interface owner) throws IOException {
        ServerSocket socket = Objects.requireNonNull(sockets.open(binding));
        Executors threads = null;
        Run next = null;
        try {
            var address = socket.getInetAddress();
            if (socket.getLocalPort() != PORT || address == null || address.isAnyLocalAddress()
                    || !matches(address, binding.prefix())) {
                throw new IOException("Socket did not bind to the eligible Play link address");
            }
            threads = Objects.requireNonNull(executors.get());
            var tls = new PlayLinkTlsAdapter(engines, threads.handshakes());
            var listener = new PlayLinkListener(clock::getAsLong, () -> { },
                    testTls == null ? tls : testTls, new PlayLinkRequests(runtime.core, enrol),
                    owner, binding.prefix(), enrol, pairWindowDuration);
            var runner = new PlayLinkSocketRunner(socket, interfaces, listener, tls,
                    threads.readers(), threads.requests(), threads.timers(), false);
            next = new Run(threads, listener, runner);
            long deadline = pairing.windowDeadline();
            if (deadline != Long.MIN_VALUE) listener.openWindow(deadline);
            threads.accept().execute(next::serve);
            return next;
        } catch (IOException | RuntimeException failure) {
            if (next != null) close(next);
            else {
                try { socket.close(); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                finally { if (threads != null) threads.close(); }
            }
            throw failure;
        }
    }

    private static boolean matches(java.net.InetAddress address, PeerAdmission.Prefix prefix) {
        return address != null && address.equals(prefix.address())
                && (!(address instanceof Inet6Address v6) || v6.getScopeId() == prefix.scopeId());
    }

    boolean discoveryFailed() { return nsd.failed(); }
    boolean bindCollision() { return !collisions.isEmpty(); }
    boolean wifiOverlap() { return wifiOverlap; }
    boolean hasBindings() { return !runs.isEmpty(); }
    List<String> tetherAddresses() { return tetherAddresses; }

    void tick(boolean visible) throws IOException {
        if (wanted(visible)) {
            start();
            runtime.tick();
            nsd.retryDue();
        } else {
            stop();
        }
    }

    private void close(Run run) {
        try { run.runner.closeBinding(); }
        finally { run.executors.close(); }
    }

    void stop() throws IOException {
        boolean started = enrol != null;
        try {
            for (Run run : runs.values()) close(run);
        } finally {
            runs.clear();
            PlayEnrolBridge bridge = enrol;
            enrol = null;
            if (bridge != null) bridge.stop();
            else pairing.stop();
            collisions.clear();
            tetherAddresses = Collections.emptyList();
            wifiOverlap = false;
            discovery.stop();
            try { nsd.stop(); }
            finally { if (started) runtime.listenerStopped(); }
        }
    }

    PairingState.Open openPairingWindow() throws IOException {
        PairingState.Open result = pairing.openWindow();
        if (result != PairingState.Open.OPENED) return result;
        try {
            for (Run run : runs.values()) run.listener.openWindow(pairing.windowDeadline());
            start();
        } catch (IOException | RuntimeException failure) {
            cancelPairingWindow();
            throw failure;
        }
        return result;
    }

    boolean approve(byte[] request) {
        PlayEnrolBridge bridge = enrol;
        return bridge != null && bridge.approve(request);
    }

    boolean decline(byte[] request) {
        PlayEnrolBridge bridge = enrol;
        return bridge != null && bridge.decline(request);
    }

    void cancelPairingWindow() {
        pairing.cancel();
        for (Run run : runs.values()) run.listener.closeWindow();
    }

    PlayLinkListener listener() {
        return runs.isEmpty() ? null : runs.values().iterator().next().listener;
    }

    PlayLinkListener listener(InterfacePollState.Binding binding) {
        Run run = runs.get(binding);
        return run == null ? null : run.listener;
    }
}
