package os.opos.launcher;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;

final class PlayTlsTransport {
    // RFC 8446 sections 5.1 and 5.2: header, maximum plaintext, maximum expansion.
    static final int HEADER_BYTES = 5;
    static final int MAX_RECORD_BYTES = HEADER_BYTES + 16384 + 256;
    // Chosen default: one maximum record each for ClientHello, compatibility CCS, and Finished.
    static final int MAX_HANDSHAKE_BYTES = 3 * MAX_RECORD_BYTES;

    private static final ByteBuffer EMPTY = ByteBuffer.allocate(0).asReadOnlyBuffer();
    private final Socket socket;
    private final SSLEngine engine;
    private ByteBuffer incoming;
    private ByteBuffer outgoing;
    private final Object outputLock = new Object();
    // Let a queued response completion run before the reader retries an idle socket.
    private final ReentrantLock deliveryLock = new ReentrantLock(true);
    private ByteBuffer plaintext;
    private InputStream input;
    private int recordBytes = HEADER_BYTES;
    private int preRequestBytes;
    private boolean applicationData;
    private boolean recordReady;
    private boolean finished;
    private volatile boolean bufferedInput;

    PlayTlsTransport(Socket socket, SSLEngine engine) {
        this.socket = socket;
        this.engine = engine;
    }

    void handshake() throws IOException {
        try {
            engine.setUseClientMode(false);
            engine.setNeedClientAuth(false);
            engine.setWantClientAuth(false);
            PlayTlsPolicy.requireTls13(engine);
            input = socket.getInputStream();
            incoming = ByteBuffer.allocate(MAX_RECORD_BYTES);
            outgoing = ByteBuffer.allocate(engine.getSession().getPacketBufferSize());
            plaintext = ByteBuffer.allocate(engine.getSession().getApplicationBufferSize());
            engine.beginHandshake();
            while (!finished) {
                if (!step(null)) throw new EOFException("TLS handshake ended early");
                if (plaintext.position() != 0) throw new SSLException("Unexpected plaintext during TLS handshake");
            }
            plaintext.flip();
            updateBufferedInput();
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    int read(byte[] bytes, LongSupplier remaining) throws IOException {
        return read(bytes, remaining, count -> { });
    }

    int read(byte[] bytes, LongSupplier remaining, IntConsumer deliver) throws IOException {
        if (bytes.length == 0) return 0;
        try {
            if (!finished) throw new SSLException("TLS handshake incomplete");
            while (!plaintext.hasRemaining()) {
                plaintext.clear();
                try {
                    if (!step(remaining)) {
                        close();
                        return -1;
                    }
                } finally {
                    plaintext.flip();
                    updateBufferedInput();
                }
            }
            applicationData = true;
            int count = Math.min(bytes.length, plaintext.remaining());
            deliveryLock.lock();
            try {
                if (socket.isClosed()) return -1;
                plaintext.get(bytes, 0, count);
                updateBufferedInput();
                deliver.accept(count);
            } finally {
                deliveryLock.unlock();
            }
            return count;
        } catch (SocketTimeoutException timeout) {
            throw timeout;
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private boolean step(LongSupplier remaining) throws IOException {
        var state = engine.getHandshakeStatus();
        switch (state) {
            case NEED_TASK:
                Runnable task = engine.getDelegatedTask();
                if (task == null) throw new SSLException("Missing TLS task");
                do {
                    task.run();
                    task = engine.getDelegatedTask();
                } while (task != null);
                return true;
            case NEED_WRAP:
                synchronized (outputLock) {
                    var current = engine.getHandshakeStatus();
                    return current != SSLEngineResult.HandshakeStatus.NEED_WRAP || wrap(EMPTY.duplicate(), current);
                }
            case NEED_UNWRAP_AGAIN:
                bufferedInput = true;
                return unwrap(EMPTY.duplicate(), state);
            case NEED_UNWRAP:
            case NOT_HANDSHAKING:
                if (state == SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING && !finished) {
                    throw new SSLException("TLS handshake ended without FINISHED");
                }
                if (!readRecord(remaining)) return false;
                boolean open = unwrap(incoming, state);
                if (!incoming.hasRemaining()) {
                    incoming.clear();
                    recordBytes = HEADER_BYTES;
                    recordReady = false;
                }
                return open;
            default:
                throw new SSLException("Unexpected TLS handshake state: " + state);
        }
    }

    void write(byte[] bytes, LongSupplier remaining, ScheduledExecutorService timers, Runnable complete)
            throws IOException {
        try {
            long millis = writeRemaining(remaining);
            // SO_TIMEOUT only limits reads. Closing the socket interrupts a blocked write.
            var pending = new AtomicBoolean(true);
            var timeout = timers.schedule(() -> {
                if (pending.getAndSet(false)) close();
            }, millis, TimeUnit.MILLISECONDS);
            try {
                synchronized (outputLock) {
                    if (!finished || socket.isClosed()) throw new SSLException("TLS connection unavailable");
                    ByteBuffer source = ByteBuffer.wrap(bytes);
                    while (source.hasRemaining()) {
                        writeRemaining(remaining);
                        var state = engine.getHandshakeStatus();
                        if (!wrap(source, state)) throw new EOFException("TLS output closed");
                    }
                    deliveryLock.lock();
                    try {
                        writeRemaining(remaining);
                        if (!pending.getAndSet(false) || socket.isClosed()) {
                            throw new SocketTimeoutException("TLS write deadline expired");
                        }
                        complete.run();
                    } finally {
                        deliveryLock.unlock();
                    }
                }
            } finally {
                pending.set(false);
                timeout.cancel(false);
            }
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private static long writeRemaining(LongSupplier remaining) throws SocketTimeoutException {
        long millis = remaining.getAsLong();
        if (millis <= 0) throw new SocketTimeoutException("TLS write deadline expired");
        return millis;
    }

    private boolean wrap(ByteBuffer source, SSLEngineResult.HandshakeStatus state) throws IOException {
        outgoing.clear();
        var result = engine.wrap(source, outgoing);
        if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW
                && engine.getSession().getPacketBufferSize() > outgoing.capacity()) {
            outgoing = ByteBuffer.allocate(engine.getSession().getPacketBufferSize());
            return true;
        }
        if (!check(result, state)) return false;
        if (outgoing.position() != 0) socket.getOutputStream().write(outgoing.array(), 0, outgoing.position());
        return true;
    }

    private boolean unwrap(ByteBuffer source, SSLEngineResult.HandshakeStatus state) throws IOException {
        var result = engine.unwrap(source, plaintext);
        if (result.getStatus() == SSLEngineResult.Status.BUFFER_OVERFLOW
                && engine.getSession().getApplicationBufferSize() > plaintext.remaining()) {
            var larger = ByteBuffer.allocate(plaintext.position() + engine.getSession().getApplicationBufferSize());
            plaintext.flip();
            larger.put(plaintext);
            plaintext = larger;
            return true;
        }
        return check(result, state);
    }

    private boolean check(SSLEngineResult result, SSLEngineResult.HandshakeStatus before) throws SSLException {
        if (result.getStatus() == SSLEngineResult.Status.CLOSED) return false;
        if (result.getStatus() != SSLEngineResult.Status.OK) {
            throw new SSLException("Unexpected TLS record status: " + result.getStatus());
        }
        if (!finished && result.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.FINISHED) finished = true;
        if (result.bytesConsumed() == 0 && result.bytesProduced() == 0 && result.getHandshakeStatus() == before) {
            throw new SSLException("TLS engine made no progress");
        }
        return true;
    }

    private boolean readRecord(LongSupplier remaining) throws IOException {
        if (recordReady) return true;
        while (incoming.position() < recordBytes) {
            // Before the first delivery there is no response, and partial records are already pending.
            boolean firstRead = applicationData && incoming.position() == 0;
            long millis = remaining == null ? Long.MAX_VALUE : remaining.getAsLong();
            if (millis <= 0) throw new SocketTimeoutException("TLS read deadline expired");
            // An idle read must yield to completion even if the peer is waiting for the response.
            if (firstRead) socket.setSoTimeout(1);
            else if (remaining != null) socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, millis));
            int length = recordBytes - incoming.position();
            if (!applicationData) length = Math.min(length, MAX_HANDSHAKE_BYTES - preRequestBytes + 1);
            int count;
            if (firstRead) {
                deliveryLock.lock();
                try {
                    if (socket.isClosed()) return false;
                    count = readAndPublish(length);
                } finally {
                    deliveryLock.unlock();
                }
            } else {
                count = readAndPublish(length);
            }
            if (count < 0) {
                if (incoming.position() == 0) return false;
                throw new EOFException("Truncated TLS record");
            }
            if (count == 0) throw new IOException("TLS socket read made no progress");
            if (!applicationData) {
                preRequestBytes += count;
                if (preRequestBytes > MAX_HANDSHAKE_BYTES) throw new SSLException("TLS pre-request byte limit exceeded");
            }
            incoming.position(incoming.position() + count);
            if (incoming.position() == HEADER_BYTES) {
                recordBytes = HEADER_BYTES + ((incoming.get(3) & 0xff) << 8) + (incoming.get(4) & 0xff);
                if (recordBytes > MAX_RECORD_BYTES) throw new SSLException("Oversized TLS record");
            }
        }
        incoming.flip();
        recordReady = true;
        return true;
    }

    private int readAndPublish(int length) throws IOException {
        int count = input.read(incoming.array(), incoming.position(), length);
        // Keep input pending across unwrap until the reader publishes the resulting plaintext state.
        if (count > 0) bufferedInput = true;
        return count;
    }

    private void updateBufferedInput() {
        bufferedInput = plaintext.hasRemaining() || recordReady || incoming.position() != 0
                || engine.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_UNWRAP_AGAIN;
    }

    boolean hasBufferedInput() { return bufferedInput; }

    void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
