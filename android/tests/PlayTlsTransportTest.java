package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManagerFactory;

import static javax.net.ssl.SSLEngineResult.HandshakeStatus.*;
import static javax.net.ssl.SSLEngineResult.Status.*;

public final class PlayTlsTransportTest {
    private static final int MAX_PAYLOAD = PlayTlsTransport.MAX_RECORD_BYTES - PlayTlsTransport.HEADER_BYTES;

    public static void main(String[] args) throws Exception {
        check(PlayTlsTransport.MAX_HANDSHAKE_BYTES == 49_935, "chosen byte cap");
        exactCapPasses();
        capPlusOneCloses();
        postHandshakeCap();
        fragmentedReadResumes();
        invalidRecordsClose();
        realHandshake();
        System.out.println("PlayTlsTransportTest: OK");
    }

    private static void exactCapPasses() throws Exception {
        byte[] max = record(new byte[MAX_PAYLOAD]);
        byte[] greeting = join(max, max, max);
        byte[] payload = new byte[MAX_PAYLOAD];
        Arrays.fill(payload, (byte) 42);
        var exact = new MemorySocket(greeting, 1);
        new PlayTlsTransport(exact, new Engine(3)).handshake();
        check(exact.bytesRead == PlayTlsTransport.MAX_HANDSHAKE_BYTES, "exact-cap handshake passes");
        exact.close();

        greeting = join(max, max);
        var socket = new MemorySocket(join(greeting, record(payload), record(new byte[1])), 1);
        var engine = new Engine(2);
        var transport = new PlayTlsTransport(socket, engine);
        transport.handshake();
        check(socket.bytesRead == greeting.length, "handshake stops at FINISHED");
        check(!engine.client && !engine.needAuth && !engine.wantAuth
                && Arrays.equals(engine.protocols, PlayTlsPolicy.PROTOCOLS), "TLS 1.3 server policy");

        byte[] first = new byte[3];
        check(transport.read(first, () -> 1) == first.length && first[0] == 42, "plaintext returned");
        check(socket.bytesRead == greeting.length + max.length, "only one record read");
        byte[] rest = new byte[MAX_PAYLOAD];
        int count = transport.read(rest, () -> 1);
        check(count == MAX_PAYLOAD - first.length && rest[count - 1] == 42, "record remainder returned");
        check(socket.bytesRead == greeting.length + max.length, "buffered plaintext needs no raw read");
        check(transport.read(first, () -> 1) == 1 && first[0] == 0, "next record returned");
        check(transport.read(first, () -> 1) == -1 && socket.isClosed(), "EOF closes transport");
    }

    private static void capPlusOneCloses() throws Exception {
        byte[] max = record(new byte[MAX_PAYLOAD]);
        var socket = new MemorySocket(join(max, max, max, max), MAX_PAYLOAD);
        var engine = new Engine(4);
        var transport = new PlayTlsTransport(socket, engine);
        expectClosed(socket, transport::handshake);
        check(socket.bytesRead == 49_936 && engine.records == 3, "only one byte beyond cap read");
    }

    private static void postHandshakeCap() throws Exception {
        byte[] max = record(new byte[MAX_PAYLOAD]);
        byte[] greeting = record(new byte[0]);
        byte[] exactRequest = record(new byte[MAX_PAYLOAD - greeting.length]);
        var exact = new MemorySocket(join(greeting, max, max, exactRequest), 2);
        var atLimit = new PlayTlsTransport(exact, new PostHandshakeEngine());
        atLimit.handshake();
        byte[] plaintext = new byte[MAX_PAYLOAD];
        check(atLimit.read(plaintext, () -> 1) == exactRequest.length - PlayTlsTransport.HEADER_BYTES,
                "first plaintext at the exact cap passes");
        check(exact.bytesRead == PlayTlsTransport.MAX_HANDSHAKE_BYTES, "post-handshake bytes counted");
        exact.close();

        var excessive = new MemorySocket(join(greeting, max, max, max), 2);
        var overLimit = new PlayTlsTransport(excessive, new PostHandshakeEngine());
        overLimit.handshake();
        expectClosed(excessive, () -> overLimit.read(plaintext, () -> 1));
        check(excessive.bytesRead == PlayTlsTransport.MAX_HANDSHAKE_BYTES + 1,
                "fragmented post-handshake traffic hits the cap before any request");
    }

    private static final class PostHandshakeEngine extends Engine {
        PostHandshakeEngine() { super(1); }

        @Override public SSLEngineResult unwrap(ByteBuffer source, ByteBuffer[] targets, int offset, int length)
                throws SSLException {
            if (getHandshakeStatus() != NOT_HANDSHAKING || source.remaining() != PlayTlsTransport.MAX_RECORD_BYTES) {
                return super.unwrap(source, targets, offset, length);
            }
            int count = source.remaining();
            source.position(source.limit());
            return new SSLEngineResult(OK, NOT_HANDSHAKING, count, 0);
        }
    }

    private static void fragmentedReadResumes() throws Exception {
        byte[] handshake = record(new byte[0]);
        var socket = new MemorySocket(join(handshake, record(new byte[]{11, 12, 13})), 2);
        var transport = new PlayTlsTransport(socket, new Engine(1));
        transport.handshake();
        socket.timeoutAfter = handshake.length + 2;
        byte[] result = new byte[3];
        try {
            transport.read(result, () -> 1);
            throw new AssertionError("expected timeout in partial header");
        } catch (SocketTimeoutException expected) {
            check(!socket.isClosed(), "timeout keeps partial header");
        }
        check(transport.read(result, () -> 1) == 3 && Arrays.equals(result, new byte[]{11, 12, 13}),
                "fragmented record resumes across timeout");
    }

    private static void invalidRecordsClose() throws Exception {
        byte[] garbage = record(new byte[0]);
        garbage[0] = 0;
        var invalid = new MemorySocket(garbage, 2);
        expectClosed(invalid, new PlayTlsTransport(invalid, new Engine(1))::handshake);

        byte[] handshake = record(new byte[0]);
        var oversized = new MemorySocket(join(handshake, record(new byte[MAX_PAYLOAD + 1])), 2);
        var transport = new PlayTlsTransport(oversized, new Engine(1));
        transport.handshake();
        expectClosed(oversized, () -> transport.read(new byte[1], () -> 1));
        check(oversized.bytesRead == handshake.length + PlayTlsTransport.HEADER_BYTES,
                "oversized record rejected before reading its payload");
    }

    private static void realHandshake() throws Exception {
        var storeFile = Files.createTempDirectory(Path.of(".build-tmp"), "play-tls-test").resolve("identity.p12");
        String password = "test-identity";
        try {
            PlayTlsPolicy.generate(end -> {
                long days = ChronoUnit.DAYS.between(PlayTlsPolicy.NOT_BEFORE.toInstant(), end.toInstant());
                var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                        "-genkeypair", "-alias", "transport", "-keyalg", "EC", "-groupname", "secp256r1",
                        "-sigalg", "SHA256withECDSA", "-dname", "CN=transport-test",
                        "-J-Duser.timezone=UTC", "-startdate", "1970/01/01 00:00:00", "-validity", Long.toString(days),
                        "-storetype", "PKCS12", "-keystore", storeFile.toString(), "-storepass", password)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                check(process.waitFor() == 0, "could not generate temporary test certificate");
            });

            var identity = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(storeFile)) {
                identity.load(input, password.toCharArray());
            }
            var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(identity, password.toCharArray());
            var serverContext = SSLContext.getInstance("TLSv1.3");
            serverContext.init(keys.getKeyManagers(), null, null);

            var trusted = KeyStore.getInstance(KeyStore.getDefaultType());
            trusted.load(null);
            trusted.setCertificateEntry("transport", identity.getCertificate("transport"));
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(trusted);
            var clientContext = SSLContext.getInstance("TLSv1.3");
            clientContext.init(null, trust.getTrustManagers(), null);
            var client = clientContext.createSSLEngine();
            client.setUseClientMode(true);
            PlayTlsPolicy.requireTls13(client);
            client.beginHandshake();

            byte[] request = {1, 2, 3};
            try (var socket = new EngineSocket(client, request)) {
                var server = serverContext.createSSLEngine();
                var handshakes = java.util.concurrent.Executors.newSingleThreadExecutor();
                var timers = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
                try (var adapter = new PlayLinkTlsAdapter(() -> server, handshakes)) {
                    var port = adapter.port(socket, timers);
                    adapter.begin(port, PlayTlsPolicy.PROTOCOLS, success -> {});
                    check(port.handshake.await(PlayLinkListener.HANDSHAKE_MS,
                            java.util.concurrent.TimeUnit.MILLISECONDS) && port.handshakeOk,
                            "adapter completed the in-memory TLS handshake");
                    byte[] received = new byte[request.length];
                    check(port.transport.read(received, () -> 1) == request.length && Arrays.equals(received, request),
                            "real client plaintext reached the server transport");
                    byte[] response = new byte[client.getSession().getApplicationBufferSize() * 2];
                    Arrays.fill(response, (byte) 42);
                    boolean[] complete = {false};
                    adapter.write(port, response, () -> PlayLinkListener.WRITE_MS, () -> complete[0] = true);
                    check(complete[0] && Arrays.equals(socket.receive(), response), "client decrypted the full response");
                    complete[0] = false;
                    try {
                        adapter.write(port, response, () -> 0, () -> complete[0] = true);
                        throw new AssertionError("expected write timeout");
                    } catch (SocketTimeoutException expected) {
                        check(socket.isClosed() && !complete[0], "expired response closes without completing");
                    }
                } finally {
                    timers.shutdownNow();
                }
                check(server.getSession().getProtocol().equals("TLSv1.3"), "negotiated TLSv1.3");
            }
        } finally {
            Files.deleteIfExists(storeFile);
            Files.delete(storeFile.getParent());
        }
    }

    private static final class EngineSocket extends Socket {
        private final SSLEngine client;
        private final ByteBuffer request;
        private final ByteBuffer clientPlaintext;
        private final ByteArrayOutputStream fromServer = new ByteArrayOutputStream();
        private ByteBuffer pendingServer = ByteBuffer.allocate(0);
        private final ByteBuffer toServer;
        private final InputStream input = new InputStream() {
            @Override public int read() { throw new AssertionError("expected bulk read"); }

            @Override public int read(byte[] into, int offset, int size) throws SSLException {
                while (!toServer.hasRemaining()) {
                    switch (client.getHandshakeStatus()) {
                        case NEED_TASK:
                            var task = client.getDelegatedTask();
                            check(task != null, "client task available");
                            task.run();
                            break;
                        case NEED_WRAP:
                            send(ByteBuffer.allocate(0));
                            break;
                        case NEED_UNWRAP:
                            if (!pendingServer.hasRemaining()) {
                                pendingServer = ByteBuffer.wrap(fromServer.toByteArray());
                                fromServer.reset();
                            }
                            check(pendingServer.hasRemaining(), "client needs server handshake data");
                            var result = client.unwrap(pendingServer, clientPlaintext);
                            check(result.getStatus() == OK && result.bytesConsumed() > 0,
                                    "client consumed server handshake data");
                            break;
                        case NOT_HANDSHAKING:
                            if (!request.hasRemaining()) return -1;
                            send(request);
                            break;
                        default:
                            throw new AssertionError(client.getHandshakeStatus());
                    }
                }
                int count = Math.min(size, toServer.remaining());
                toServer.get(into, offset, count);
                return count;
            }

            private void send(ByteBuffer data) throws SSLException {
                toServer.clear();
                var result = client.wrap(data, toServer);
                check(result.getStatus() == OK && result.bytesProduced() > 0, "client produced TLS record");
                toServer.flip();
            }
        };

        EngineSocket(SSLEngine client, byte[] request) {
            this.client = client;
            this.request = ByteBuffer.wrap(request);
            clientPlaintext = ByteBuffer.allocate(client.getSession().getApplicationBufferSize());
            toServer = ByteBuffer.allocate(client.getSession().getPacketBufferSize());
            toServer.flip();
        }

        byte[] receive() throws SSLException {
            var response = new ByteArrayOutputStream();
            var records = ByteBuffer.wrap(fromServer.toByteArray());
            while (records.hasRemaining()) {
                var result = client.unwrap(records, clientPlaintext);
                check(result.getStatus() == OK && result.bytesConsumed() > 0, "client consumed response record");
                response.write(clientPlaintext.array(), 0, clientPlaintext.position());
                clientPlaintext.clear();
            }
            return response.toByteArray();
        }

        @Override public InputStream getInputStream() { return input; }
        @Override public OutputStream getOutputStream() { return fromServer; }
        @Override public void setSoTimeout(int millis) { }
    }

    interface IoAction { void run() throws Exception; }

    private static void expectClosed(Socket socket, IoAction action) throws Exception {
        try {
            action.run();
            throw new AssertionError("expected TLS failure");
        } catch (SSLException expected) {
            check(socket.isClosed(), "TLS failure closes socket");
        }
    }

    static byte[] record(byte[] payload) {
        return ByteBuffer.allocate(PlayTlsTransport.HEADER_BYTES + payload.length)
                .put((byte) 23).putShort((short) 0x0303).putShort((short) payload.length).put(payload).array();
    }

    static byte[] join(byte[]... chunks) {
        var bytes = new ByteArrayOutputStream();
        for (byte[] chunk : chunks) bytes.writeBytes(chunk);
        return bytes.toByteArray();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class MemorySocket extends Socket {
        final ByteArrayInputStream source;
        final int chunk;
        int bytesRead;
        int timeoutAfter = -1;
        final InputStream input = new InputStream() {
            @Override public int read() { throw new AssertionError("expected bulk read"); }
            @Override public int read(byte[] into, int offset, int size) throws SocketTimeoutException {
                check(!isClosed(), "raw read after close");
                if (bytesRead == timeoutAfter) {
                    timeoutAfter = -1;
                    throw new SocketTimeoutException();
                }
                int count = source.read(into, offset, Math.min(size, chunk));
                if (count > 0) bytesRead += count;
                return count;
            }
        };

        MemorySocket(byte[] bytes, int chunk) {
            source = new ByteArrayInputStream(bytes);
            this.chunk = chunk;
        }

        @Override public InputStream getInputStream() { return input; }
        @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
        @Override public void setSoTimeout(int millis) { }
    }

    static class Engine extends SSLEngine {
        final int untilFinished;
        int records;
        int handshakes;
        String[] protocols;
        boolean client = true;
        boolean needAuth = true;
        boolean wantAuth = true;
        Runnable onHandshake = () -> { };
        private SSLEngineResult.HandshakeStatus state = NOT_HANDSHAKING;

        Engine(int untilFinished) { this.untilFinished = untilFinished; }

        @Override public void beginHandshake() {
            handshakes++;
            state = NEED_UNWRAP;
        }

        @Override public SSLEngineResult unwrap(ByteBuffer source, ByteBuffer[] targets, int offset, int length)
                throws SSLException {
            int size = source.remaining();
            if (source.get(source.position()) != 23) throw new SSLException("invalid record");
            if (state == NEED_UNWRAP) {
                source.position(source.limit());
                if (++records == untilFinished) {
                    state = NOT_HANDSHAKING;
                    onHandshake.run();
                    return new SSLEngineResult(OK, FINISHED, size, 0);
                }
                return new SSLEngineResult(OK, state, size, 0);
            }
            int payload = size - PlayTlsTransport.HEADER_BYTES;
            if (targets[offset].remaining() < payload) return new SSLEngineResult(BUFFER_OVERFLOW, state, 0, 0);
            source.position(source.position() + PlayTlsTransport.HEADER_BYTES);
            targets[offset].put(source);
            return new SSLEngineResult(OK, state, size, payload);
        }

        @Override public SSLSession getSession() {
            try { return SSLContext.getDefault().createSSLEngine().getSession(); }
            catch (Exception failure) { throw new AssertionError(failure); }
        }
        @Override public SSLEngineResult.HandshakeStatus getHandshakeStatus() { return state; }
        @Override public void setUseClientMode(boolean mode) { client = mode; }
        @Override public boolean getUseClientMode() { return client; }
        @Override public void setNeedClientAuth(boolean need) { needAuth = need; }
        @Override public boolean getNeedClientAuth() { return needAuth; }
        @Override public void setWantClientAuth(boolean want) { wantAuth = want; }
        @Override public boolean getWantClientAuth() { return wantAuth; }
        @Override public String[] getEnabledProtocols() { return protocols; }
        @Override public void setEnabledProtocols(String[] enabled) { protocols = enabled; }
        @Override public String[] getSupportedProtocols() { return PlayTlsPolicy.PROTOCOLS.clone(); }
        @Override public String[] getEnabledCipherSuites() { throw new UnsupportedOperationException(); }
        @Override public String[] getSupportedCipherSuites() { throw new UnsupportedOperationException(); }
        @Override public void setEnabledCipherSuites(String[] suites) { throw new UnsupportedOperationException(); }
        @Override public boolean getEnableSessionCreation() { throw new UnsupportedOperationException(); }
        @Override public void setEnableSessionCreation(boolean enabled) { throw new UnsupportedOperationException(); }
        @Override public Runnable getDelegatedTask() { return null; }
        @Override public void closeInbound() { throw new UnsupportedOperationException(); }
        @Override public void closeOutbound() { throw new UnsupportedOperationException(); }
        @Override public boolean isInboundDone() { return false; }
        @Override public boolean isOutboundDone() { return false; }
        @Override public SSLEngineResult wrap(ByteBuffer[] sources, int offset, int length, ByteBuffer dest) {
            throw new UnsupportedOperationException();
        }
    }
}
