// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;

/**
 * The phone side of owner-opened pairing in the Play app, as the event table in docs/PLAY-FLAVOR.md
 * ("Owner-opened pairing") sets it out. This is state only: connections are opaque tokens from the listener,
 * commitments, codes and tags are checked by the caller, and the saved computer goes through a {@link Saver}.
 * Pending state is never saved, so after a restart the window is closed and the slot is free.
 */
final class PairingState {
    static final int MAX_CHALLENGES_PER_WINDOW = 3;
    /** Absolute, from the moment the challenge is issued; a valid Reveal ends it. */
    static final long REVEAL_MILLIS = 5000;
    static final int REQUEST_ID_BYTES = 16;
    static final int NONCE_BYTES = 32;
    static final int KEY_BYTES = 32;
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
        MALFORMED
    }

    enum Slot { FREE, AWAITING_REVEAL, SHOWING_CODE, APPROVED }

    /** Why no window is open. */
    enum Closed { NEVER_OPENED, EXPIRED, DECLINED, CANCELLED, OUT_OF_CHALLENGES, PAIRED }

    interface Saver {
        void save(Computer computer) throws IOException;

        void clear() throws IOException;
    }

    /** The saved computer: the label it reported and the shared key. */
    static final class Computer {
        final String label;
        private final byte[] key;

        Computer(String label, byte[] key) {
            if (label == null || label.isEmpty()) throw new IllegalArgumentException("label");
            if (key == null || key.length != KEY_BYTES) throw new IllegalArgumentException("key");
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

    /** Sent to the computer after an accepted Commit. */
    static final class Challenge {
        final byte[] requestId;
        final byte[] np;

        Challenge(byte[] requestId, byte[] np) {
            this.requestId = requestId;
            this.np = np;
        }
    }

    static final class CommitResult {
        final Commit outcome;
        /** Only for {@link Commit#ACCEPTED}. */
        final Challenge challenge;

        CommitResult(Commit outcome, Challenge challenge) {
            this.outcome = outcome;
            this.challenge = challenge;
        }
    }

    /** What the phone shows. */
    static final class View {
        final boolean windowOpen;
        /** Why no window is open; null while one is. */
        final Closed closed;
        final int unitsCharged;
        final Slot slot;
        /** The six digits while the code is shown, else null. */
        final String code;
        /** Null when no computer is saved. */
        final String computerLabel;
        final String computerId;

        View(boolean windowOpen, Closed closed, int unitsCharged, Slot slot, String code, Computer computer) {
            this.windowOpen = windowOpen;
            this.closed = closed;
            this.unitsCharged = unitsCharged;
            this.slot = slot;
            this.code = code;
            this.computerLabel = computer == null ? null : computer.label;
            this.computerId = computer == null ? null : computer.id();
        }
    }

    private final long windowMillis;
    private final LongSupplier clockMillis;
    private final IntFunction<byte[]> random;
    private final Saver saver;

    private Computer computer;
    private Closed closed = Closed.NEVER_OPENED;
    private long windowEnd;
    private int units;
    private Slot slot = Slot.FREE;
    private Object holder;
    private byte[] requestId;
    private long revealEnd;
    private String code;
    private final List<Object> timedOut = new ArrayList<>();

    /**
     * @param windowMillis how long Pair a computer keeps the window open; the design leaves
     *     {@code PAIR_WINDOW_DURATION} to be set before release, so the caller chooses it
     * @param random fresh random bytes of the given length, from {@code SecureRandom} in the app
     */
    PairingState(Computer saved, long windowMillis, LongSupplier clockMillis, IntFunction<byte[]> random,
                 Saver saver) {
        if (windowMillis <= 0) throw new IllegalArgumentException("windowMillis");
        this.computer = saved;
        this.windowMillis = windowMillis;
        this.clockMillis = clockMillis;
        this.random = random;
        this.saver = saver;
    }

    /**
     * Pair a computer, or Allow pairing again: open a fresh window with no units charged. Refused while a
     * window is open, so units are never reset mid-window, and while a computer is saved, as the phone
     * service refuses enrolment once enrolled; Forget comes first.
     */
    synchronized boolean openWindow() {
        expire();
        if (closed == null || computer != null) return false;
        closed = null;
        windowEnd = clockMillis.getAsLong() + windowMillis;
        units = 0;
        return true;
    }

    synchronized CommitResult commit(Object connection, boolean wellFormed) {
        expire();
        if (closed != null) return refused(Commit.WINDOW_CLOSED);
        if (slot != Slot.FREE && holder == connection) {
            endAttempt();
            return refused(Commit.ABORTED);
        }
        if (units >= MAX_CHALLENGES_PER_WINDOW) return refused(Commit.NO_UNITS);
        if (slot != Slot.FREE) return refused(Commit.SLOT_HELD);
        if (!wellFormed) return refused(Commit.MALFORMED);
        units++;
        slot = Slot.AWAITING_REVEAL;
        holder = connection;
        requestId = bytes(REQUEST_ID_BYTES);
        byte[] np = bytes(NONCE_BYTES);
        revealEnd = clockMillis.getAsLong() + REVEAL_MILLIS;
        return new CommitResult(Commit.ACCEPTED, new Challenge(requestId.clone(), np));
    }

    /**
     * A valid Reveal on the holding connection: show {@code code}. The caller has already checked the
     * commitment; an invalid Reveal is {@link #end}. A Reveal at any other point on the holding connection
     * is out of order and ends the attempt. Returns whether the code is now shown.
     */
    synchronized boolean reveal(Object connection, String code) {
        expire();
        if (slot == Slot.FREE || holder != connection) return false;
        if (slot != Slot.AWAITING_REVEAL || !sixDigits(code)) {
            endAttempt();
            return false;
        }
        slot = Slot.SHOWING_CODE;
        this.code = code;
        return true;
    }

    /**
     * The attempt on this connection failed: an invalid Reveal, an abort or disconnect, a bad tag or
     * transcript, Codes do not match on the computer, or any repeated or out-of-order message. The unit
     * stays charged; the window closes if none are left. Other connections are ignored.
     */
    synchronized void end(Object connection) {
        expire();
        if (slot != Slot.FREE && holder == connection) endAttempt();
    }

    /** Allow this computer, for the request whose code is shown. */
    synchronized boolean approve(byte[] request) {
        expire();
        if (slot != Slot.SHOWING_CODE || !sameRequest(request)) return false;
        slot = Slot.APPROVED;
        return true;
    }

    /** Decline pairing on a shown code: ends the attempt and closes the window. Returns the connection to close. */
    synchronized Object decline(byte[] request) {
        expire();
        if ((slot != Slot.SHOWING_CODE && slot != Slot.APPROVED) || !sameRequest(request)) return null;
        return closeWith(Closed.DECLINED);
    }

    /**
     * Cancel pairing request, available before a code shows: evicts whoever holds the slot and closes the
     * window. Returns the connection to close, or null if the slot was free.
     */
    synchronized Object cancel() {
        expire();
        if (slot == Slot.FREE) return null;
        return closeWith(Closed.CANCELLED);
    }

    /**
     * Both sides confirmed and the computer saved its record: save this computer, free the slot and close
     * the window. Only for the approved request on its own connection while the window is open. A failed
     * save ends the attempt, keeps no computer, and is thrown.
     */
    synchronized boolean save(Object connection, byte[] request, String label, byte[] key) throws IOException {
        expire();
        if (slot != Slot.APPROVED || holder != connection || !sameRequest(request)) return false;
        Computer paired;
        try {
            paired = new Computer(label, key);
            saver.save(paired);
        } catch (IOException | RuntimeException e) {
            endAttempt();
            throw e;
        }
        computer = paired;
        closeWith(Closed.PAIRED);
        return true;
    }

    /** Forget this computer, if it is still the one the owner saw. The record is cleared before memory. */
    synchronized boolean forget(String expectedId) throws IOException {
        if (computer == null || expectedId == null || !computer.id().equals(expectedId)) return false;
        saver.clear();
        computer = null;
        return true;
    }

    /**
     * Apply the deadlines now. Returns the connections whose attempts a deadline ended since the last
     * tick, whichever call noticed it, so the listener can close them.
     */
    synchronized List<Object> tick() {
        expire();
        List<Object> ended = new ArrayList<>(timedOut);
        timedOut.clear();
        return ended;
    }

    synchronized View view() {
        expire();
        boolean shown = slot == Slot.SHOWING_CODE || slot == Slot.APPROVED;
        return new View(closed == null, closed, units, slot, shown ? code : null, computer);
    }

    synchronized Computer computer() {
        return computer;
    }

    private void expire() {
        long now = clockMillis.getAsLong();
        Object ended = null;
        if (closed == null && now >= windowEnd) {
            ended = closeWith(Closed.EXPIRED);
        } else if (slot == Slot.AWAITING_REVEAL && now >= revealEnd) {
            ended = holder;
            endAttempt();
        }
        if (ended != null) timedOut.add(ended);
    }

    private void endAttempt() {
        freeSlot();
        if (units >= MAX_CHALLENGES_PER_WINDOW) closed = Closed.OUT_OF_CHALLENGES;
    }

    private Object closeWith(Closed reason) {
        Object ended = holder;
        freeSlot();
        closed = reason;
        return ended;
    }

    private void freeSlot() {
        slot = Slot.FREE;
        holder = null;
        requestId = null;
        code = null;
    }

    private CommitResult refused(Commit outcome) {
        return new CommitResult(outcome, null);
    }

    private boolean sameRequest(byte[] request) {
        return requestId != null && request != null && MessageDigest.isEqual(requestId, request);
    }

    private byte[] bytes(int length) {
        byte[] value = random.apply(length);
        if (value == null || value.length != length) throw new IllegalStateException("random bytes");
        return value.clone();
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
