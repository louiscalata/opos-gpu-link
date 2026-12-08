package os.opos.launcher;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.CRC32;

/** Derived sidecars for TurnStore. The turn log remains authoritative after an interrupted write. */
final class TurnVectorIndex {
    // Bump when the vector format, text selection, or embedding algorithm changes.
    private static final int VERSION = 1;
    private static final String SUFFIX = ".vec";
    private static final String TEMP_PREFIX = "vector-write-";
    private static final int HASH_BYTES = 32;

    private final Path directory;
    private final StaticEmbedder embedder;
    private final byte[] modelVersion;

    TurnVectorIndex(Path turnDirectory, StaticEmbedder embedder) {
        directory = turnDirectory.resolve("vectors");
        this.embedder = embedder;
        modelVersion = embedder == null ? null : embedder.modelVersion();
    }

    boolean available() {
        return embedder != null;
    }

    float[] query(String question) {
        return embedder == null ? null : embedder.embed(question);
    }

    float[] vector(TurnStore.Turn turn) {
        if (embedder == null) return null;
        StringBuilder input = new StringBuilder(turn.question);
        for (TurnStore.Lane lane : turn.lanes.values()) {
            if (!lane.text.isEmpty()) input.append('\n').append(lane.text);
        }
        String text = input.toString();
        byte[] inputHash = hash(text);
        Path path = directory.resolve(fileName(turn.id));
        float[] cached = read(path, inputHash);
        if (cached != null) return cached;
        float[] fresh = embedder.embed(text);
        try {
            write(path, inputHash, fresh);
        } catch (IOException ignored) {
            // The current search can still use the derived vector and the next open can rebuild it.
        }
        return fresh;
    }

    void remove(String id) {
        try {
            Files.deleteIfExists(directory.resolve(fileName(id)));
        } catch (IOException ignored) {
            // Startup and Clear History also sweep sidecars without a corresponding turn.
        }
    }

    void retain(Iterable<TurnStore.Turn> turns) throws IOException {
        if (!Files.exists(directory)) return;
        Set<String> retained = new HashSet<>();
        for (TurnStore.Turn turn : turns) retained.add(fileName(turn.id));
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
            for (Path path : files) {
                String name = path.getFileName().toString();
                if (name.startsWith(TEMP_PREFIX) || name.endsWith(SUFFIX) && !retained.contains(name)) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private static String fileName(String id) {
        return TurnStore.recordName(id) + SUFFIX;
    }

    private float[] read(Path path, byte[] inputHash) {
        int dimensions = embedder.dimensions();
        byte[] data = new byte[2 * Integer.BYTES + 2 * HASH_BYTES + dimensions * Float.BYTES];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
            in.readFully(data);
            if (in.read() != -1) return null;
        } catch (IOException ignored) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        if (buffer.getInt() != VERSION || !readHash(buffer, modelVersion) || !readHash(buffer, inputHash)
                || buffer.getInt(data.length - Integer.BYTES) != checksum(data)) return null;
        float[] vector = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            vector[i] = buffer.getFloat();
            if (!Float.isFinite(vector[i])) return null;
        }
        return vector;
    }

    private void write(Path path, byte[] inputHash, float[] vector) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(2 * Integer.BYTES + 2 * HASH_BYTES + vector.length * Float.BYTES);
        buffer.putInt(VERSION).put(modelVersion).put(inputHash);
        for (float value : vector) buffer.putFloat(value);
        buffer.putInt(checksum(buffer.array()));
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, TEMP_PREFIX, ".tmp");
        try {
            Files.write(temp, buffer.array());
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] hash(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean readHash(ByteBuffer buffer, byte[] expected) {
        byte[] hash = new byte[HASH_BYTES];
        buffer.get(hash);
        return Arrays.equals(hash, expected);
    }

    private static int checksum(byte[] data) {
        CRC32 checksum = new CRC32();
        checksum.update(data, 0, data.length - Integer.BYTES);
        return (int) checksum.getValue();
    }
}
