package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Owner-opened pairing: each row of the design's event table, the confirmation steps, deadlines and Forget. */
final class PairingStateTest {
    private static final long WINDOW = 120_000;
    private static final String LABEL = "Office computer";
    /** The fake checks open a commitment when the key's first byte matches the commitment's. */
    private static final byte[] C = new byte[32];
    private static final byte[] KEY = counting();
    private static final String KEY_ID = "630dcd2966c43366";
    private static final byte[] NC = new byte[32];
    private static final String CODE = "004213";

    public static void main(String[] args) throws Exception {
        commitOutsideAWindow();
        commitOnANewConnectionWhileTheSlotIsHeld();
        secondCommitOnTheHoldingConnection();
        commitAfterThreeUnits();
        malformedCommit();
        randomFailure();
        npRandomFailure();
        acceptedCommit();
        phoneTagFailures();
        lockedPhone();
        failedRevealsAndAborts();
        revealDeadline();
        endedConnectionsStayEnded();
        outOfOrderStepsEndTheAttempt();
        invalidTagLengths();
        displayedDecline();
        cancelPairingRequest();
        listenerStop();
        bothRecordsSaved();
        failedSave();
        windowDeadline();
        windowsDoNotReset();
        forgetChecksTheComputer();
        severalComputersAndCollision();
        computerIdMatchesThePhoneService();
        restartStartsClosed();
        savedComputerContract();
        System.out.println("PairingStateTest: OK");
    }

    private static final class Fixture {
        long now = 1_000;
        int counter;
        final List<String> saves = new ArrayList<>();
        final List<String> tagsChecked = new ArrayList<>();
        boolean failSave;
        boolean unlocked = true;
        boolean failForget;
        String badPhoneStep;
        int badPhoneLength = -1;
        PairingState.Attempt checkedAttempt;
        byte[] pairingKey = KEY;
        final PairingState state;

        Fixture(PairingState.Computer saved) {
            this(Collections.singletonList(saved));
        }

        Fixture(List<PairingState.Computer> saved) {
            state = new PairingState(saved, WINDOW, () -> now, length -> {
                byte[] out = new byte[length];
                Arrays.fill(out, (byte) ++counter);
                return out;
            }, () -> unlocked, new PairingState.Checks() {
                @Override
                public String code(PairingState.Attempt attempt, byte[] key, byte[] nc) {
                    checkedAttempt = attempt;
                    return key[0] == attempt.commitment()[0] ? CODE : null;
                }

                @Override
                public byte[] phoneTag(PairingState.Attempt attempt, String step) {
                    if (step.equals(badPhoneStep)) {
                        if (badPhoneLength == -2) throw new IllegalStateException("tag failed");
                        return badPhoneLength == -1 ? null : new byte[badPhoneLength];
                    }
                    return Arrays.equals(attempt.key(), pairingKey) ? tagFor(step) : null;
                }

                @Override
                public boolean tag(PairingState.Attempt attempt, String step, byte[] tag) {
                    tagsChecked.add(step);
                    return Arrays.equals(tag, tagFor(step)) && Arrays.equals(attempt.key(), pairingKey);
                }
            }, new PairingState.Saver() {
                @Override
                public void save(PairingState.Computer computer) throws IOException {
                    if (failSave) throw new IOException("disk full");
                    saves.add("save " + computer.label + " " + computer.id());
                }

                @Override
                public void forget(String id) throws IOException {
                    if (failForget) throw new IOException("disk full");
                    saves.add("forget " + id);
                }

                @Override
                public void clear() throws IOException {
                    saves.add("clear");
                }
            });
        }

        Fixture() {
            this(Collections.emptyList());
        }

        Fixture opened() {
            check(state.openWindow() == PairingState.Open.OPENED, "the window opens");
            return this;
        }

        PairingState.CommitResult accept(Object connection) {
            PairingState.CommitResult result = state.commit(connection, LABEL, C);
            check(result.outcome == PairingState.Commit.ACCEPTED, "commit accepted: " + result.outcome);
            return result;
        }

        PairingState.Attempt shown(Object connection) {
            return shown(connection, KEY);
        }

        PairingState.Attempt shown(Object connection, byte[] key) {
            accept(connection);
            step(state.reveal(connection, key, NC), PairingState.Step.OK, "a valid Reveal");
            return checkedAttempt;
        }

        PairingState.Attempt confirmed(Object connection) {
            PairingState.Attempt attempt = shown(connection);
            check(state.approve(view().requestId()) != null, "the owner allows");
            step(state.companionConfirm(connection, tagFor("companion-confirm")), PairingState.Step.OK,
                    "companion-confirm");
            return attempt;
        }

        PairingState.View view() {
            return state.view();
        }

        void slot(PairingState.Slot expected, String message) {
            check(view().slot == expected, message + ": slot " + view().slot);
        }
    }

    private static void commitOutsideAWindow() {
        Fixture f = new Fixture();
        expect(f.state.commit("a", LABEL, C), PairingState.Commit.WINDOW_CLOSED);
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.NEVER_OPENED && v.unitsCharged == 0,
                "no unit is charged and the window stays closed");
    }

    private static void commitOnANewConnectionWhileTheSlotIsHeld() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        expect(f.state.commit("b", LABEL, C), PairingState.Commit.SLOT_HELD);
        expect(f.state.commit("b", null, C), PairingState.Commit.SLOT_HELD);
        PairingState.View v = f.view();
        check(v.windowOpen && v.unitsCharged == 1 && v.slot == PairingState.Slot.AWAITING_REVEAL,
                "the new connection is refused without a charge and the slot is unchanged");
        step(f.state.reveal("a", KEY, NC), PairingState.Step.OK, "the holder keeps its attempt");
        check(f.state.approve(f.view().requestId()) != null, "the holder's request is still the one shown");
    }

    private static void secondCommitOnTheHoldingConnection() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        expect(f.state.commit("a", LABEL, C), PairingState.Commit.ABORTED);
        PairingState.View v = f.view();
        check(v.windowOpen && v.unitsCharged == 1 && v.slot == PairingState.Slot.FREE,
                "an identical second Commit frees the slot and keeps its unit");
        f.shown("b");
        expect(f.state.commit("b", "Other", new byte[32]), PairingState.Commit.ABORTED);
        check(f.view().slot == PairingState.Slot.FREE && f.view().code == null,
                "a different second Commit after Reveal aborts too and hides the code");
        f.accept("c");
        expect(f.state.commit("c", LABEL, C), PairingState.Commit.ABORTED);
        check(!f.view().windowOpen && f.view().closed == PairingState.Closed.OUT_OF_CHALLENGES,
                "the window closes when the third charged attempt ends");
    }

    private static void commitAfterThreeUnits() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.state.end("a");
        f.accept("b");
        f.state.end("b");
        f.accept("c");
        expect(f.state.commit("d", LABEL, C), PairingState.Commit.NO_UNITS);
        check(f.view().windowOpen && f.view().unitsCharged == 3, "the window stays open for the current attempt");
        f.state.end("c");
        check(!f.view().windowOpen && f.view().closed == PairingState.Closed.OUT_OF_CHALLENGES,
                "and closes when it ends");
        expect(f.state.commit("d", LABEL, C), PairingState.Commit.WINDOW_CLOSED);
    }

    private static void malformedCommit() {
        Fixture f = new Fixture().opened();
        expect(f.state.commit("a", null, C), PairingState.Commit.MALFORMED);
        expect(f.state.commit("a", "", C), PairingState.Commit.MALFORMED);
        expect(f.state.commit("a", LABEL, new byte[31]), PairingState.Commit.MALFORMED);
        expect(f.state.commit("a", LABEL, null), PairingState.Commit.MALFORMED);
        PairingState.View v = f.view();
        check(v.windowOpen && v.unitsCharged == 0 && v.slot == PairingState.Slot.FREE,
                "a malformed Commit is refused without a charge");
        f.accept("a");
    }

    private static void randomFailure() {
        for (boolean throwsError : new boolean[] {true, false}) {
            PairingState state = new PairingState(Collections.emptyList(), WINDOW, () -> 0L, length -> {
                if (throwsError) throw new IllegalStateException("random failed");
                return new byte[length - 1];
            }, () -> true, null, null);
            check(state.openWindow() == PairingState.Open.OPENED, "window opens");
            expect(state.commit("a", LABEL, C), PairingState.Commit.UNAVAILABLE);
            check(state.view().unitsCharged == 0 && state.view().slot == PairingState.Slot.FREE,
                    "random failure leaves the unit and slot untouched");
        }
    }

    private static void npRandomFailure() {
        byte[] request = new byte[PairingState.REQUEST_ID_BYTES];
        Arrays.fill(request, (byte) 7);
        PairingState state = new PairingState(Collections.emptyList(), WINDOW, () -> 0L, length -> {
            if (length == PairingState.SECRET_BYTES) throw new IllegalStateException("Np failed");
            return request;
        }, () -> true, null, null);
        check(state.openWindow() == PairingState.Open.OPENED, "window opens");
        expect(state.commit("a", LABEL, C), PairingState.Commit.UNAVAILABLE);
        check(Arrays.equals(request, new byte[PairingState.REQUEST_ID_BYTES]), "a drawn request ID is erased");
        check(state.view().unitsCharged == 0 && state.view().slot == PairingState.Slot.FREE,
                "Np failure leaves the unit and slot untouched");
    }

    private static void phoneTagFailures() throws Exception {
        for (int length : new int[] {-2, -1, 31, 33}) {
            Fixture approved = new Fixture().opened();
            approved.shown("a");
            approved.badPhoneStep = "phone-approved";
            approved.badPhoneLength = length;
            PairingState.Reply reply = approved.state.approve(approved.view().requestId());
            check(reply.step == PairingState.Step.ENDED && "a".equals(reply.connection),
                    "invalid approved tag ends the attempt and names the connection");
            check(approved.view().slot == PairingState.Slot.FREE, "approved tag failure frees the slot");

            Fixture confirmed = new Fixture().opened();
            confirmed.shown("a");
            confirmed.state.approve(confirmed.view().requestId());
            confirmed.badPhoneStep = "phone-confirm";
            confirmed.badPhoneLength = length;
            step(confirmed.state.companionConfirm("a", tagFor("companion-confirm")), PairingState.Step.ENDED,
                    "invalid confirm tag ends the attempt");
            check(confirmed.view().slot == PairingState.Slot.FREE, "confirm tag failure frees the slot");

            Fixture saved = new Fixture().opened();
            saved.confirmed("a");
            saved.badPhoneStep = "phone-ready";
            saved.badPhoneLength = length;
            step(saved.state.companionSaved("a", tagFor("companion-saved")), PairingState.Step.ENDED,
                    "invalid ready tag ends the attempt");
            check(saved.saves.isEmpty() && saved.view().slot == PairingState.Slot.FREE,
                    "ready tag failure saves nothing");

            Fixture declined = new Fixture().opened();
            declined.shown("a");
            declined.badPhoneStep = "phone-declined";
            declined.badPhoneLength = length;
            PairingState.Reply declinedReply = declined.state.decline(declined.view().requestId());
            check(declinedReply.step == PairingState.Step.OK && "a".equals(declinedReply.connection)
                    && declinedReply.tag == null
                    && declined.view().closed == PairingState.Closed.DECLINED
                    && declined.view().slot == PairingState.Slot.FREE,
                    "decline closes without a valid phone tag");
        }
    }

    private static void lockedPhone() throws Exception {
        Fixture f = new Fixture();
        f.unlocked = false;
        check(f.state.openWindow() == PairingState.Open.LOCKED, "locked phone refuses a window");
        check(f.view().closed == PairingState.Closed.NEVER_OPENED, "locked open changes nothing");
        f.unlocked = true;
        f.opened();
        PairingState.Attempt first = f.shown("a");
        byte[] rendered = f.view().requestId();
        rendered[0] ^= 1;
        check(!Arrays.equals(rendered, f.view().requestId()), "view copies the request ID");
        f.unlocked = false;
        check(f.state.approve(f.view().requestId()) == null, "locked Allow is refused");
        check(f.view().slot == PairingState.Slot.SHOWING_CODE, "locked Allow keeps the attempt");
        f.unlocked = true;
        PairingState.Reply approved = f.state.approve(f.view().requestId());
        check(approved.step == PairingState.Step.OK && "a".equals(approved.connection)
                && Arrays.equals(approved.tag, tagFor("phone-approved")), "approved reply has its tag");
        PairingState.Reply confirmed = f.state.companionConfirm("a", tagFor("companion-confirm"));
        check(confirmed.step == PairingState.Step.OK
                && Arrays.equals(confirmed.tag, tagFor("phone-confirm")), "confirm reply has its tag");
        f.unlocked = false;
        step(f.state.companionSaved("a", tagFor("companion-saved")), PairingState.Step.ENDED,
                "locked durable commit ends the attempt");
        check(f.saves.isEmpty() && f.view().slot == PairingState.Slot.FREE, "locked commit saves nothing");
        check(Arrays.equals(first.requestId(), new byte[16]) && Arrays.equals(first.key(), new byte[32]),
                "freed attempt secrets are zeroed");
    }

    private static void acceptedCommit() {
        Fixture f = new Fixture().opened();
        byte[] sent = C.clone();
        PairingState.CommitResult result = f.state.commit("a", LABEL, sent);
        byte[] firstRequest = result.requestId();
        byte[] firstNp = result.np();
        check(firstRequest.length == 16 && firstNp.length == 32, "a 16-byte request ID and a 32-byte Np");
        check(f.view().unitsCharged == 1 && f.view().slot == PairingState.Slot.AWAITING_REVEAL,
                "the unit is charged and the slot held");
        check(f.view().code == null && f.view().reportedLabel == null, "no code or label before Reveal");
        sent[0] = 9;
        firstRequest[0] ^= 1;
        check(!Arrays.equals(result.requestId(), firstRequest), "the request ID is copied out");
        firstRequest[0] ^= 1;
        step(f.state.reveal("a", KEY, NC), PairingState.Step.OK, "the frozen commitment opens");
        check(f.checkedAttempt.commitment()[0] == 0 && Arrays.equals(f.view().requestId(), firstRequest),
                "C is frozen at Commit and the view retains the request ID");
        f.state.end("a");
        check(Arrays.equals(result.requestId(), firstRequest) && Arrays.equals(result.np(), firstNp),
                "the Commit result retains its challenge after the attempt ends");
        PairingState.CommitResult second = f.accept("b");
        check(!Arrays.equals(firstRequest, second.requestId()) && !Arrays.equals(firstNp, second.np()),
                "each attempt gets fresh values");
        step(f.state.reveal("b", KEY, NC), PairingState.Step.OK, "Reveal");
        check(f.state.approve(firstRequest) == null && f.state.approve(f.view().requestId()) != null,
                "only the current request counts");
    }

    private static void failedRevealsAndAborts() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.state.end("b");
        f.slot(PairingState.Slot.AWAITING_REVEAL, "another connection's failure changes nothing");
        step(f.state.reveal("b", KEY, NC), PairingState.Step.UNKNOWN, "a Reveal from another connection");
        byte[] wrong = KEY.clone();
        wrong[0] = 5;
        step(f.state.reveal("a", wrong, NC), PairingState.Step.ENDED, "a Reveal that does not open C");
        check(f.view().slot == PairingState.Slot.FREE && f.view().unitsCharged == 1 && f.view().windowOpen,
                "an invalid Reveal frees the slot and keeps the unit");
        f.accept("b");
        step(f.state.reveal("b", KEY, new byte[31]), PairingState.Step.ENDED, "a short Nc");
        f.shown("c");
        check(CODE.equals(f.view().code) && LABEL.equals(f.view().reportedLabel), "the code and reported label");
        f.state.end("c");
        PairingState.View v = f.view();
        check(v.slot == PairingState.Slot.FREE && v.code == null && v.reportedLabel == null && !v.windowOpen
                && v.closed == PairingState.Closed.OUT_OF_CHALLENGES,
                "Codes do not match ends the third attempt and closes the window");
    }

    private static void revealDeadline() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.now += PairingState.REVEAL_MILLIS - 1;
        check(f.state.tick().isEmpty(), "just in time");
        f.slot(PairingState.Slot.AWAITING_REVEAL, "still waiting");
        f.now += 1;
        check(f.view().slot == PairingState.Slot.FREE && f.view().unitsCharged == 1 && f.view().windowOpen,
                "a missed reveal deadline frees the slot and keeps the unit");
        check(f.state.tick().equals(Collections.singletonList("a")), "the listener learns which connection to close");
        check(f.state.tick().isEmpty(), "only once");
        f.accept("b");
        f.now += PairingState.REVEAL_MILLIS - 1;
        step(f.state.reveal("b", KEY, NC), PairingState.Step.OK, "a valid Reveal before the deadline");
        f.now += 10 * PairingState.REVEAL_MILLIS;
        check(f.view().slot == PairingState.Slot.SHOWING_CODE && f.state.tick().isEmpty(),
                "a valid Reveal ends the reveal deadline");
        f.state.end("b");
        f.accept("c");
        f.now += PairingState.REVEAL_MILLIS;
        PairingState.CommitResult next = f.state.commit("d", LABEL, C);
        check(next.outcome == PairingState.Commit.WINDOW_CLOSED && f.view().closed
                == PairingState.Closed.OUT_OF_CHALLENGES && f.state.tick().equals(Collections.singletonList("c")),
                "a missed deadline on the third unit closes the window, even when a Commit noticed it");
    }

    private static void endedConnectionsStayEnded() throws Exception {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.now += PairingState.REVEAL_MILLIS;
        expect(f.state.commit("a", LABEL, C), PairingState.Commit.ENDED);
        check(f.view().unitsCharged == 1 && f.view().slot == PairingState.Slot.FREE,
                "a late Commit from the timed-out connection buys no new challenge");
        step(f.state.reveal("a", KEY, NC), PairingState.Step.ENDED, "nor a late Reveal");
        f.accept("b");
        f.state.reveal("b", KEY, NC);
        f.state.commit("b", LABEL, C);
        step(f.state.companionConfirm("b", tagFor("companion-confirm")), PairingState.Step.ENDED,
                "an aborted connection's later messages are refused");
        check(f.state.approve(f.view().requestId()) == null, "and its request cannot be allowed");
        f.state.cancel();
        check(f.state.openWindow() == PairingState.Open.OPENED, "a fresh window");
        expect(f.state.commit("a", LABEL, C), PairingState.Commit.ENDED);
        check(f.view().unitsCharged == 0, "ended connections stay refused in later windows");
    }

    private static void outOfOrderStepsEndTheAttempt() throws Exception {
        Fixture f = new Fixture().opened();
        f.shown("a");
        step(f.state.companionConfirm("a", tagFor("companion-confirm")), PairingState.Step.ENDED,
                "companion-confirm before Allow");
        f.shown("b");
        step(f.state.reveal("b", KEY, NC), PairingState.Step.ENDED, "a repeated Reveal");
        PairingState.Attempt c = f.shown("c");
        f.state.approve(f.view().requestId());
        step(f.state.companionSaved("c", tagFor("companion-saved")), PairingState.Step.ENDED,
                "companion-saved before companion-confirm");
        check(!f.view().windowOpen, "three ended attempts close the window");
        f.opened();
        PairingState.Attempt d = f.shown("d");
        f.state.approve(f.view().requestId());
        step(f.state.companionConfirm("d", tagFor("companion-saved")), PairingState.Step.ENDED,
                "a companion-confirm with the wrong tag");
        f.confirmed("e");
        step(f.state.companionConfirm("e", tagFor("companion-confirm")), PairingState.Step.ENDED,
                "a repeated companion-confirm");
        check(f.saves.isEmpty(), "nothing saved out of order");
        check(f.view().windowOpen && f.view().unitsCharged == 2 && f.view().slot == PairingState.Slot.FREE,
                "each out-of-order step kept its unit and freed the slot");
    }

    private static void displayedDecline() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        check(f.state.decline(f.view().requestId()) == null, "nothing to decline before the code shows");
        f.state.reveal("a", KEY, NC);
        byte[] other = f.view().requestId();
        other[15] ^= 1;
        check(f.state.decline(other) == null && f.view().slot == PairingState.Slot.SHOWING_CODE,
                "a decline for another request changes nothing");
        PairingState.Reply declined = f.state.decline(f.view().requestId());
        check("a".equals(declined.connection) && Arrays.equals(declined.tag, tagFor("phone-declined")),
                "the decline names the connection and carries its tag");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.DECLINED && v.unitsCharged == 1
                && v.slot == PairingState.Slot.FREE, "a displayed decline frees the slot and closes the window");
        f.opened();
        PairingState.Attempt b = f.shown("b");
        f.state.approve(f.view().requestId());
        check("b".equals(f.state.decline(f.view().requestId()).connection), "decline works after Allow too");
        f.opened();
        PairingState.Attempt c = f.confirmed("c");
        check("c".equals(f.state.decline(f.view().requestId()).connection)
                && f.view().closed == PairingState.Closed.DECLINED,
                "and after companion-confirm");
    }

    private static void invalidTagLengths() throws Exception {
        for (byte[] bad : new byte[][] {null, new byte[31], new byte[33]}) {
            Fixture f = new Fixture().opened();
            f.shown("a");
            f.state.approve(f.view().requestId());
            step(f.state.companionConfirm("a", bad), PairingState.Step.ENDED, "invalid confirm length");
            check(f.tagsChecked.isEmpty(), "invalid confirm is rejected before Checks.tag");
            f.confirmed("b");
            step(f.state.companionSaved("b", bad), PairingState.Step.ENDED, "invalid saved length");
            check(f.tagsChecked.equals(Collections.singletonList("companion-confirm")),
                    "invalid saved is rejected before Checks.tag");
        }
    }

    private static void cancelPairingRequest() {
        Fixture f = new Fixture().opened();
        check(f.state.cancel() == null, "with a free slot there is no connection to close");
        check(!f.view().windowOpen && f.view().closed == PairingState.Closed.CANCELLED,
                "but the window closes");
        expect(f.state.commit("a", LABEL, C), PairingState.Commit.WINDOW_CLOSED);
        check(f.state.openWindow() == PairingState.Open.OPENED && f.view().unitsCharged == 0,
                "Allow pairing again opens a fresh window");
        PairingState.CommitResult cancelled = f.accept("a");
        byte[] cancelledRequest = cancelled.requestId();
        check("a".equals(f.state.cancel()), "cancel works before a code shows and names the connection");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.CANCELLED && v.slot == PairingState.Slot.FREE,
                "cancel frees the slot and closes the window");
        check(v.requestId() == null && v.code == null, "cancel clears the visible request");
        check(f.state.reveal("a", KEY, NC) == PairingState.Step.ENDED,
                "cancelled Reveal cannot resume");
        f.opened();
        f.shown("new");
        check(f.state.approve(cancelledRequest) == null && f.state.decline(cancelledRequest) == null
                && f.view().slot == PairingState.Slot.SHOWING_CODE && f.view().unitsCharged == 1,
                "cancelled request cannot act on a new displayed attempt");
        f.state.end("new");
        f.accept("b");
        f.state.end("b");
        check(f.state.cancel() == null && !f.view().windowOpen,
                "a cancel that lands after the candidate left still closes the window");
        f.opened();
        byte[] commitment = C.clone();
        commitment[1] = 7;
        byte[] nonce = NC.clone();
        nonce[1] = 9;
        PairingState.CommitResult result = f.state.commit("c", LABEL, commitment);
        check(result.outcome == PairingState.Commit.ACCEPTED, "nonzero commitment accepted");
        step(f.state.reveal("c", KEY, nonce), PairingState.Step.OK, "nonzero nonce revealed");
        PairingState.Attempt confirmed = f.checkedAttempt;
        check(confirmed.commitment()[1] == 7 && confirmed.nc()[1] == 9,
                "nonzero secrets exist before cancel");
        check(f.state.approve(f.view().requestId()) != null, "owner allows nonzero attempt");
        step(f.state.companionConfirm("c", tagFor("companion-confirm")), PairingState.Step.OK,
                "companion confirms nonzero attempt");
        check("c".equals(f.state.cancel()) && f.view().closed == PairingState.Closed.CANCELLED,
                "cancel works up to the save");
        check(Arrays.equals(confirmed.requestId(), new byte[16])
                && Arrays.equals(confirmed.np(), new byte[32])
                && Arrays.equals(confirmed.commitment(), new byte[32])
                && Arrays.equals(confirmed.key(), new byte[32])
                && Arrays.equals(confirmed.nc(), new byte[32]),
                "cancel erases a revealed attempt's secrets");
    }

    private static void listenerStop() {
        Fixture f = new Fixture().opened();
        f.shown("a");
        check("a".equals(f.state.stop()), "stop names the holder");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.STOPPED && v.slot == PairingState.Slot.FREE
                && v.code == null, "stop erases pending state and closes the window");
        check(f.state.stop() == null, "stopping again changes nothing");
    }

    private static void bothRecordsSaved() throws Exception {
        Fixture f = new Fixture().opened();
        PairingState.Attempt a = f.confirmed("a");
        step(f.state.companionSaved("b", tagFor("companion-saved")), PairingState.Step.UNKNOWN,
                "companion-saved from another connection");
        check(f.saves.isEmpty(), "nothing saved yet");
        PairingState.Reply ready = f.state.companionSaved("a", tagFor("companion-saved"));
        step(ready, PairingState.Step.OK, "companion-saved");
        check("a".equals(ready.connection) && Arrays.equals(ready.tag, tagFor("phone-ready")),
                "ready reply keeps the connection and tag after freeing the slot");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.PAIRED && v.slot == PairingState.Slot.FREE
                && LABEL.equals(label(v)) && KEY_ID.equals(id(v)),
                "the frozen label and revealed key are saved, the slot freed and the window closed");
        check(f.saves.equals(Collections.singletonList("save " + LABEL + " " + KEY_ID)), "saved once");
        check(f.tagsChecked.equals(Arrays.asList("companion-confirm", "companion-saved")), "both tags checked");
        step(f.state.companionSaved("a", tagFor("companion-saved")), PairingState.Step.ENDED, "never saved twice");
        check(f.state.approve(a.requestId()) == null, "the request is gone");
        check(f.state.openWindow() == PairingState.Open.OPENED, "a saved computer does not block a new window");
    }

    private static void failedSave() throws Exception {
        Fixture f = new Fixture().opened();
        f.confirmed("a");
        f.failSave = true;
        try {
            f.state.companionSaved("a", tagFor("companion-saved"));
            throw new AssertionError("a failed save is thrown");
        } catch (IOException expected) {
        }
        PairingState.View v = f.view();
        check(label(v) == null && v.slot == PairingState.Slot.FREE && v.windowOpen && v.unitsCharged == 1,
                "a failed save keeps no computer and ends the attempt");
        f.failSave = false;
        f.confirmed("b");
        step(f.state.companionSaved("b", tagFor("companion-confirm")), PairingState.Step.ENDED,
                "a companion-saved with the wrong tag");
        check(f.saves.isEmpty() && label(f.view()) == null, "nothing saved");
    }

    private static void windowDeadline() throws Exception {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.now += WINDOW;
        check(!f.view().windowOpen && f.view().closed == PairingState.Closed.EXPIRED
                && f.view().slot == PairingState.Slot.FREE, "the window deadline frees a slot awaiting Reveal");
        check(f.state.tick().equals(Collections.singletonList("a")), "and names the connection");

        f.opened();
        PairingState.Attempt b = f.shown("b");
        f.now += WINDOW - 1;
        f.slot(PairingState.Slot.SHOWING_CODE, "a shown code outlives the reveal deadline");
        f.now += 1;
        check(f.state.approve(f.view().requestId()) == null && f.view().closed == PairingState.Closed.EXPIRED,
                "but not the window: Allow after it ends is refused");

        f.opened();
        f.confirmed("c");
        f.now += WINDOW;
        step(f.state.companionSaved("c", tagFor("companion-saved")), PairingState.Step.ENDED,
                "companion-saved after the window ends");
        PairingState.View v = f.view();
        check(label(v) == null && f.saves.isEmpty() && v.unitsCharged == 1,
                "nothing is saved after the window ends");
        expect(f.state.commit("d", LABEL, C), PairingState.Commit.WINDOW_CLOSED);
    }

    private static void windowsDoNotReset() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.state.end("a");
        check(f.state.openWindow() == PairingState.Open.ALREADY_OPEN && f.view().unitsCharged == 1,
                "opening again mid-window resets nothing");
        f.now += WINDOW;
        check(f.state.openWindow() == PairingState.Open.OPENED && f.view().unitsCharged == 0
                && f.view().windowOpen, "after it expires a fresh window starts with no units");
    }

    private static void forgetChecksTheComputer() throws Exception {
        Fixture f = new Fixture(new PairingState.Computer(LABEL, KEY));
        check(!f.state.forget("66687aadf862bd77") && !f.state.forget(null) && f.saves.isEmpty(),
                "Forget for another computer changes nothing");
        f.failForget = true;
        try {
            f.state.forget(KEY_ID);
            throw new AssertionError("a failed Forget is thrown");
        } catch (IOException expected) {
        }
        check(LABEL.equals(label(f.view())), "a failed Forget keeps the computer");
        f.failForget = false;
        check(f.state.forget(KEY_ID) && label(f.view()) == null
                && f.saves.equals(Collections.singletonList("forget " + KEY_ID)), "Forget removes the record, then memory");
        check(!f.state.forget(KEY_ID), "nothing left to forget");
        check(f.state.computer(KEY_ID) == null, "the forgotten key is unavailable");
    }

    /** Values from phone-service {@code gpu_link_proto.pc_id}. */
    private static void computerIdMatchesThePhoneService() {
        byte[] ones = new byte[32];
        Arrays.fill(ones, (byte) 0xff);
        check("66687aadf862bd77".equals(new PairingState.Computer("a", new byte[32]).id()), "zero key");
        check(KEY_ID.equals(new PairingState.Computer("a", KEY).id()), "counting key");
        check("af9613760f72635f".equals(new PairingState.Computer("a", ones).id()), "0xff key");
        byte[] mine = counting();
        PairingState.Computer kept = new PairingState.Computer("a", mine);
        mine[0] = 9;
        kept.key()[1] = 9;
        check(KEY_ID.equals(kept.id()), "the key is copied in and out");
        try {
            new PairingState.Computer("a", new byte[31]);
            throw new AssertionError("a short key is refused");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void restartStartsClosed() {
        Fixture f = new Fixture(new PairingState.Computer(LABEL, KEY));
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.NEVER_OPENED && v.slot == PairingState.Slot.FREE
                && v.unitsCharged == 0 && KEY_ID.equals(id(v)), "only the saved computer survives a restart");
        try {
            new PairingState(Collections.emptyList(), 0, () -> 0L, byte[]::new, () -> true, null, null);
            throw new AssertionError("the window needs a length");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static String label(PairingState.View view) {
        return view.computers.isEmpty() ? null : view.computers.get(0).label;
    }

    private static String id(PairingState.View view) {
        return view.computers.isEmpty() ? null : view.computers.get(0).id;
    }

    private static void severalComputersAndCollision() throws Exception {
        PairingState.Computer first = new PairingState.Computer("First", new byte[32]);
        PairingState.Computer second = new PairingState.Computer(LABEL, KEY);
        Fixture additions = new Fixture(Collections.singletonList(first)).opened();
        PairingState.View beforeSave = additions.view();
        additions.confirmed("new");
        step(additions.state.companionSaved("new", tagFor("companion-saved")), PairingState.Step.OK,
                "second computer saved");
        check(additions.saves.equals(Collections.singletonList("save " + LABEL + " " + KEY_ID))
                && additions.view().computers.size() == 2 && beforeSave.computers.size() == 1,
                "saving adds one record and old view stays a copy");
        check(first.id().equals(additions.view().computers.get(0).id)
                && second.id().equals(additions.view().computers.get(1).id), "save order is stable");
        check(Arrays.equals(additions.state.computer(first.id()).key(), first.key())
                && Arrays.equals(additions.state.computer(second.id()).key(), second.key()),
                "both saved keys can be looked up");
        byte[] thirdKey = new byte[32];
        Arrays.fill(thirdKey, (byte) 3);
        thirdKey[0] = 0;
        additions.pairingKey = thirdKey;
        check(additions.state.openWindow() == PairingState.Open.OPENED, "a second save can start");
        additions.shown("third", thirdKey);
        check(additions.state.approve(additions.view().requestId()) != null, "third pairing approved");
        step(additions.state.companionConfirm("third", tagFor("companion-confirm")), PairingState.Step.OK,
                "third pairing confirmed");
        step(additions.state.companionSaved("third", tagFor("companion-saved")), PairingState.Step.OK,
                "third computer saved");
        check(additions.view().computers.size() == 3, "two consecutive saves added two computers");
        Fixture f = new Fixture(Arrays.asList(first, second));
        check(f.view().computers.size() == 2 && first.id().equals(f.view().computers.get(0).id)
                && second.id().equals(f.view().computers.get(1).id), "saved computers retain order");
        check(!f.state.forget("unknown") && f.saves.isEmpty(), "unknown id removes nothing");
        f.unlocked = false;
        check(f.state.openWindow() == PairingState.Open.LOCKED, "saved computers do not bypass lock");
        f.unlocked = true;
        f.opened();
        f.accept("collision");
        step(f.state.reveal("collision", KEY, NC), PairingState.Step.ENDED, "collision ends at Reveal");
        step(f.state.companionSaved("collision", tagFor("companion-saved")), PairingState.Step.ENDED,
                "later save on collided connection is refused");
        check(f.saves.isEmpty() && f.view().computers.size() == 2 && f.view().windowOpen
                && f.view().unitsCharged == 1 && f.view().closed != PairingState.Closed.PAIRED,
                "collision writes nothing and keeps the charged window open");
        check(Arrays.equals(f.state.computer(first.id()).key(), first.key())
                && Arrays.equals(f.state.computer(second.id()).key(), second.key()),
                "both lookups survive collision");
        f.failForget = true;
        try {
            f.state.forget(first.id());
            throw new AssertionError("failed removal is thrown");
        } catch (IOException expected) {
        }
        check(f.view().computers.size() == 2
                && Arrays.equals(f.state.computer(first.id()).key(), first.key())
                && Arrays.equals(f.state.computer(second.id()).key(), second.key()),
                "failed removal preserves both keys");
        f.failForget = false;
        check(f.state.forget(first.id()) && f.view().computers.size() == 1
                && second.id().equals(f.view().computers.get(0).id), "forget removes only one");
        check(f.saves.equals(Collections.singletonList("forget " + first.id())), "one record removed");
        check(f.state.computer(first.id()) == null
                && Arrays.equals(f.state.computer(second.id()).key(), second.key()),
                "Forget removes only the selected key");
    }

    private static byte[] counting() {
        byte[] out = new byte[32];
        for (int i = 0; i < out.length; i++) out[i] = (byte) i;
        return out;
    }

    private static void savedComputerContract() {
        PairingState.Computer first = new PairingState.Computer("First", KEY);
        for (List<PairingState.Computer> invalid : Arrays.asList(
                null, Arrays.asList(first, null), Arrays.asList(first, new PairingState.Computer("Other", KEY)))) {
            try {
                new Fixture(invalid);
                throw new AssertionError("invalid saved computers accepted");
            } catch (IllegalArgumentException expected) {
            }
        }
        Fixture f = new Fixture(first);
        check(f.state.computer("unknown") == null, "unknown ID has no key");
        PairingState.Computer copy = f.state.computer(first.id());
        byte[] key = copy.key();
        key[0] ^= 1;
        check(copy != first && Arrays.equals(f.state.computer(first.id()).key(), KEY),
                "lookup returns an independent computer and key");
        try {
            f.view().computers.clear();
            throw new AssertionError("saved view is mutable");
        } catch (UnsupportedOperationException expected) {
        }
    }

    private static byte[] tagFor(String step) {
        byte[] tag = new byte[32];
        Arrays.fill(tag, (byte) step.length());
        return tag;
    }

    private static void expect(PairingState.CommitResult result, PairingState.Commit outcome) {
        check(result.outcome == outcome, "expected " + outcome + ", got " + result.outcome);
        check(result.requestId() == null && result.np() == null, "a refused Commit gets no challenge");
    }

    private static void step(PairingState.Reply got, PairingState.Step expected, String message) {
        step(got.step, expected, message);
    }

    private static void step(PairingState.Step got, PairingState.Step expected, String message) {
        check(got == expected, message + ": expected " + expected + ", got " + got);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
