// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.LongSupplier;

import static os.opos.launcher.PlayEnrolBridgeTest.*;

final class PlayLinkServerTest {
    // Existing test fixture duration, not the production policy.
    private static final long WINDOW = PlayLinkListener.REQUEST_MS;
    private static final byte[] EMPTY = new byte[0];

    public static void main(String[] args) throws Exception {
        readVectors();
        enrolAndSignedStatus();
        wantedAndStop();
        leaseTransitions();
        delayedLockOwner();
        pairingWindows();
        discovery();
        rebind(false);
        rebind(true);
        multipleBindings();
        refusedBind();
        rollback();
        System.out.println("PlayLinkServerTest: OK");
    }

    private static void enrolAndSignedStatus() throws Exception {
        var phone = new Phone();
        var reset = new PlayPairingReset(true, true, phone,
                () -> new PairingFiles.Result(PairingFiles.Status.NONE, List.of()),
                () -> { throw new AssertionError("already reset"); }, () -> { });
        phone.server.setPairingReset(reset);
        check(phone.server.newLinkKeyNotice(), "restart during reset keeps notice");
        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "owner opens and starts");
        var candidate = phone.connect();
        phone.enrol(candidate, "commit", label(), commitment());
        check(Arrays.equals(body(phone.response), frame("challenge", requestId(), phoneNonce())), "challenge");
        phone.enrol(candidate, "reveal", key(), nonce());
        check(phone.response == null, "reveal waits for the owner");
        var prompt = (Map<?, ?>) phone.server.runtime.snapshot().get("pending");
        check(LinkProto.hex(requestId()).equals(prompt.get("request_id"))
                && PairingPrompt.validCode((String) prompt.get("code"))
                && ((Number) prompt.get("seconds")).longValue() == WINDOW / 1000,
                "UI snapshot contains the current approval identity and deadline before the first pairing");
        check(!phone.server.approve(new byte[PlayPair.REQUEST_ID_BYTES]), "stale prompt cannot approve");
        check(phone.server.approve(requestId()), "approve displayed code");
        check(Arrays.equals(body(phone.response), frame("phone-approved", tag("phone-approved"))), "approved");
        phone.enrol(candidate, "companion-confirm", tag("companion-confirm"));
        check(Arrays.equals(body(phone.response), frame("phone-confirm", tag("phone-confirm"))), "confirmed");
        check(phone.server.newLinkKeyNotice(), "confirmation alone keeps notice");
        phone.enrol(candidate, "companion-saved", tag("companion-saved"));
        check(!phone.server.newLinkKeyNotice(), "durably saved pairing clears notice");
        check(Arrays.equals(body(phone.response), frame("phone-ready", tag("phone-ready"))), "ready");
        check(candidate.closed && phone.saved.size() == 1 && !phone.server.runtime.pairing.windowActive(),
                "phone-ready saves and closes pairing");
        var refused = phone.connect();
        phone.enrol(refused, "commit", label(), commitment());
        check(refused.closed && phone.response == null, "enrolment needs a new window");

        String id = phone.saved.get(0).id();
        byte[] epoch = phone.hello(id);
        byte[] nonce = new byte[LinkProto.NONCE_BYTES];
        byte[] status = bytes("{\"state\":\"ready\",\"lease\":null,\"copied\":null,\"total\":null,"
                + "\"gpu\":null,\"tokens\":null,\"tps\":null,\"error\":null}");
        String signature = LinkProto.request_mac(key(), epoch, "POST", "/v1/status", "", nonce, status);
        String headers = "X-Link-Pc: " + id + "\r\nX-Link-Proto: " + LinkProto.PROTO
                + "\r\nX-Link-Nonce: " + HexFormat.of().formatHex(nonce) + "\r\nX-Link-Mac: " + signature + "\r\n";
        phone.send(phone.connect(), "POST", "/v1/status", headers, status);
        check(wire(phone.response).startsWith("HTTP/1.1 200"), "signed status accepted on fresh connection");
        check(wire(phone.response).contains("X-Link-Mac: "
                + LinkProto.reply_mac(key(), nonce, 200, "", body(phone.response)) + "\r\n"), "signed response");
        phone.server.stop();
        phone.server.start();
        check(!Arrays.equals(epoch, phone.hello(id)), "new signing epoch after restart");
        phone.send(phone.connect(), "POST", "/v1/status", headers, status);
        check(wire(phone.response).startsWith("HTTP/1.1 401"), "old signing epoch refused");
        phone.server.stop();
    }

    private static void wantedAndStop() throws Exception {
        var computer = new PairingState.Computer("Computer", key());
        var phone = new Phone(computer);
        phone.server.reconcile(false);
        check(phone.socket == null, "idle background stays stopped");
        phone.server.reconcile(true);
        var first = phone.socket;
        phone.server.start();
        check(first == phone.socket && phone.registers == 1, "visible starts once");
        phone.server.reconcile(false);
        phone.server.stop();
        check(first.closed && phone.unregisters == 1, "idle background stops once");

        var answer = phone.store.ask("gpu", "Question", "Model", null);
        phone.server.reconcile(false);
        check(phone.server.listener() != null, "queued turn keeps the link running");
        phone.store.begin(answer.id, null, computer.id());
        phone.lanes.run("gpu", () -> phone.lanes.offer(computer.id(), "gpu", answer.id));
        phone.server.reconcile(false);
        check(phone.server.listener() != null, "leased turn keeps the link running");

        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "open before stop");
        phone.connectHandshake = false;
        var pending = phone.connect();
        var callback = phone.handshake;
        var oldNsd = phone.registration;
        var oldListener = phone.server.listener();
        phone.server.stop();
        callback.complete(true);
        oldNsd.success();
        check(pending.closed && oldListener.activeCount() == 0, "late handshake ignored");
        check(phone.server.runtime.pairing.view().closed == PairingState.Closed.STOPPED, "window invalidated");
        check("paused".equals(phone.store.get(answer.id).state) && phone.lanes.lease(computer.id(), "gpu") == null,
                "stop pauses the leased turn");
        phone.server.reconcile(false);
        check(phone.server.listener() == null, "paused turn alone does not keep listener running");

        var queued = phone.store.ask("g2", "Queued question", "Model", null);
        phone.server.reconcile(false);
        phone.server.stop();
        var unchanged = phone.store.get(queued.id);
        check("waiting".equals(unchanged.state) && unchanged.error == null,
                "unleased turn remains eligible in the queue after stop");
        phone.server.reconcile(false);
        check(phone.server.listener() != null, "queued work is still wanted after a later start");
        phone.server.stop();
    }

    private static void leaseTransitions() throws Exception {
        var computer = new PairingState.Computer("Computer", key());
        var phone = new Phone(computer);
        phone.server.start();
        try {
            var runtime = phone.server.runtime;
            var updates = new ArrayList<Long>();
            runtime.onLeaseChanged(() -> updates.add(runtime.leaseRemainingMillis()));
            byte[] epoch = phone.hello(computer.id());
            long ttl = (long) (PlayLinkTick.LINK_SECONDS * 1000);
            phone.signed(computer, epoch, 1, "POST", "/v1/advertise",
                    bytes("{\"models\":[{\"id\":\"alpha\",\"label\":\"Alpha\",\"maker\":\"Maker\",\"gpu\":null}]}"));
            check(updates.get(updates.size() - 1) == 0, "advertising holds no lease");
            phone.store.ask("g1", "Question", "Model", null);
            phone.beforeReply = () -> check(updates.get(updates.size() - 1) == ttl,
                    "new lease reaches the lock owner before sending work");
            phone.signed(computer, epoch, 2, "GET", "/v1/lanes/g1/work?wait=0", EMPTY);
            phone.beforeReply = () -> { };
            var offer = LinkProto.loads(body(phone.response), LinkProto.STATUS_BODY_LIMIT);
            String lease = (String) offer.get("lease");
            check(lease != null, "work delivered");
            phone.now += 500;
            check(runtime.leaseRemainingMillis() == ttl - 500, "deadline moves with elapsed time");
            phone.signed(computer, epoch, 3, "POST", "/v1/lanes/g1/status", bytes(
                    "{\"state\":\"ready\",\"lease\":\"" + lease + "\",\"copied\":null,\"total\":null,"
                    + "\"gpu\":null,\"tokens\":null,\"tps\":null,\"error\":null}"));
            check(updates.get(updates.size() - 1) == ttl, "status renews immediately");
            phone.signed(computer, epoch, 4, "POST", "/v1/runs/" + lease + "/text",
                    bytes("{\"offset\":0,\"text\":\"done\",\"done\":true,\"finish\":\"stop\"}"));
            check(updates.get(updates.size() - 1) == 0, "completion releases immediately");

            var cancelled = phone.store.ask("g1", "Another question", "Model", null);
            phone.signed(computer, epoch, 5, "GET", "/v1/lanes/g1/work?wait=0", EMPTY);
            check(updates.get(updates.size() - 1) == ttl, "next lease holds locks");
            check(phone.link.post(Map.of("action", "cancel", "id", cancelled.id)).status == 200,
                    "local cancellation succeeds");
            check(updates.get(updates.size() - 1) == 0, "cancel releases immediately without a poll");
        } finally {
            phone.server.stop();
        }
    }

    private static void delayedLockOwner() throws Exception {
        var computer = new PairingState.Computer("Computer", key());
        var phone = new Phone(computer);
        var posts = new LinkedBlockingQueue<Runnable>();
        var worker = Executors.newSingleThreadExecutor(task -> {
            var thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        var port = new PlayLeaseLocksTest.FakeLocks();
        var locks = new PlayLeaseLocks(port, port);
        Thread owner = Thread.currentThread();
        var runtime = phone.server.runtime;
        long ttl = (long) (PlayLinkTick.LINK_SECONDS * 1000);
        phone.server.start();
        try {
            runtime.onLeaseChanged(() -> PlayLeaseLocks.updateOnOwner(Thread.currentThread() == owner,
                    posts::add, () -> locks.update(true, runtime.leaseRemainingMillis())));
            byte[] epoch = phone.hello(computer.id());
            check(posts.isEmpty(), "owner updates inline");
            phone.signed(computer, epoch, 1, "POST", "/v1/advertise",
                    bytes("{\"models\":[{\"id\":\"alpha\",\"label\":\"Alpha\",\"maker\":\"Maker\",\"gpu\":null}]}"));
            phone.store.ask("g1", "Question", "Model", null);
            phone.beforeReply = () -> check(port.remaining == ttl - 500, "locks held before writing work");
            var offer = new FutureTask<>(() -> {
                phone.signed(computer, epoch, 2, "GET", "/v1/lanes/g1/work?wait=0", EMPTY);
                return (String) LinkProto.loads(body(phone.response), LinkProto.STATUS_BODY_LIMIT).get("lease");
            });
            worker.execute(offer);
            Runnable acquire = waitingUpdate(posts, offer);
            check(phone.response == null && port.remaining == 0, "no work delivered during owner delay");
            phone.now += 500;
            acquire.run();
            waitingUpdate(posts, offer).run(); // Delivery establishes the new activity time.
            String lease = offer.get(5, TimeUnit.SECONDS);
            check(lease != null && port.delay == ttl, "delivery schedules expiry at the lease deadline");

            phone.beforeReply = () -> check(port.remaining == 0, "locks released before completion reply");
            var complete = new FutureTask<Void>(() -> {
                phone.signed(computer, epoch, 3, "POST", "/v1/runs/" + lease + "/text",
                        bytes("{\"offset\":0,\"text\":\"done\",\"done\":true,\"finish\":\"stop\"}"));
                return null;
            });
            worker.execute(complete);
            Runnable release = waitingUpdate(posts, complete);
            check(port.remaining > 0 && phone.response == null, "completion waits for the owner");
            release.run();
            complete.get(5, TimeUnit.SECONDS);
            check(port.remaining == 0 && port.expiry == null, "completion returns with locks released");

            var cancelled = phone.store.ask("g1", "Another question", "Model", null);
            phone.beforeReply = () -> { };
            phone.signed(computer, epoch, 4, "GET", "/v1/lanes/g1/work?wait=0", EMPTY);
            var cancel = new FutureTask<Void>(() -> {
                check(phone.link.post(Map.of("action", "cancel", "id", cancelled.id)).status == 200,
                    "local cancellation succeeds");
                return null;
            });
            worker.execute(cancel);
            release = waitingUpdate(posts, cancel);
            check(port.remaining > 0, "cancel waits for the owner");
            release.run();
            cancel.get(5, TimeUnit.SECONDS);
            check(port.remaining == 0 && port.expiry == null, "cancel returns with locks released");

            phone.store.ask("g1", "Expired question", "Model", null);
            phone.beforeReply = () -> { throw new AssertionError("expired work written"); };
            var expired = new FutureTask<Void>(() -> {
                byte[] nonce = new byte[LinkProto.NONCE_BYTES];
                nonce[0] = 5;
                String target = "/v1/lanes/g1/work?wait=0";
                String signature = LinkProto.request_mac(computer.key(), epoch, "GET", target, "", nonce, EMPTY);
                phone.send(phone.connect(), "GET", target, phone.signedHeaders(computer, nonce, signature), EMPTY);
                return null;
            });
            worker.execute(expired);
            acquire = waitingUpdate(posts, expired);
            phone.now += ttl;
            acquire.run();
            waitingUpdate(posts, expired).run();
            expired.get(5, TimeUnit.SECONDS);
            check(phone.response == null && port.remaining == 0, "expired offer sends no work");
        } finally {
            worker.shutdownNow();
            phone.server.stop();
        }
    }

    private static Runnable waitingUpdate(LinkedBlockingQueue<Runnable> posts, FutureTask<?> request)
            throws InterruptedException {
        Runnable update = posts.poll(5, TimeUnit.SECONDS);
        check(update != null && !request.isDone(), "request waits for the posted lock update");
        return update;
    }

    private static void pairingWindows() throws Exception {
        var phone = new Phone();
        phone.unlocked = false;
        check(phone.server.openPairingWindow() == PairingState.Open.LOCKED && phone.socket == null,
                "locked owner opens neither window nor listener");
        phone.unlocked = true;
        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "open");
        check(phone.server.openPairingWindow() == PairingState.Open.ALREADY_OPEN, "no deadline reset");
        phone.server.reconcile(false);
        var candidate = phone.connect();
        phone.enrol(candidate, "commit", label(), commitment());
        phone.enrol(candidate, "reveal", key(), nonce());
        check(phone.server.decline(requestId()) && candidate.closed
                && !phone.server.runtime.pairing.windowActive(), "decline closes both");
        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "open again");
        candidate = phone.connect();
        phone.enrol(candidate, "commit", label(), commitment());
        phone.server.cancelPairingWindow();
        check(candidate.closed && !phone.server.runtime.pairing.windowActive(), "cancel closes both");
        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "open after cancel");
        for (int unit = 0; unit < PairingState.MAX_CHALLENGES_PER_WINDOW; unit++) {
            candidate = phone.connect();
            phone.enrol(candidate, "commit", label(), commitment());
            phone.server.listener().disconnected(candidate);
        }
        candidate = phone.connect();
        phone.enrol(candidate, "commit", label(), commitment());
        check(candidate.closed && phone.response == null
                && phone.server.runtime.pairing.view().closed == PairingState.Closed.OUT_OF_CHALLENGES,
                "exhausted window refuses another attempt");
        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "open after exhaustion");
        candidate = phone.connect();
        phone.enrol(candidate, "commit", label(), commitment());
        phone.now += WINDOW;
        phone.server.tick(false);
        check(candidate.closed && phone.server.listener() == null
                && phone.server.runtime.pairing.view().closed == PairingState.Closed.EXPIRED, "expiry stops both");
    }

    private static void discovery() throws Exception {
        var phone = new Phone();
        phone.server.start();
        phone.registration.failure();
        check(phone.server.discoveryFailed(), "registration failure visible");
        phone.server.tick(true);
        check(phone.registers == 1, "registration retry waits for backoff");
        phone.now += NsdRegistrationState.RETRY_BACKOFF_MS[0];
        phone.server.tick(true);
        check(phone.registers == 2, "tick retries registration");
        phone.registration.success();

        var peer = phone.connect();
        var oldRegistration = phone.registration;
        phone.interfaces = List.of();
        phone.server.tick(true);
        check(peer.closed && phone.unregisters == 1, "interface loss closes peers and withdraws NSD");
        phone.interfaces = List.of(phone.owner);
        phone.server.tick(true);
        check(phone.registers == 3, "restored interface registers again");
        oldRegistration.failure();
        check(!phone.server.discoveryFailed(), "late NSD callback ignored");
        phone.server.stop();
    }

    private static void rebind(boolean loseAddressFirst) throws Exception {
        var phone = new Phone();
        phone.server.reconcile(true);
        phone.registration.success();
        var oldSocket = phone.socket;
        var oldListener = phone.server.listener();
        var oldRegistration = phone.registration;
        var oldExecutor = phone.executor;
        var peer = phone.connect();

        if (loseAddressFirst) {
            phone.interfaces = List.of();
            phone.server.tick(true);
            check(oldSocket.closed && oldExecutor.isShutdown() && peer.closed
                    && phone.server.listener() == null && phone.advertisedAddress == null,
                    "address loss stops the run and withdraws NSD while visible");
        }
        var address = InetAddress.getByName("192.168.1.9");
        var original = phone.owner.prefixes().get(0);
        var replacement = new PeerAdmission.Prefix(address, original.length(), original.scopeId());
        phone.interfaces = List.of(new PeerAdmission.Interface(phone.owner.name(), phone.owner.kind(),
                true, List.of(replacement)));
        phone.server.tick(true);
        check(oldSocket.closed && oldExecutor.isShutdown() && peer.closed
                && phone.unregisters == 1, "old binding shuts down once");
        check(phone.server.listener() != null && phone.server.listener() != oldListener
                && !phone.socket.closed && address.equals(phone.socket.getInetAddress()),
                "new listener uses the replacement address");
        check(phone.registers == 2 && phone.registration != oldRegistration
                && address.equals(phone.advertisedAddress), "NSD advertises the replacement address");
        phone.server.stop();
    }

    private static void multipleBindings() throws Exception {
        var phone = new Phone();
        var usb = tether("172.16.1.2");
        phone.interfaces = List.of(phone.owner, usb);
        check(phone.server.openPairingWindow() == PairingState.Open.OPENED, "open on both bindings");
        var wifiBinding = binding(phone.owner);
        var usbBinding = binding(usb);
        var wifiListener = phone.server.listener(wifiBinding);
        var usbListener = phone.server.listener(usbBinding);
        var usbSocket = phone.sockets.get(usbBinding);
        check(wifiListener != null && usbListener != null && wifiListener != usbListener
                && phone.sockets.size() == 2 && phone.registers == 1, "two bindings, one registration");
        check(phone.server.tetherAddresses().equals(List.of("172.16.1.2")), "tether address exposed");
        var first = phone.connect();
        phone.enrol(first, "commit", label(), commitment());

        var second = new PlayLinkListenerTest.Socket("172.16.1.3", "172.16.1.2");
        usbListener.accepted(second, phone.interfaces);
        check(!second.closed, "USB peer accepted");
        byte[] commit = frame("commit", label(), commitment());
        var request = new ByteArrayOutputStream();
        request.writeBytes(bytes("POST /v1/play/enrol HTTP/1.1\r\nHost: 172.16.1.2:8767\r\n"
                + "Content-Type: application/octet-stream\r\nContent-Length: " + commit.length + "\r\n\r\n"));
        request.writeBytes(commit);
        usbListener.read(second, request.toByteArray());
        check(second.closed && !first.closed, "both bindings share one pending enrolment slot");

        var replacement = tether("172.16.1.9");
        phone.interfaces = List.of(phone.owner, replacement);
        phone.server.tick(false);
        check(usbSocket.closed && phone.server.listener(usbBinding) == null
                && phone.server.listener(binding(replacement)) != null
                && phone.server.listener(wifiBinding) == wifiListener && !first.closed,
                "only the changed binding is replaced");
        phone.enrol(first, "reveal", key(), nonce());
        check(phone.server.approve(requestId()), "first binding retains the shared pending approval");
        phone.server.stop();
    }

    private static void refusedBind() throws Exception {
        var phone = new Phone();
        phone.wildcard = true;
        try {
            phone.server.start();
            throw new AssertionError("wildcard should be refused");
        } catch (IOException expected) {
            check(phone.socket.closed && phone.server.listener() == null && phone.registers == 0,
                    "wildcard socket closed before serving or advertising");
        }
        phone.wildcard = false;
        var usb = tether("172.16.1.2");
        phone.collision = binding(usb);
        phone.interfaces = List.of(phone.owner, usb);
        phone.server.reconcile(true);
        check(phone.server.bindCollision() && phone.server.listener(binding(phone.owner)) != null
                && phone.server.listener(phone.collision) == null, "collision reported while Wi-Fi stays usable");
        phone.collision = null;
        phone.server.tick(true);
        check(!phone.server.bindCollision() && phone.server.listener(binding(usb)) != null, "collision retried");
        phone.server.stop();
    }

    private static PeerAdmission.Interface tether(String address) throws IOException {
        var prefix = new PeerAdmission.Prefix(InetAddress.getByName(address), 24, 0);
        return new PeerAdmission.Interface("rndis0", PeerAdmission.Kind.USB, true, List.of(prefix));
    }

    private static InterfacePollState.Binding binding(PeerAdmission.Interface iface) {
        return new InterfacePollState.Binding(iface.name(), iface.prefixes().get(0));
    }

    private static void rollback() throws Exception {
        var phone = new Phone();
        phone.rejectAccept = true;
        try {
            phone.server.openPairingWindow();
            throw new AssertionError("accept executor rejection expected");
        } catch (RejectedExecutionException expected) { }
        check(phone.socket.closed && phone.executor.isShutdown() && phone.unregisters == 0
                && phone.server.listener() == null && !phone.server.runtime.pairing.windowActive(), "rollback");
        phone.rejectAccept = false;
        phone.server.start();
        check(phone.registers == 1 && !phone.socket.closed, "restart after rollback");
        phone.server.stop();
    }

    private static final class Phone implements PairingState.Saver, NsdRegistrationState.Port,
            PlayLinkListener.TlsPort {
        final List<PairingState.Computer> saved = new ArrayList<>();
        final PeerAdmission.Interface owner;
        List<PeerAdmission.Interface> interfaces;
        final PlayLinkServer server;
        final PlayLink link;
        final AnswerStore store;
        final LinkLanes lanes;
        long now;
        int next;
        int epochs;
        int registers;
        int unregisters;
        boolean unlocked = true;
        boolean rejectAccept;
        boolean connectHandshake = true;
        byte[] response;
        Runnable beforeReply = () -> { };
        BoundSocket socket;
        final Map<InterfacePollState.Binding, BoundSocket> sockets = new HashMap<>();
        InterfacePollState.Binding collision;
        boolean wildcard;
        InetAddress advertisedAddress;
        ScheduledThreadPoolExecutor executor;
        Callback handshake;
        NsdRegistrationState.Callback registration;

        Phone(PairingState.Computer... computers) throws IOException {
            saved.addAll(Arrays.asList(computers));
            var prefix = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
            owner = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(prefix));
            interfaces = List.of(owner);
            store = new AnswerStore(record -> {}, () -> now, () -> String.format("%012x", ++next));
            lanes = new LinkLanes(() -> String.format("%032x", ++next));
            var host = new AnswerHost(() -> store, lanes);
            server = new PlayLinkServer(saved, this, host, lanes,
                    () -> now / 1000.0, length -> {
                        if (length == PlayPair.SECRET_BYTES) return phoneNonce();
                        if (length == PlayPair.REQUEST_ID_BYTES && saved.isEmpty()) return requestId();
                        var value = new byte[length];
                        value[0] = (byte) ++epochs;
                        return value;
                    }, "OPOS phone", binding -> {
                        if (binding.equals(collision)) throw new BindException("fixture collision");
                        socket = new BoundSocket(wildcard ? InetAddress.getByName("0.0.0.0")
                                : binding.prefix().address());
                        sockets.put(binding, socket);
                        return socket;
                    },
                    () -> { throw new AssertionError("real engine in TLS-less fixture"); }, () -> interfaces,
                    this, hex(vector("commitment").get("cert_fp")), () -> now, () -> unlocked, () -> {
                        executor = new ScheduledThreadPoolExecutor(1) {
                            @Override public void execute(Runnable task) {
                                if (rejectAccept) throw new RejectedExecutionException("fixture");
                            }
                        };
                        return new PlayLinkServer.Executors(executor, executor, executor, executor, executor);
                    }, WINDOW, this);
            link = new PlayLink(host, "boot", "epoch");
            link.attach(server.runtime);
        }

        PlayLinkListenerTest.Socket connect() throws Exception {
            return PlayLinkListenerTest.readySocket(server.listener(), owner);
        }

        byte[] hello(String id) throws Exception {
            send(connect(), "GET", "/v1/hello", "X-Link-Pc: " + id + "\r\n", EMPTY);
            return LinkProto.unhex(LinkProto.loads(body(response), LinkProto.STATUS_BODY_LIMIT).get("epoch"),
                    LinkProto.EPOCH_BYTES);
        }

        void signed(PairingState.Computer computer, byte[] epoch, int count, String method,
                    String target, byte[] data) throws Exception {
            byte[] nonce = new byte[LinkProto.NONCE_BYTES];
            nonce[0] = (byte) count;
            String signature = LinkProto.request_mac(computer.key(), epoch, method, target, "", nonce, data);
            send(connect(), method, target, signedHeaders(computer, nonce, signature), data);
            check(wire(response).startsWith("HTTP/1.1 200"), "signed request accepted " + target);
        }

        private String signedHeaders(PairingState.Computer computer, byte[] nonce, String signature) {
            return "X-Link-Pc: " + computer.id() + "\r\nX-Link-Proto: " + LinkProto.PROTO
                    + "\r\nX-Link-Nonce: " + HexFormat.of().formatHex(nonce) + "\r\nX-Link-Mac: " + signature + "\r\n";
        }

        void enrol(PlayLinkListenerTest.Socket peer, String step, byte[]... fields) {
            send(peer, "POST", "/v1/play/enrol", "Content-Type: application/octet-stream\r\n", frame(step, fields));
        }

        void send(PlayLinkListenerTest.Socket peer, String method, String target, String headers, byte[] data) {
            response = null;
            var request = new ByteArrayOutputStream();
            request.writeBytes(bytes(method + " " + target + " HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                    + headers + "Content-Length: " + data.length + "\r\n\r\n"));
            request.writeBytes(data);
            server.listener().read(peer, request.toByteArray());
        }

        public void begin(PlayLinkListener.SocketPort peer, String[] protocols, Callback callback) {
            handshake = callback;
            if (connectHandshake) callback.complete(true);
        }

        public void write(PlayLinkListener.SocketPort peer, byte[] data, LongSupplier left, Runnable complete) {
            check(left.getAsLong() > 0, "reply within deadline");
            beforeReply.run();
            response = data;
            complete.run();
        }

        public void save(PairingState.Computer value) { saved.add(value); }
        public void forget(String id) { throw new AssertionError("unexpected forget"); }
        public void clear() { throw new AssertionError("unexpected clear"); }
        public void register(NsdRegistrationState.Callback callback) {
            registers++;
            registration = callback;
            advertisedAddress = socket.getInetAddress();
        }
        public void unregister(NsdRegistrationState.Callback callback) {
            unregisters++;
            advertisedAddress = null;
            callback.success();
        }
    }

    private static final class BoundSocket extends ServerSocket {
        private final InetAddress address;
        boolean closed;

        BoundSocket(InetAddress address) throws IOException { this.address = address; }
        @Override public int getLocalPort() { return 8767; }
        @Override public InetAddress getInetAddress() { return address; }
        @Override public Socket accept() { throw new AssertionError("unexpected accept"); }
        @Override public void close() { closed = true; }
    }

    private static byte[] body(byte[] response) {
        int split = wire(response).indexOf("\r\n\r\n");
        check(split >= 0, "HTTP response header terminator");
        return Arrays.copyOfRange(response, split + 4, response.length);
    }

    private static String wire(byte[] data) { return new String(data, StandardCharsets.ISO_8859_1); }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.US_ASCII); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
