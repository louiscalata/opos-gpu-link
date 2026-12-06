package os.opos.launcher;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import java.util.ArrayList;
import java.util.List;

public final class AndroidNsdPortTest {
    private static final class QueueHandler extends Handler {
        final List<Runnable> queued = new ArrayList<>();
        public boolean post(Runnable task) { queued.add(task); return true; }
        void drain() { while (!queued.isEmpty()) queued.remove(0).run(); }
    }
    private static final class Manager extends NsdManager {
        final List<RegistrationListener> registrations = new ArrayList<>();
        final List<RegistrationListener> withdrawals = new ArrayList<>();
        final List<NsdServiceInfo> infos = new ArrayList<>();
        final List<RegistrationListener> removed = new ArrayList<>();
        RuntimeException registerError;
        RuntimeException unregisterError;
        public void registerService(NsdServiceInfo info, int protocol, RegistrationListener listener) {
            if (registerError != null) throw registerError;
            infos.add(info);
            registrations.add(listener);
        }
        public void unregisterService(RegistrationListener listener) {
            withdrawals.add(listener);
            if (unregisterError != null) throw unregisterError;
            if (removed.contains(listener)) throw new IllegalArgumentException("listener not registered");
        }
        void failWithdrawal(int index) {
            RegistrationListener listener = withdrawals.get(index);
            removed.add(listener);
            listener.onUnregistrationFailed(infos.get(0), 1);
        }
    }
    private static final class Callback implements NsdRegistrationState.Callback {
        int success;
        int failure;
        public void success() { success++; }
        public void failure() { failure++; }
    }
    public static void main(String[] args) {
        Manager manager = new Manager();
        QueueHandler handler = new QueueHandler();
        AndroidNsdPort port = new AndroidNsdPort(manager, NsdServiceInfo::new, handler);
        Callback first = new Callback();
        port.register(first);
        manager.registrations.get(0).onRegistrationFailed(manager.infos.get(0), 1);
        check(first.failure == 0);
        handler.drain();
        check(first.failure == 1);
        Callback second = new Callback();
        port.register(second);
        check(manager.infos.get(0) != manager.infos.get(1));
        manager.registrations.get(0).onServiceRegistered(manager.infos.get(0));
        check(first.success == 0);
        handler.drain();
        check(first.success == 1 && second.success == 0);
        Callback withdrawal = new Callback();
        port.unregister(withdrawal);
        check(manager.withdrawals.get(0) == manager.registrations.get(1));
        manager.registrations.get(1).onRegistrationFailed(manager.infos.get(1), 1);
        check(withdrawal.success == 0);
        handler.drain();
        check(withdrawal.success == 1 && second.failure == 1);
        Callback third = new Callback();
        port.register(third);
        manager.registrations.get(1).onServiceUnregistered(manager.infos.get(1));
        handler.drain();
        Callback last = new Callback();
        port.unregister(last);
        check(manager.withdrawals.get(1) == manager.registrations.get(2));
        manager.registrations.get(2).onServiceUnregistered(manager.infos.get(2));
        check(last.success == 0);
        handler.drain();
        check(last.success == 1);
        failureRetries();
        thrownFailures();
        System.out.println("AndroidNsdPortTest: OK");
    }
    private static void failureRetries() {
        Manager manager = new Manager();
        QueueHandler handler = new QueueHandler();
        AndroidNsdPort port = new AndroidNsdPort(manager, NsdServiceInfo::new, handler);
        NsdRegistrationState state = new NsdRegistrationState(port);
        var start = new InterfacePollState.Decision(List.of(), false, true, false);
        var replace = new InterfacePollState.Decision(List.of(), true, true, false);
        state.apply(start);
        manager.registrations.get(0).onServiceRegistered(manager.infos.get(0));
        handler.drain();
        state.apply(replace);
        manager.failWithdrawal(0);
        check(!state.failed() && manager.registrations.size() == 1);
        handler.drain();
        check(state.failed() && manager.registrations.size() == 1);
        state.retry();
        check(manager.withdrawals.get(1) == manager.withdrawals.get(0));
        check(manager.registrations.size() == 1);
        check(!state.failed());
        handler.drain();
        check(manager.registrations.size() == 1 && state.failed());
    }
    private static void thrownFailures() {
        Manager manager = new Manager();
        QueueHandler handler = new QueueHandler();
        AndroidNsdPort port = new AndroidNsdPort(manager, NsdServiceInfo::new, handler);
        Callback registration = new Callback();
        manager.registerError = new IllegalStateException();
        port.register(registration);
        check(registration.failure == 0);
        handler.drain();
        check(registration.failure == 1);
        manager.registerError = null;
        port.register(new Callback());
        Callback withdrawal = new Callback();
        manager.unregisterError = new IllegalStateException();
        port.unregister(withdrawal);
        check(withdrawal.failure == 0);
        handler.drain();
        check(withdrawal.failure == 1);
        manager.unregisterError = null;
        Callback pending = new Callback();
        port.unregister(pending);
        check(manager.withdrawals.get(0) == manager.withdrawals.get(1));
        manager.registrations.get(0).onServiceUnregistered(manager.infos.get(0));
        handler.drain();
        check(pending.success == 1);
        port.register(new Callback());
        manager.unregisterError = new IllegalArgumentException("listener not registered");
        manager.registrations.get(1).onRegistrationFailed(manager.infos.get(1), 1);
        Callback missing = new Callback();
        port.unregister(missing);
        check(manager.withdrawals.get(2) == manager.registrations.get(1));
        check(missing.success == 0);
        handler.drain();
        check(missing.success == 1 && missing.failure == 0);
        manager.unregisterError = null;
        port.register(new Callback());
        port.unregister(new Callback());
        check(manager.withdrawals.get(3) == manager.registrations.get(2));
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
