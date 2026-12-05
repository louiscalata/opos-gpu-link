package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

public final class NsdRegistrationStateTest {
    private static final class Fake implements NsdRegistrationState.Port {
        final List<NsdRegistrationState.Callback> registrations = new ArrayList<>();
        final List<NsdRegistrationState.Callback> withdrawals = new ArrayList<>();
        public void register(NsdRegistrationState.Callback callback) { registrations.add(callback); }
        public void unregister(NsdRegistrationState.Callback callback) { withdrawals.add(callback); }
    }
    public static void main(String[] args) {
        long[] now = {0};
        Fake timed = new Fake();
        NsdRegistrationState timedState = new NsdRegistrationState(timed, () -> now[0]);
        var timedStart = new InterfacePollState.Decision(List.of(), false, true, false);
        timedState.apply(timedStart);
        timed.registrations.get(0).failure();
        timedState.retryDue();
        check(timed.registrations.size() == 1);
        now[0] = NsdRegistrationState.RETRY_BACKOFF_MS[0];
        timedState.retryDue();
        check(timed.registrations.size() == 2);
        for (int i = 1; i < 6; i++) {
            timed.registrations.get(i).failure();
            long delay = NsdRegistrationState.RETRY_BACKOFF_MS[
                    Math.min(i, NsdRegistrationState.RETRY_BACKOFF_MS.length - 1)];
            now[0] += delay - 1;
            timedState.retryDue();
            check(timed.registrations.size() == i + 1);
            now[0]++;
            timedState.retryDue();
            check(timed.registrations.size() == i + 2);
        }
        timed.registrations.get(6).success();
        check(timedState.retryDelayMs() == NsdRegistrationState.RETRY_BACKOFF_MS[0]);
        Fake fake = new Fake();
        NsdRegistrationState state = new NsdRegistrationState(fake);
        var start = new InterfacePollState.Decision(List.of(), false, true, false);
        var replace = new InterfacePollState.Decision(List.of(), true, true, false);
        state.apply(start);
        fake.registrations.get(0).failure();
        check(state.failed() && !state.active());
        state.retry();
        fake.registrations.get(1).success();
        check(state.active());
        state.apply(replace);
        check(fake.withdrawals.size() == 1 && fake.registrations.size() == 2);
        fake.registrations.get(1).failure();
        check(!state.failed() && !state.active());
        fake.withdrawals.get(0).failure();
        check(state.failed() && fake.registrations.size() == 2);
        state.retry();
        check(fake.withdrawals.size() == 2);
        fake.withdrawals.get(0).success();
        check(fake.registrations.size() == 2);
        fake.withdrawals.get(1).success();
        check(fake.registrations.size() == 3);
        fake.registrations.get(2).success();
        check(state.active());
        state.apply(replace);
        state.stop();
        fake.withdrawals.get(2).success();
        check(!state.active() && fake.registrations.size() == 3);
        state.apply(start);
        fake.registrations.get(3).success();
        state.stop();
        fake.withdrawals.get(3).failure();
        check(state.failed());
        state.retry();
        fake.withdrawals.get(4).success();
        check(!state.active() && !state.failed());
        Fake emptyFake = new Fake();
        NsdRegistrationState emptyState = new NsdRegistrationState(emptyFake);
        var empty = new InterfacePollState.Decision(List.of(), true, false, false);
        emptyState.apply(start);
        emptyFake.registrations.get(0).success();
        emptyState.apply(empty);
        emptyFake.withdrawals.get(0).success();
        check(emptyFake.registrations.size() == 1 && !emptyState.active());
        emptyState.apply(start);
        emptyFake.registrations.get(1).success();
        emptyState.apply(replace);
        emptyState.apply(empty);
        emptyFake.withdrawals.get(1).success();
        check(emptyFake.registrations.size() == 2 && !emptyState.active());
        System.out.println("NsdRegistrationStateTest: OK");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
