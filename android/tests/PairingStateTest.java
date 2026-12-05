package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Owner-opened pairing, one test per row of the event table in docs/PLAY-FLAVOR.md, plus Forget. */
final class PairingStateTest {
    private static final long WINDOW = 120_000;
    private static final byte[] KEY = new byte[32];

    public static void main(String[] args) throws Exception {
        commitOutsideAWindow();
        commitOnANewConnectionWhileTheSlotIsHeld();
        secondCommitOnTheHoldingConnection();
        commitAfterThreeUnits();
        malformedCommit();
        acceptedCommit();
        failedAttemptsKeepTheirUnit();
        revealDeadline();
        codesShownOnlyAfterAValidReveal();
        displayedDecline();
        cancelPairingRequest();
        bothRecordsSaved();
        failedSave();
        windowDeadline();
        windowsDoNotReset();
        forgetChecksTheComputer();
        computerIdMatchesThePhoneService();
        restartStartsClosed();
        System.out.println("PairingStateTest: OK");
    }

    private static final class Fixture {
        long now = 1_000;
        int counter;
        final List<String> saves = new ArrayList<>();
        boolean failSave;
        boolean failClear;
        final PairingState state;

        Fixture(PairingState.Computer saved) {
            state = new PairingState(saved, WINDOW, () -> now, length -> {
                byte[] out = new byte[length];
                Arrays.fill(out, (byte) ++counter);
                return out;
            }, new PairingState.Saver() {
                @Override
                public void save(PairingState.Computer computer) throws IOException {
                    if (failSave) throw new IOException("disk full");
                    saves.add("save " + computer.label + " " + computer.id());
                }

                @Override
                public void clear() throws IOException {
                    if (failClear) throw new IOException("disk full");
                    saves.add("clear");
                }
            });
        }

        Fixture() {
            this(null);
        }

        Fixture opened() {
            check(state.openWindow(), "the window opens");
            return this;
        }

        PairingState.Challenge accept(Object connection) {
            PairingState.CommitResult result = state.commit(connection, true);
            check(result.outcome == PairingState.Commit.ACCEPTED, "commit accepted: " + result.outcome);
            return result.challenge;
        }

        PairingState.View view() {
            return state.view();
        }
    }

    private static void commitOutsideAWindow() {
        Fixture f = new Fixture();
        expect(f.state.commit("a", true), PairingState.Commit.WINDOW_CLOSED);
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.NEVER_OPENED && v.unitsCharged == 0,
                "no unit is charged and the window stays closed");
    }

    private static void commitOnANewConnectionWhileTheSlotIsHeld() {
        Fixture f = new Fixture().opened();
        PairingState.Challenge held = f.accept("a");
        expect(f.state.commit("b", true), PairingState.Commit.SLOT_HELD);
        expect(f.state.commit("b", false), PairingState.Commit.SLOT_HELD);
        PairingState.View v = f.view();
        check(v.windowOpen && v.unitsCharged == 1 && v.slot == PairingState.Slot.AWAITING_REVEAL,
                "the new connection is refused without a charge and the slot is unchanged");
        check(f.state.reveal("a", "012345"), "the holder keeps its attempt");
        check(f.state.approve(held.requestId), "the holder's request is still the one shown");
    }

    private static void secondCommitOnTheHoldingConnection() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        expect(f.state.commit("a", true), PairingState.Commit.ABORTED);
        PairingState.View v = f.view();
        check(v.windowOpen && v.unitsCharged == 1 && v.slot == PairingState.Slot.FREE,
                "an identical second Commit frees the slot and keeps its unit");
        f.accept("a");
        f.state.reveal("a", "000001");
        expect(f.state.commit("a", false), PairingState.Commit.ABORTED);
        check(f.view().slot == PairingState.Slot.FREE && f.view().code == null,
                "a different second Commit after Reveal aborts too and hides the code");
        f.accept("b");
        expect(f.state.commit("b", true), PairingState.Commit.ABORTED);
        check(!f.view().windowOpen && f.view().closed == PairingState.Closed.OUT_OF_CHALLENGES,
                "the window closes when the third charged attempt ends");
    }

    private static void commitAfterThreeUnits() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.state.end("a");
        f.accept("a");
        f.state.end("a");
        f.accept("a");
        expect(f.state.commit("b", true), PairingState.Commit.NO_UNITS);
        check(f.view().windowOpen && f.view().unitsCharged == 3, "the window stays open for the current attempt");
        f.state.end("a");
        check(!f.view().windowOpen && f.view().closed == PairingState.Closed.OUT_OF_CHALLENGES,
                "and closes when it ends");
        expect(f.state.commit("b", true), PairingState.Commit.WINDOW_CLOSED);
    }

    private static void malformedCommit() {
        Fixture f = new Fixture().opened();
        expect(f.state.commit("a", false), PairingState.Commit.MALFORMED);
        PairingState.View v = f.view();
        check(v.windowOpen && v.unitsCharged == 0 && v.slot == PairingState.Slot.FREE,
                "a malformed Commit is refused without a charge");
    }

    private static void acceptedCommit() {
        Fixture f = new Fixture().opened();
        PairingState.Challenge first = f.accept("a");
        check(first.requestId.length == 16 && first.np.length == 32, "a 16-byte request id and a 32-byte Np");
        check(f.view().unitsCharged == 1 && f.view().slot == PairingState.Slot.AWAITING_REVEAL,
                "the unit is charged and the slot held before Np goes out");
        check(f.view().code == null, "no code before Reveal");
        f.state.end("a");
        PairingState.Challenge second = f.accept("b");
        check(!Arrays.equals(first.requestId, second.requestId) && !Arrays.equals(first.np, second.np),
                "each attempt gets fresh values");
        byte[] kept = second.requestId.clone();
        second.requestId[0] ^= 1;
        check(f.state.reveal("b", "000002") && !f.state.approve(first.requestId)
                && !f.state.approve(second.requestId) && f.state.approve(kept),
                "only the current request counts, and changing the sent challenge does not change it");
    }

    private static void failedAttemptsKeepTheirUnit() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.state.end("b");
        check(f.view().slot == PairingState.Slot.AWAITING_REVEAL, "another connection's failure changes nothing");
        f.state.end("a");
        check(f.view().slot == PairingState.Slot.FREE && f.view().unitsCharged == 1 && f.view().windowOpen,
                "an invalid Reveal, abort or disconnect frees the slot and keeps the unit");
        PairingState.Challenge c = f.accept("a");
        f.state.reveal("a", "123456");
        f.state.approve(c.requestId);
        f.state.end("a");
        check(f.view().slot == PairingState.Slot.FREE && f.view().code == null && f.view().unitsCharged == 2,
                "a bad tag or Codes do not match after approval frees the slot too");
        f.accept("a");
        check(!f.state.reveal("b", "123456") && f.view().slot == PairingState.Slot.AWAITING_REVEAL,
                "a Reveal from another connection is ignored");
        check(!f.state.reveal("a", "12345"), "a code that is not six digits is refused");
        check(f.view().slot == PairingState.Slot.FREE && !f.view().windowOpen,
                "and ends the third attempt, closing the window");
    }

    private static void revealDeadline() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.now += PairingState.REVEAL_MILLIS - 1;
        check(f.state.tick().isEmpty() && f.view().slot == PairingState.Slot.AWAITING_REVEAL, "just in time");
        f.now += 1;
        check(f.view().slot == PairingState.Slot.FREE && f.view().unitsCharged == 1 && f.view().windowOpen,
                "a missed reveal deadline frees the slot and keeps the unit");
        check(f.state.tick().equals(Collections.singletonList("a")), "the listener learns which connection to close");
        check(f.state.tick().isEmpty(), "only once");
        check(!f.state.reveal("a", "000003"), "a late Reveal is refused");
        f.accept("b");
        f.now += PairingState.REVEAL_MILLIS - 1;
        check(f.state.reveal("b", "000003"), "a valid Reveal before the deadline");
        f.now += 10 * PairingState.REVEAL_MILLIS;
        check(f.view().slot == PairingState.Slot.SHOWING_CODE && f.state.tick().isEmpty(),
                "a valid Reveal ends the reveal deadline");
    }

    private static void codesShownOnlyAfterAValidReveal() {
        Fixture f = new Fixture().opened();
        PairingState.Challenge c = f.accept("a");
        check(!f.state.approve(c.requestId), "nothing to approve before the code shows");
        check(f.state.decline(c.requestId) == null, "nor to decline");
        check(f.state.reveal("a", "004213") && "004213".equals(f.view().code), "the code keeps its leading zeros");
        check(!f.state.reveal("a", "004213"), "a repeated Reveal is out of order");
        check(f.view().slot == PairingState.Slot.FREE && f.view().code == null, "and ends the attempt");
    }

    private static void displayedDecline() {
        Fixture f = new Fixture().opened();
        PairingState.Challenge c = f.accept("a");
        f.state.reveal("a", "111111");
        byte[] other = c.requestId.clone();
        other[15] ^= 1;
        check(f.state.decline(other) == null && f.view().slot == PairingState.Slot.SHOWING_CODE,
                "a decline for another request changes nothing");
        check("a".equals(f.state.decline(c.requestId)), "the holding connection is closed");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.DECLINED && v.unitsCharged == 1
                && v.slot == PairingState.Slot.FREE, "a displayed decline frees the slot and closes the window");
    }

    private static void cancelPairingRequest() {
        Fixture f = new Fixture().opened();
        check(f.state.cancel() == null && f.view().windowOpen, "nothing to cancel with a free slot");
        f.accept("a");
        check("a".equals(f.state.cancel()), "cancel works before a code shows and names the connection");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.CANCELLED && v.slot == PairingState.Slot.FREE,
                "cancel frees the slot and closes the window");
        check(f.state.openWindow() && f.view().unitsCharged == 0, "Allow pairing again opens a fresh window");
        PairingState.Challenge c = f.accept("b");
        f.state.reveal("b", "222222");
        f.state.approve(c.requestId);
        check("b".equals(f.state.cancel()) && f.view().closed == PairingState.Closed.CANCELLED,
                "cancel also works after approval");
    }

    private static void bothRecordsSaved() throws Exception {
        Fixture f = new Fixture().opened();
        PairingState.Challenge c = f.accept("a");
        f.state.reveal("a", "333333");
        check(!f.state.save("a", c.requestId, "Office computer", KEY), "no save before the owner allows");
        f.state.approve(c.requestId);
        check(!f.state.save("b", c.requestId, "Office computer", KEY), "no save from another connection");
        byte[] other = c.requestId.clone();
        other[0] ^= 1;
        check(!f.state.save("a", other, "Office computer", KEY), "no save for another request");
        check(f.saves.isEmpty(), "nothing saved yet");
        check(f.state.save("a", c.requestId, "Office computer", KEY), "both records saved");
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.PAIRED && v.slot == PairingState.Slot.FREE
                && "Office computer".equals(v.computerLabel) && "66687aadf862bd77".equals(v.computerId),
                "the computer is saved, the slot freed and the window closed");
        check(f.saves.equals(Collections.singletonList("save Office computer 66687aadf862bd77")), "saved once");
        check(!f.state.save("a", c.requestId, "Office computer", KEY), "never saved twice");
        check(!f.state.openWindow(), "no new window while a computer is saved; Forget comes first");
        expect(f.state.commit("c", true), PairingState.Commit.WINDOW_CLOSED);
    }

    private static void failedSave() throws Exception {
        Fixture f = new Fixture().opened();
        PairingState.Challenge c = f.accept("a");
        f.state.reveal("a", "444444");
        f.state.approve(c.requestId);
        f.failSave = true;
        try {
            f.state.save("a", c.requestId, "Office computer", KEY);
            throw new AssertionError("a failed save is thrown");
        } catch (IOException expected) {
        }
        PairingState.View v = f.view();
        check(v.computerLabel == null && v.slot == PairingState.Slot.FREE && v.windowOpen && v.unitsCharged == 1,
                "a failed save keeps no computer and ends the attempt");
        PairingState.Challenge d = f.accept("a");
        f.state.reveal("a", "444444");
        f.state.approve(d.requestId);
        f.failSave = false;
        try {
            f.state.save("a", d.requestId, "", KEY);
            throw new AssertionError("an empty label is refused");
        } catch (IllegalArgumentException expected) {
        }
        check(f.saves.isEmpty() && f.view().slot == PairingState.Slot.FREE, "a refused record ends the attempt");
    }

    private static void windowDeadline() {
        Fixture f = new Fixture().opened();
        PairingState.Challenge c = f.accept("a");
        f.state.reveal("a", "555555");
        f.state.approve(c.requestId);
        f.now += WINDOW - 1;
        check(f.view().windowOpen && f.view().slot == PairingState.Slot.APPROVED,
                "a shown code outlives the reveal deadline");
        f.now += 1;
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.EXPIRED && v.slot == PairingState.Slot.FREE
                && v.unitsCharged == 1, "the window deadline ends the attempt and closes the window");
        check(f.state.tick().equals(Collections.singletonList("a")), "and names the connection");
        expect(f.state.commit("a", true), PairingState.Commit.WINDOW_CLOSED);
    }

    private static void windowsDoNotReset() {
        Fixture f = new Fixture().opened();
        f.accept("a");
        f.state.end("a");
        check(!f.state.openWindow() && f.view().unitsCharged == 1, "opening again mid-window resets nothing");
        f.now += WINDOW;
        check(f.state.openWindow() && f.view().unitsCharged == 0 && f.view().windowOpen,
                "after it expires a fresh window starts with no units");
    }

    private static void forgetChecksTheComputer() throws Exception {
        Fixture f = new Fixture(new PairingState.Computer("Office computer", KEY));
        check(!f.state.forget("630dcd2966c43366") && !f.state.forget(null) && f.saves.isEmpty(),
                "Forget for another computer changes nothing");
        f.failClear = true;
        try {
            f.state.forget("66687aadf862bd77");
            throw new AssertionError("a failed clear is thrown");
        } catch (IOException expected) {
        }
        check("Office computer".equals(f.view().computerLabel), "a failed clear keeps the computer");
        f.failClear = false;
        check(f.state.forget("66687aadf862bd77") && f.view().computerLabel == null
                && f.saves.equals(Collections.singletonList("clear")), "Forget clears the record, then memory");
        check(!f.state.forget("66687aadf862bd77"), "nothing left to forget");
        check(f.state.openWindow(), "after Forget a window can open");
    }

    /** Values from phone-service {@code gpu_link_proto.pc_id}. */
    private static void computerIdMatchesThePhoneService() {
        byte[] counting = new byte[32];
        byte[] ones = new byte[32];
        for (int i = 0; i < 32; i++) {
            counting[i] = (byte) i;
            ones[i] = (byte) 0xff;
        }
        check("66687aadf862bd77".equals(new PairingState.Computer("a", new byte[32]).id()), "zero key");
        check("630dcd2966c43366".equals(new PairingState.Computer("a", counting).id()), "counting key");
        check("af9613760f72635f".equals(new PairingState.Computer("a", ones).id()), "0xff key");
        PairingState.Computer kept = new PairingState.Computer("a", counting);
        counting[0] = 9;
        kept.key()[1] = 9;
        check("630dcd2966c43366".equals(kept.id()), "the key is copied in and out");
        try {
            new PairingState.Computer("a", new byte[31]);
            throw new AssertionError("a short key is refused");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void restartStartsClosed() {
        Fixture f = new Fixture(new PairingState.Computer("Office computer", KEY));
        PairingState.View v = f.view();
        check(!v.windowOpen && v.closed == PairingState.Closed.NEVER_OPENED && v.slot == PairingState.Slot.FREE
                && v.unitsCharged == 0 && "66687aadf862bd77".equals(v.computerId),
                "only the saved computer survives a restart");
        try {
            new PairingState(null, 0, () -> 0L, byte[]::new, null);
            throw new AssertionError("the window needs a length");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void expect(PairingState.CommitResult result, PairingState.Commit outcome) {
        check(result.outcome == outcome, "expected " + outcome + ", got " + result.outcome);
        check(result.challenge == null, "a refused Commit gets no challenge");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
