// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;

/**
 * The phone side of owner-opened pairing in the Play app, as the event table under
 * "Owner-opened pairing" in the Play flavor design (docs/PLAY-FLAVOR.md) sets it out. Connections
 * are opaque tokens from the listener. The state freezes each attempt's transcript and walks its
 * steps: Commit, Reveal, the owner's Allow, {@code companion-confirm}, then
 * {@code companion-saved}, when a computer is added. Hashes and tags are checked through
 * {@link Checks}; the record is written through {@link Saver}. A message out of order on the holding
 * connection ends the attempt, and a connection whose attempt ended is refused from then on, in later
 * windows too; the listener closes it. Ended tokens are kept for the life of the process, up to three
 * per window opened, so tokens should be small objects rather than sockets. Pending state is never
 * saved, so after a restart the window is closed and the slot is free.
 */
final class PairingState {
    static final int MAX_CHALLENGES_PER_WINDOW = 3;
    /** Absolute, from the moment the challenge is issued; a valid Reveal ends it. */
    static final long REVEAL_MILLIS = 5000;
    static final int REQUEST_ID_BYTES = 16;
    static final int SECRET_BYTES = 32;
    /** As phone-service {@code gpu_link_proto.PC_ID_BYTES}. */
    private static final int ID_BYTES = 8;

    /** What happened to a Commit. Only {@link #ACCEPTED} charges a unit and keeps the connection open. */
    enum Commit {
        ACCEPTED,
        /** No window is open. */
        WINDOW_CLOSED,
        /** Another connection holds the slot. */
        SLOT_HELD,
        /** A second Commit on the connection holding the slot ends that attempt. */
        ABORTED,
        /** Every unit in this window is charged; the window stays open until the current attempt ends. */
        NO_UNITS,
        /** Wrong lengths or a refused label. */
        MALFORMED,
        /** The phone could not create a challenge. */
        UNAVAILABLE,
        /** This connection's attempt already ended. */
        ENDED
    }

    /** What happened to a later message on a connection. */
    enum Step {
        /** Accepted; the attempt goes on (or, after {@code companion-saved}, the computer is saved). */
        OK,
        /** The attempt on this connection ended now or earlier; close the connection. */
        ENDED,
        /** The connection holds no attempt and never did; close it. */
        UNKNOWN
    }

    enum Open { OPENED, ALREADY_OPEN, LOCKED, UNAVAILABLE }

    enum Slot { FREE, AWAITING_REVEAL, SHOWING_CODE, APPROVED, CONFIRMED }

    /** Why no window is open. */
    enum Closed { NEVER_OPENED, EXPIRED, DECLINED, CANCELLED, OUT_OF_CHALLENGES, PAIRED, STOPPED }

    interface Saver {
        void save(Computer computer) throws IOException;

        void forget(String id) throws IOException;

        void clear() throws IOException;
    }

    /** The play-pair-v1 checks over a frozen attempt, done with the phone's own certificate fingerprint. */
    interface Checks {
        /** The six-digit code if {@code key} and {@code nc} open the attempt's commitment, else null. */
        String code(Attempt attempt, byte[] key, byte[] nc);

        /** Whether {@code tag} is the computer's tag for {@code step} over the revealed attempt. */
        boolean tag(Attempt attempt, String step, byte[] tag);

        /** The phone's 32-byte tag for {@code step} over the revealed attempt. */
        byte[] phoneTag(Attempt attempt, String step);
    }

    /** One attempt's frozen transcript. Values are copied out. */
    static final class Attempt {
        private final byte[] requestId;
        private final byte[] np;
        private final byte[] commitment;
        final String label;
        private byte[] key;
        private byte[] nc;

        private Attempt(byte[] requestId, byte[] np, byte[] commitment, String label) {
            this.requestId = requestId;
            this.np = np;
            this.commitment = commitment;
            this.label = label;
        }

        byte[] requestId() {
            return requestId.clone();
        }

        byte[] np() {
            return np.clone();
        }

        byte[] commitment() {
            return commitment.clone();
        }

        /** Null before Reveal. */
        byte[] key() {
            return key == null ? null : key.clone();
        }

        /** Null before Reveal. */
        byte[] nc() {
            return nc == null ? null : nc.clone();
        }
    }

    /** The saved computer: the label it reported and the shared key. */
    static final class Computer {
        final String label;
        private final byte[] key;

        Computer(String label, byte[] key) {
            if (label == null || label.isEmpty()) throw new IllegalArgumentException("label");
            if (key == null || key.length != SECRET_BYTES) throw new IllegalArgumentException("key");
            this.label = label;
            this.key = key.clone();
        }

        byte[] key() {
            return key.clone();
        }

        /** The first eight bytes of SHA-256 over the key, in lowercase hex, as phone-service {@code pc_id}. */
        String id() {
            byte[] digest;
            try {
                digest = MessageDigest.getInstance("SHA-256").digest(key);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            StringBuilder out = new StringBuilder(ID_BYTES * 2);
            for (int i = 0; i < ID_BYTES; i++) out.append(String.format(Locale.ROOT, "%02x", digest[i]));
            return out.toString();
        }
    }

    static final class CommitResult {
        final Commit outcome;
        final long revealDeadline;
        private final byte[] requestId;
        private final byte[] np;

        CommitResult(Commit outcome, Attempt attempt, long revealDeadline) {
            this.outcome = outcome;
            this.revealDeadline = revealDeadline;
            this.requestId = attempt == null ? null : attempt.requestId();
            this.np = attempt == null ? null : attempt.np();
        }

        /** The challenge to send, retained after the live attempt ends. */
        byte[] requestId() {
            return requestId == null ? null : requestId.clone();
        }

        /** The phone nonce to send, retained after the live attempt ends. */
        byte[] np() {
            return np == null ? null : np.clone();
        }
    }

    /** A response for a connection; a null tag means close it without sending. */
    static final class Reply {
        final Step step;
        final Object connection;
        final byte[] tag;

        Reply(Step step, Object connection, byte[] tag) {
            this.step = step;
            this.connection = connection;
            this.tag = tag == null ? null : tag.clone();
        }
    }

    /** What the phone shows. */
    static final class View {
        final boolean windowOpen;
        /** Why no window is open; null while one is. */
        final Closed closed;
        final int unitsCharged;
        final Slot slot;
        /** The request ID, six digits and reported label while the code is shown; else null. */
        final String code;
        final String reportedLabel;
        private final byte[] requestId;
        /** Saved IDs and reported labels in save order; contains no keys. */
        final List<SavedComputer> computers;

        static final class SavedComputer {
            final String id;
            final String label;

            SavedComputer(String id, String label) {
                this.id = id;
                this.label = label;
            }
        }

        byte[] requestId() {
            return requestId == null ? null : requestId.clone();
        }

        View(boolean windowOpen, Closed closed, int unitsCharged, Slot slot, String code, String reportedLabel,
             byte[] requestId, LinkedHashMap<String, Computer> saved) {
            this.windowOpen = windowOpen;
            this.closed = closed;
            this.unitsCharged = unitsCharged;
            this.slot = slot;
            this.code = code;
            this.reportedLabel = reportedLabel;
            this.requestId = requestId == null ? null : requestId.clone();
            List<SavedComputer> copies = new ArrayList<>();
            for (Map.Entry<String, Computer> entry : saved.entrySet()) {
                copies.add(new SavedComputer(entry.getKey(), entry.getValue().label));
            }
            this.computers = Collections.unmodifiableList(copies);
        }
    }

    private final long windowMillis;
    private final LongSupplier clockMillis;
    private final IntFunction<byte[]> random;
    private final BooleanSupplier unlocked;
    private final Checks checks;
    private final Saver saver;
    private Runnable paired = () -> { };

    void onPaired(Runnable action) { paired = action; }

    private final LinkedHashMap<String, Computer> computers = new LinkedHashMap<>();
    private Closed closed = Closed.NEVER_OPENED;
    private long windowEnd;
    private int units;
    private Slot slot = Slot.FREE;
    private Object holder;
    private Attempt attempt;
    private long revealEnd;
    private String code;
    private final Set<Object> ended = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Object> timedOut = new ArrayList<>();

    /**
     * @param windowMillis how long Pair a computer keeps the window open; the design leaves
     *     {@code PAIR_WINDOW_DURATION} to be set before release, so the caller chooses it
     * @param clockMillis a monotonic clock ({@code SystemClock.elapsedRealtime} in the app), so a change
     *     to the wall clock cannot stretch or cut a deadline
     * @param random fresh random bytes of the given length, from {@code SecureRandom} in the app
     * @param unlocked true only when neither the keyguard is showing nor the device needs authentication
     */
    PairingState(Collection<Computer> saved, long windowMillis, LongSupplier clockMillis,
                 IntFunction<byte[]> random, BooleanSupplier unlocked, Checks checks, Saver saver) {
        this(saved, windowMillis, clockMillis, random, unlocked, checks, saver, true);
    }

    static PairingState savedOnly(Collection<Computer> saved, Saver saver) {
        return new PairingState(saved, 0, () -> 0, null, () -> false, null, saver, false);
    }

    private PairingState(Collection<Computer> saved, long windowMillis, LongSupplier clockMillis,
                         IntFunction<byte[]> random, BooleanSupplier unlocked, Checks checks, Saver saver,
                         boolean enrolmentEnabled) {
        if (enrolmentEnabled && windowMillis <= 0) throw new IllegalArgumentException("windowMillis");
        if (saved == null) throw new IllegalArgumentException("saved");
        for (Computer computer : saved) {
            if (computer == null) throw new IllegalArgumentException("saved computer");
            if (computers.putIfAbsent(computer.id(), new Computer(computer.label, computer.key())) != null)
                throw new IllegalArgumentException("duplicate saved computer");
        }
        this.windowMillis = windowMillis;
        this.clockMillis = clockMillis;
        this.random = random;
        this.unlocked = unlocked;
        this.checks = checks;
        this.saver = saver;
    }

    /**
     * Pair a computer, or Allow pairing again: open a fresh window with no units charged. Refused while a
     * window is open, so units are never reset mid-window.
     */
    synchronized Open openWindow() {
        expire();
        if (windowMillis == 0) return Open.UNAVAILABLE;
        if (!unlocked.getAsBoolean()) return Open.LOCKED;
        if (closed == null) return Open.ALREADY_OPEN;
        long now = clockMillis.getAsLong();
        if (now >= Long.MAX_VALUE - windowMillis) return Open.UNAVAILABLE;
        windowEnd = now + windowMillis;
        closed = null;
        units = 0;
        return Open.OPENED;
    }

    synchronized List<String> savedIds() {
        return new ArrayList<>(computers.keySet());
    }

    synchronized boolean windowActive() {
        return closed == null && clockMillis.getAsLong() < windowEnd;
    }

    synchronized long windowDeadline() {
        expire();
        return closed == null ? windowEnd : Long.MIN_VALUE;
    }

    /**
     * A Commit. {@code label} is the label the caller has already checked (null if it was refused) and
     * {@code commitment} is {@code C}. An accepted Commit charges a unit before the challenge exists.
     */
    synchronized CommitResult commit(Object connection, String label, byte[] commitment) {
        expire();
        if (ended.contains(connection)) return refused(Commit.ENDED);
        if (closed != null) return refused(Commit.WINDOW_CLOSED);
        if (slot != Slot.FREE && holder == connection) {
            endAttempt();
            return refused(Commit.ABORTED);
        }
        if (units >= MAX_CHALLENGES_PER_WINDOW) return refused(Commit.NO_UNITS);
        if (slot != Slot.FREE) return refused(Commit.SLOT_HELD);
        if (computers.size() >= PairingFiles.FORMAT_LIMIT) return refused(Commit.UNAVAILABLE);
        if (label == null || label.isEmpty() || commitment == null || commitment.length != SECRET_BYTES) {
            return refused(Commit.MALFORMED);
        }
        byte[] requestId = null;
        byte[] np;
        try {
            requestId = bytes(REQUEST_ID_BYTES);
            np = bytes(SECRET_BYTES);
        } catch (RuntimeException e) {
            if (requestId != null) Arrays.fill(requestId, (byte) 0);
            return refused(Commit.UNAVAILABLE);
        }
        units++;
        slot = Slot.AWAITING_REVEAL;
        holder = connection;
        attempt = new Attempt(requestId, np, commitment.clone(), label);
        revealEnd = clockMillis.getAsLong() + REVEAL_MILLIS;
        return new CommitResult(Commit.ACCEPTED, attempt, revealEnd);
    }

    /** A Reveal: if {@code key} and {@code nc} open the commitment, the code shows. Otherwise the attempt ends. */
    synchronized Step reveal(Object connection, byte[] key, byte[] nc) {
        Step held = held(connection, Slot.AWAITING_REVEAL);
        if (held != Step.OK) return held;
        String shown = null;
        if (key != null && key.length == SECRET_BYTES && nc != null && nc.length == SECRET_BYTES) {
            byte[] keyCopy = key.clone();
            byte[] ncCopy = nc.clone();
            try {
                shown = checks.code(attempt, keyCopy, ncCopy);
            } catch (RuntimeException e) {
                return endHeld();
            } finally {
                Arrays.fill(keyCopy, (byte) 0);
                Arrays.fill(ncCopy, (byte) 0);
            }
        }
        if (!sixDigits(shown)) return endHeld();
        if (computers.containsKey(new Computer(attempt.label, key).id())) return endHeld();
        attempt.key = key.clone();
        attempt.nc = nc.clone();
        slot = Slot.SHOWING_CODE;
        code = shown;
        return Step.OK;
    }

    /** Allow this computer, for the request whose code is shown. The caller then sends {@code phone-approved}. */
    synchronized Reply approve(byte[] request) {
        expire();
        if (slot != Slot.SHOWING_CODE || !sameRequest(request) || !unlocked.getAsBoolean()) return null;
        byte[] tag = phoneTag("phone-approved");
        if (tag == null) {
            Object connection = holder;
            return new Reply(endHeld(), connection, null);
        }
        slot = Slot.APPROVED;
        return new Reply(Step.OK, holder, tag);
    }

    /** A {@code companion-confirm}, valid only after Allow. The caller then sends {@code phone-confirm}. */
    synchronized Reply companionConfirm(Object connection, byte[] tag) {
        Step held = held(connection, Slot.APPROVED);
        if (held != Step.OK) return new Reply(held, null, null);
        if (!validTag(tag) || !checks.tag(attempt, "companion-confirm", tag)) {
            return new Reply(endHeld(), null, null);
        }
        byte[] replyTag = phoneTag("phone-confirm");
        if (replyTag == null) return new Reply(endHeld(), null, null);
        slot = Slot.CONFIRMED;
        return new Reply(Step.OK, connection, replyTag);
    }

    /**
     * A {@code companion-saved}, valid only after {@code companion-confirm}, while the window is open: save
     * the frozen label and key, free the slot and close the window. The caller then sends
     * {@code phone-ready}. The write runs under the lock; it is one small record. A failed save adds no
     * computer and preserves existing computers; the attempt ends and the error is thrown. After a
     * successful save, the connection stays open for the status gate; further pairing messages on it
     * are refused.
     */
    synchronized Reply companionSaved(Object connection, byte[] tag) throws IOException {
        Step held = held(connection, Slot.CONFIRMED);
        if (held != Step.OK) return new Reply(held, null, null);
        if (!validTag(tag) || !checks.tag(attempt, "companion-saved", tag) || !unlocked.getAsBoolean()) {
            return new Reply(endHeld(), null, null);
        }
        byte[] replyTag = phoneTag("phone-ready");
        if (replyTag == null) return new Reply(endHeld(), null, null);
        Computer paired = new Computer(attempt.label, attempt.key);
        if (computers.containsKey(paired.id())) return new Reply(endHeld(), null, null);
        try {
            saver.save(paired);
        } catch (IOException | RuntimeException e) {
            endHeld();
            throw e;
        }
        computers.put(paired.id(), paired);
        closeWith(Closed.PAIRED);
        this.paired.run();
        return new Reply(Step.OK, connection, replyTag);
    }

    /**
     * The attempt on this connection failed: an abort or disconnect, Codes do not match on the computer,
     * or any message this class does not take. The unit stays charged; the window closes if none are left.
     */
    synchronized void end(Object connection) {
        expire();
        if (slot != Slot.FREE && holder == connection) endHeld();
    }

    /**
     * Decline pairing on a shown code: ends the attempt and closes the window. Returns the connection to
     * send {@code phone-declined} on and close, or null if that request is not shown. If the reply tag is null,
     * close the connection without sending.
     */
    synchronized Reply decline(byte[] request) {
        expire();
        if (slot == Slot.FREE || slot == Slot.AWAITING_REVEAL || !sameRequest(request)) return null;
        Object connection = holder;
        byte[] tag = phoneTag("phone-declined");
        closeWith(Closed.DECLINED);
        return new Reply(Step.OK, connection, tag);
    }

    /**
     * Cancel pairing request, at any point before the computer is saved, code or no code: closes the window
     * and evicts whoever holds the slot. Returns that connection, or null if the slot was free.
     */
    synchronized Object cancel() {
        expire();
        if (closed != null) return null;
        return closeWith(Closed.CANCELLED);
    }

    /** The listener stopped: pending state goes, and the window closes. Returns the holder to close, or null. */
    synchronized Object stop() {
        expire();
        if (closed != null) return null;
        return closeWith(Closed.STOPPED);
    }

    /** Forget only the computer the owner saw. Its record is removed before memory. */
    synchronized boolean forget(String expectedId) throws IOException {
        if (expectedId == null || !computers.containsKey(expectedId)) return false;
        saver.forget(expectedId);
        computers.remove(expectedId);
        return true;
    }

    /**
     * Apply the deadlines now. Returns the connections whose attempts a deadline ended since the last tick,
     * whichever call noticed it, so the listener can close them.
     */
    synchronized List<Object> tick() {
        expire();
        List<Object> out = new ArrayList<>(timedOut);
        timedOut.clear();
        return out;
    }

    synchronized View view() {
        expire();
        boolean shown = slot != Slot.FREE && slot != Slot.AWAITING_REVEAL;
        return new View(closed == null, closed, units, slot, shown ? code : null, shown ? attempt.label : null,
                shown ? attempt.requestId : null, computers);
    }

    synchronized Computer computer(String id) {
        Computer computer = computers.get(id);
        return computer == null ? null : new Computer(computer.label, computer.key());
    }

    /** OK if this connection holds the slot in {@code expected}; otherwise ends a held attempt. */
    private Step held(Object connection, Slot expected) {
        expire();
        if (ended.contains(connection)) return Step.ENDED;
        if (slot == Slot.FREE || holder != connection) return Step.UNKNOWN;
        if (slot != expected) return endHeld();
        return Step.OK;
    }

    private Step endHeld() {
        endAttempt();
        return Step.ENDED;
    }

    private void expire() {
        long now = clockMillis.getAsLong();
        Object late = null;
        if (closed == null && now >= windowEnd) {
            late = closeWith(Closed.EXPIRED);
        } else if (slot == Slot.AWAITING_REVEAL && now >= revealEnd) {
            late = holder;
            endAttempt();
        }
        if (late != null) timedOut.add(late);
    }

    private void endAttempt() {
        freeSlot();
        if (units >= MAX_CHALLENGES_PER_WINDOW) closed = Closed.OUT_OF_CHALLENGES;
    }

    private Object closeWith(Closed reason) {
        Object was = holder;
        freeSlot();
        closed = reason;
        return was;
    }

    private void freeSlot() {
        if (holder != null) ended.add(holder);
        if (attempt != null) {
            Arrays.fill(attempt.requestId, (byte) 0);
            Arrays.fill(attempt.np, (byte) 0);
            Arrays.fill(attempt.commitment, (byte) 0);
            if (attempt.key != null) Arrays.fill(attempt.key, (byte) 0);
            if (attempt.nc != null) Arrays.fill(attempt.nc, (byte) 0);
        }
        slot = Slot.FREE;
        holder = null;
        attempt = null;
        code = null;
    }

    private CommitResult refused(Commit outcome) {
        return new CommitResult(outcome, null, 0);
    }

    private boolean sameRequest(byte[] request) {
        return attempt != null && request != null && MessageDigest.isEqual(attempt.requestId, request);
    }

    private byte[] bytes(int length) {
        byte[] value = random.apply(length);
        if (value == null) throw new IllegalStateException("random bytes");
        if (value.length != length) {
            Arrays.fill(value, (byte) 0);
            throw new IllegalStateException("random bytes");
        }
        return value;
    }

    private static boolean validTag(byte[] tag) {
        return tag != null && tag.length == SECRET_BYTES;
    }

    private byte[] phoneTag(String step) {
        try {
            byte[] tag = checks.phoneTag(attempt, step);
            return validTag(tag) ? tag : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean sixDigits(String code) {
        if (code == null || code.length() != 6) return false;
        for (int i = 0; i < 6; i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }
}
