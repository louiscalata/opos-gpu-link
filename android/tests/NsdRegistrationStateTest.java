package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

public final class NsdRegistrationStateTest {
    private static final class Fake implements NsdRegistrationState.Port {
        final List<NsdRegistrationState.Callback> registrations = new ArrayList<>();
        int unregisters;
        public void register(NsdRegistrationState.Callback callback) { registrations.add(callback); }
        public void unregister(NsdRegistrationState.Callback callback) { unregisters++; callback.success(); }
    }
    public static void main(String[] args) {
        Fake fake = new Fake();
        NsdRegistrationState state = new NsdRegistrationState(fake);
        var start = new InterfacePollState.Decision(List.of(), false, true, false);
        state.apply(start);
        fake.registrations.get(0).failure();
        check(state.failed() && !state.active());
        state.retry();
        fake.registrations.get(1).success();
        check(state.active());
        state.apply(new InterfacePollState.Decision(List.of(), true, true, false));
        check(fake.unregisters == 1 && fake.registrations.size() == 3);
        state.stop();
        fake.registrations.get(2).success();
        check(!state.active() && fake.unregisters == 2);
        System.out.println("NsdRegistrationStateTest: OK");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
