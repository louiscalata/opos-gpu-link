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
        public void registerService(NsdServiceInfo info, int protocol, RegistrationListener listener) {
            infos.add(info);
            registrations.add(listener);
        }
        public void unregisterService(RegistrationListener listener) { withdrawals.add(listener); }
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
        System.out.println("AndroidNsdPortTest: OK");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
