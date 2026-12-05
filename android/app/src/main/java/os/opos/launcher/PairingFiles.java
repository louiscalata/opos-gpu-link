// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.CharBuffer;
import java.text.Normalizer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** An encrypted, versioned list of paired computers under noBackupFilesDir. */
final class PairingFiles implements PairingState.Saver {
    /** Maximum record count accepted by this file format, not a pairing policy. */
    static final int FORMAT_LIMIT = 16;
    /** Protocol label cap from the Play pairing design. */
    static final int MAX_LABEL_BYTES = 64;
    static final String NAME = "paired-computers.bin";
    private static final byte[] MAGIC = "GLP1".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1;
    private static final int MAX_PLAIN = 8 + FORMAT_LIMIT * (2 + MAX_LABEL_BYTES + 1 + PairingState.SECRET_BYTES);
    private static final int MAX_FILE = MAGIC.length + GcmAead.IV_BYTES + MAX_PLAIN + 16;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path dir;
    private final AnswerFiles.Aead aead;
    private final AnswerFiles.DirSync sync;
    private boolean newKey;
    /** Fault injection for host tests. */
    interface Faults { void at(String step) throws IOException; }
    Faults faults = step -> { };

    enum Status { NONE, SAVED, DAMAGED }
    static final class Result {
        final Status status;
        final List<PairingState.Computer> computers;
        Result(Status status, List<PairingState.Computer> computers) {
            this.status = status;
            this.computers = Collections.unmodifiableList(computers);
        }
    }

    PairingFiles(Path dir, AnswerFiles.Aead aead, AnswerFiles.DirSync sync) {
        this(dir, aead, sync, false);
    }

    PairingFiles(Path dir, AnswerFiles.Aead aead, AnswerFiles.DirSync sync, boolean newKey) {
        this.dir = dir;
        this.aead = aead;
        this.sync = sync;
        this.newKey = newKey;
    }

    synchronized Result load() throws IOException {
        Files.createDirectories(dir);
        sweep();
        if (newKey) {
            clear();
            newKey = false;
            return new Result(Status.NONE, Collections.emptyList());
        }
        byte[] body;
        try (InputStream in = Files.newInputStream(dir.resolve(NAME))) {
            body = readBounded(in);
        } catch (NoSuchFileException absent) {
            return new Result(Status.NONE, Collections.emptyList());
        }
        if (body.length > MAX_FILE || body.length < MAGIC.length
                || !Arrays.equals(MAGIC, Arrays.copyOf(body, MAGIC.length))) {
            Arrays.fill(body, (byte) 0);
            return damaged();
        }
        byte[] sealed = Arrays.copyOfRange(body, MAGIC.length, body.length);
        byte[] plain = null;
        try {
            plain = aead.open(aad(), sealed);
            List<PairingState.Computer> records = decode(plain);
            return records == null ? damaged() : new Result(Status.SAVED, records);
        } catch (AnswerFiles.AuthException bad) {
            return damaged();
        } catch (RuntimeException bad) {
            throw new IOException("pairing key", bad);
        } finally {
            Arrays.fill(body, (byte) 0);
            Arrays.fill(sealed, (byte) 0);
            if (plain != null) Arrays.fill(plain, (byte) 0);
        }
    }

    @Override public synchronized void save(PairingState.Computer computer) throws IOException {
        Result current = load();
        if (current.status == Status.DAMAGED) throw new IOException("pairing record damaged");
        List<PairingState.Computer> records = new ArrayList<>(current.computers);
        for (PairingState.Computer record : records) {
            if (record.id().equals(computer.id())) throw new IOException("duplicate computer id");
        }
        records.add(computer);
        write(records, current.computers, true);
    }

    @Override public synchronized void forget(String id) throws IOException {
        Result current = load();
        if (current.status == Status.DAMAGED) throw new IOException("pairing record damaged");
        List<PairingState.Computer> records = new ArrayList<>(current.computers);
        if (!records.removeIf(c -> c.id().equals(id))) {
            if (current.status == Status.NONE) sync.sync(dir);
            return;
        }
        if (records.isEmpty()) clear();
        else write(records, current.computers, true);
    }

    @Override public synchronized void clear() throws IOException {
        Files.createDirectories(dir);
        sweep();
        Files.deleteIfExists(dir.resolve(NAME));
        sync.sync(dir);
    }

    private void write(List<PairingState.Computer> records, List<PairingState.Computer> previous,
                       boolean rollback) throws IOException {
        byte[] plain = encode(records);
        byte[] sealed;
        try {
            sealed = aead.seal(aad(), plain);
        } catch (RuntimeException e) {
            throw new IOException("pairing seal", e);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        byte[] body = Arrays.copyOf(MAGIC, MAGIC.length + sealed.length);
        System.arraycopy(sealed, 0, body, MAGIC.length, sealed.length);
        Arrays.fill(sealed, (byte) 0);
        Files.createDirectories(dir);
        byte[] random = new byte[8];
        RANDOM.nextBytes(random);
        StringBuilder suffix = new StringBuilder();
        for (byte value : random) suffix.append(String.format("%02x", value & 255));
        Path temp = dir.resolve("." + NAME + "." + suffix + ".tmp");
        boolean moved = false;
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                faults.at("write");
                out.write(body);
                faults.at("sync");
                out.getFD().sync();
            }
            faults.at("move");
            Files.move(temp, dir.resolve(NAME), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            moved = true;
            sync.sync(dir);
        } catch (IOException failure) {
            if (moved && rollback) {
                try {
                    if (previous.isEmpty()) clear();
                    else write(previous, Collections.emptyList(), false);
                } catch (IOException undo) { failure.addSuppressed(undo); }
            }
            throw failure;
        } finally {
            Arrays.fill(body, (byte) 0);
            try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
        }
    }

    private static byte[] encode(List<PairingState.Computer> records) throws IOException {
        if (records.size() > FORMAT_LIMIT) throw new IOException("format limit");
        byte[][] labels = new byte[records.size()][];
        int size = 8;
        try {
            for (int i = 0; i < records.size(); i++) {
                String name = records.get(i).label;
                if (!validLabel(name)) throw new IOException("label");
                try {
                    ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                            .onMalformedInput(CodingErrorAction.REPORT).encode(CharBuffer.wrap(name));
                    labels[i] = new byte[encoded.remaining()];
                    encoded.get(labels[i]);
                } catch (CharacterCodingException e) { throw new IOException("label", e); }
                if (labels[i].length > MAX_LABEL_BYTES) throw new IOException("label");
                size += 2 + labels[i].length + 1 + PairingState.SECRET_BYTES;
            }
            if (size > MAX_PLAIN) throw new IOException("format limit");
            ByteBuffer out = ByteBuffer.allocate(size);
            try {
                out.putInt(VERSION).putInt(records.size());
                for (int i = 0; i < records.size(); i++) {
                    byte[] key = records.get(i).key();
                    try {
                        out.putShort((short) labels[i].length).put(labels[i]);
                        out.put((byte) key.length).put(key);
                    } finally { Arrays.fill(key, (byte) 0); }
                }
                return out.array();
            } catch (RuntimeException bad) {
                Arrays.fill(out.array(), (byte) 0);
                throw bad;
            }
        } finally {
            for (byte[] label : labels) if (label != null) Arrays.fill(label, (byte) 0);
        }
    }

    private static List<PairingState.Computer> decode(byte[] plain) {
        List<byte[]> keys = new ArrayList<>();
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain));
            if (in.readInt() != VERSION) return null;
            int count = in.readInt();
            if (count < 1 || count > FORMAT_LIMIT) return null;
            List<String> names = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < count; i++) {
                int length = in.readUnsignedShort();
                if (length == 0 || length > MAX_LABEL_BYTES) return null;
                byte[] label = new byte[length];
                String name;
                try {
                    in.readFully(label);
                    name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(label)).toString();
                } finally { Arrays.fill(label, (byte) 0); }
                if (!validLabel(name)) return null;
                if (in.readUnsignedByte() != PairingState.SECRET_BYTES) return null;
                byte[] key = new byte[PairingState.SECRET_BYTES];
                keys.add(key);
                in.readFully(key);
                if (!ids.add(keyId(key))) return null;
                names.add(name);
            }
            if (in.available() != 0) return null;
            List<PairingState.Computer> records = new ArrayList<>();
            for (int i = 0; i < keys.size(); i++) records.add(new PairingState.Computer(names.get(i), keys.get(i)));
            return records;
        } catch (IOException | RuntimeException | java.security.NoSuchAlgorithmException bad) { return null; }
        finally { for (byte[] key : keys) Arrays.fill(key, (byte) 0); }
    }

    private static String keyId(byte[] key) throws java.security.NoSuchAlgorithmException {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(key);
        StringBuilder id = new StringBuilder(16);
        for (int i = 0; i < 8; i++) id.append(String.format(java.util.Locale.ROOT, "%02x", digest[i]));
        Arrays.fill(digest, (byte) 0);
        return id.toString();
    }

    private static boolean validLabel(String value) {
        if (value == null || value.isEmpty() || !Normalizer.isNormalized(value, Normalizer.Form.NFC)) return false;
        for (int i = 0; i < value.length();) {
            int c = value.codePointAt(i);
            int type = Character.getType(c);
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR || type == Character.UNASSIGNED
                    || type == Character.SURROGATE) return false;
            i += Character.charCount(c);
        }
        return true;
    }

    private static byte[] aad() {
        byte[] name = NAME.getBytes(StandardCharsets.US_ASCII);
        ByteBuffer out = ByteBuffer.allocate(MAGIC.length + 4 + name.length);
        return out.put(MAGIC).putInt(VERSION).put(name).array();
    }

    private static byte[] readBounded(InputStream in) throws IOException {
        byte[] data = new byte[MAX_FILE + 1];
        int used = 0;
        while (used < data.length) {
            int n = in.read(data, used, data.length - used);
            if (n < 0) break;
            used += n;
        }
        byte[] result = Arrays.copyOf(data, used);
        Arrays.fill(data, (byte) 0);
        return result;
    }

    private void sweep() throws IOException {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir, "." + NAME + ".*")) {
            boolean removed = false;
            for (Path path : entries) removed |= Files.deleteIfExists(path);
            if (removed) sync.sync(dir);
        }
    }

    private static Result damaged() { return new Result(Status.DAMAGED, Collections.emptyList()); }
}
