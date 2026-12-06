package os.opos.launcher;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import java.util.function.Supplier;

/** Android-only bridge. All callbacks return to the state owner's Handler thread. */
final class AndroidNsdPort implements NsdRegistrationState.Port {
    private final NsdManager manager;
    private final Supplier<NsdServiceInfo> infoFactory;
    private final Handler owner;
    private Registration listener;

    AndroidNsdPort(NsdManager manager, Supplier<NsdServiceInfo> infoFactory, Handler owner) {
        this.manager = manager;
        this.infoFactory = infoFactory;
        this.owner = owner;
    }

    public void register(NsdRegistrationState.Callback callback) {
        Registration next = new Registration(callback);
        listener = next;
        try {
            manager.registerService(infoFactory.get(), NsdManager.PROTOCOL_DNS_SD, next);
        } catch (RuntimeException failure) {
            if (listener == next) listener = null;
            owner.post(callback::failure);
        }
    }

    public void unregister(NsdRegistrationState.Callback callback) {
        Registration current = listener;
        if (current == null) { owner.post(callback::success); return; }
        current.withdrawal = callback;
        try {
            manager.unregisterService(current);
        } catch (IllegalArgumentException missing) {
            current.withdrawal = null;
            if (current.registrationFailed) {
                if (listener == current) listener = null;
                owner.post(callback::success);
            } else {
                owner.post(callback::failure);
            }
        } catch (RuntimeException failure) {
            current.withdrawal = null;
            owner.post(callback::failure);
        }
    }

    private final class Registration implements NsdManager.RegistrationListener {
        final NsdRegistrationState.Callback registration;
        volatile boolean registrationFailed;
        NsdRegistrationState.Callback withdrawal;
        Registration(NsdRegistrationState.Callback registration) { this.registration = registration; }
        public void onServiceRegistered(NsdServiceInfo service) { owner.post(registration::success); }
        public void onRegistrationFailed(NsdServiceInfo service, int error) {
            registrationFailed = true;
            owner.post(() -> {
                if (listener == this) listener = null;
                if (withdrawal != null) {
                    NsdRegistrationState.Callback callback = withdrawal;
                    withdrawal = null;
                    callback.success();
                }
                registration.failure();
            });
        }
        public void onServiceUnregistered(NsdServiceInfo service) {
            owner.post(() -> {
                NsdRegistrationState.Callback callback = withdrawal;
                if (callback == null) return;
                withdrawal = null;
                if (listener == this) listener = null;
                callback.success();
            });
        }
        public void onUnregistrationFailed(NsdServiceInfo service, int error) {
            owner.post(() -> {
                NsdRegistrationState.Callback callback = withdrawal;
                if (callback == null) return;
                withdrawal = null;
                callback.failure();
            });
        }
    }
}
