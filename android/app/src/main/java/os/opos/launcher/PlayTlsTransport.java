package os.opos.launcher;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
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
    private ByteBuffer plaintext;
    private InputStream input;
    private int recordBytes = HEADER_BYTES;
    private int handshakeBytes;
    private boolean recordReady;
    private boolean finished;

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
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    int read(byte[] bytes, LongSupplier remaining) throws IOException {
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
                }
            }
            int count = Math.min(bytes.length, plaintext.remaining());
            plaintext.get(bytes, 0, count);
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
                return wrap(state);
            case NEED_UNWRAP_AGAIN:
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

    private boolean wrap(SSLEngineResult.HandshakeStatus state) throws IOException {
        outgoing.clear();
        var result = engine.wrap(EMPTY.duplicate(), outgoing);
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
        if (result.getHandshakeStatus() == SSLEngineResult.HandshakeStatus.FINISHED) finished = true;
        if (result.bytesConsumed() == 0 && result.bytesProduced() == 0 && result.getHandshakeStatus() == before) {
            throw new SSLException("TLS engine made no progress");
        }
        return true;
    }

    private boolean readRecord(LongSupplier remaining) throws IOException {
        if (recordReady) return true;
        while (incoming.position() < recordBytes) {
            if (remaining != null) {
                long millis = remaining.getAsLong();
                if (millis <= 0) throw new SocketTimeoutException("TLS read deadline expired");
                socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, millis));
            }
            int length = recordBytes - incoming.position();
            if (!finished) length = Math.min(length, MAX_HANDSHAKE_BYTES - handshakeBytes + 1);
            int count = input.read(incoming.array(), incoming.position(), length);
            if (count < 0) {
                if (incoming.position() == 0) return false;
                throw new EOFException("Truncated TLS record");
            }
            if (count == 0) throw new IOException("TLS socket read made no progress");
            if (!finished) {
                handshakeBytes += count;
                if (handshakeBytes > MAX_HANDSHAKE_BYTES) throw new SSLException("TLS handshake byte limit exceeded");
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

    void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
