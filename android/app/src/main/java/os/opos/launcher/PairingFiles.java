// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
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

/** One encrypted, versioned list of paired computers under noBackupFilesDir. */
final class PairingFiles implements PairingState.Saver {
    static final int MAX_COMPUTERS = 1;
    static final int FORMAT_LIMIT = 16;
    /** Pairing labels have no separate protocol cap yet; limit stored UTF-8 to 255 bytes. */
    static final int MAX_LABEL_BYTES = 255;
    static final String NAME = "paired-computers.bin";
    private static final byte[] MAGIC = "GLP1".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1;
    private static final int MAX_PLAIN = 8 + FORMAT_LIMIT * (2 + MAX_LABEL_BYTES + 32);
    private static final int MAX_FILE = MAGIC.length + GcmAead.IV_BYTES + MAX_PLAIN + 16;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path dir;
    private final AnswerFiles.Aead aead;
    private final AnswerFiles.DirSync sync;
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
        this.dir = dir;
        this.aead = aead;
        this.sync = sync;
    }

    synchronized Result load() throws IOException {
        Files.createDirectories(dir);
        sweep();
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
        } catch (AnswerFiles.AuthException | RuntimeException bad) {
            return damaged();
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
        int index = -1;
        for (int i = 0; i < records.size(); i++) if (records.get(i).id().equals(computer.id())) index = i;
        if (index < 0 && records.size() >= MAX_COMPUTERS) throw new IOException("computer limit");
        if (index < 0) records.add(computer);
        else records.set(index, computer);
        write(records);
    }

    synchronized boolean forget(String id) throws IOException {
        Result current = load();
        if (current.status == Status.DAMAGED) throw new IOException("pairing record damaged");
        List<PairingState.Computer> records = new ArrayList<>(current.computers);
        if (!records.removeIf(c -> c.id().equals(id))) return false;
        if (records.isEmpty()) clear();
        else write(records);
        return true;
    }

    @Override public synchronized void clear() throws IOException {
        Files.createDirectories(dir);
        sweep();
        Files.deleteIfExists(dir.resolve(NAME));
        sync.sync(dir);
    }

    private void write(List<PairingState.Computer> records) throws IOException {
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
        for (byte b : random) suffix.append(String.format("%02x", b & 255));
        Path temp = dir.resolve("." + NAME + "." + suffix + ".tmp");
        Path old = dir.resolve(NAME);
        Path backup = dir.resolve("." + NAME + "." + suffix + ".bak");
        boolean moved = false;
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                faults.at("write");
                out.write(body);
                faults.at("sync");
                out.getFD().sync();
            }
            if (Files.exists(old)) Files.copy(old, backup);
            faults.at("move");
            Files.move(temp, old, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
            sync.sync(dir);
            Files.deleteIfExists(backup);
        } catch (IOException failure) {
            if (moved) {
                try {
                    if (Files.exists(backup)) Files.move(backup, old, StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                    else Files.deleteIfExists(old);
                    sync.sync(dir);
                } catch (IOException rollback) { failure.addSuppressed(rollback); }
            }
            throw failure;
        } finally {
            Arrays.fill(body, (byte) 0);
            Files.deleteIfExists(temp);
            Files.deleteIfExists(backup);
        }
    }

    private static byte[] encode(List<PairingState.Computer> records) throws IOException {
        if (records.size() > FORMAT_LIMIT) throw new IOException("format limit");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        out.writeInt(records.size());
        for (PairingState.Computer computer : records) {
            byte[] label = computer.label.getBytes(StandardCharsets.UTF_8);
            if (label.length == 0 || label.length > MAX_LABEL_BYTES || !validLabel(label)) throw new IOException("label");
            byte[] key = computer.key();
            try {
                out.writeShort(label.length);
                out.write(label);
                out.writeByte(key.length);
                out.write(key);
            } finally { Arrays.fill(key, (byte) 0); Arrays.fill(label, (byte) 0); }
        }
        return bytes.toByteArray();
    }

    private static List<PairingState.Computer> decode(byte[] plain) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain));
            if (in.readInt() != VERSION) return null;
            int count = in.readInt();
            if (count < 1 || count > FORMAT_LIMIT) return null;
            List<PairingState.Computer> records = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < count; i++) {
                int length = in.readUnsignedShort();
                if (length == 0 || length > MAX_LABEL_BYTES) return null;
                byte[] label = new byte[length];
                in.readFully(label);
                if (!validLabel(label)) return null;
                String name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(label)).toString();
                Arrays.fill(label, (byte) 0);
                if (in.readUnsignedByte() != PairingState.SECRET_BYTES) return null;
                byte[] key = new byte[PairingState.SECRET_BYTES];
                PairingState.Computer computer;
                try {
                    in.readFully(key);
                    computer = new PairingState.Computer(name, key);
                } finally { Arrays.fill(key, (byte) 0); }
                if (!ids.add(computer.id())) return null;
                records.add(computer);
            }
            return in.available() == 0 ? records : null;
        } catch (IOException | RuntimeException bad) { return null; }
    }

    private static boolean validLabel(byte[] label) {
        try {
            String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(label)).toString();
            return !value.isEmpty() && value.indexOf('\0') < 0;
        } catch (CharacterCodingException bad) { return false; }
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
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir, "." + NAME + ".*.tmp")) {
            for (Path path : entries) Files.deleteIfExists(path);
        }
    }

    private static Result damaged() { return new Result(Status.DAMAGED, Collections.emptyList()); }
}
