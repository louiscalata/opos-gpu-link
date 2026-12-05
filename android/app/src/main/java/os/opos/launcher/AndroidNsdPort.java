package os.opos.launcher;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

/** Android-only bridge; the service supplies its instance name and TXT values. */
final class AndroidNsdPort implements NsdRegistrationState.Port {
    private final NsdManager manager;
    private final NsdServiceInfo info;
    private NsdManager.RegistrationListener listener;
    private NsdRegistrationState.Callback unregisterCallback;

    AndroidNsdPort(NsdManager manager, NsdServiceInfo info) {
        this.manager = manager;
        this.info = info;
    }

    public void register(NsdRegistrationState.Callback callback) {
        NsdManager.RegistrationListener next = new NsdManager.RegistrationListener() {
            public void onServiceRegistered(NsdServiceInfo service) { callback.success(); }
            public void onRegistrationFailed(NsdServiceInfo service, int error) { callback.failure(); }
            public void onServiceUnregistered(NsdServiceInfo service) {
                if (unregisterCallback != null) unregisterCallback.success();
            }
            public void onUnregistrationFailed(NsdServiceInfo service, int error) {
                if (unregisterCallback != null) unregisterCallback.failure();
            }
        };
        listener = next;
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, next);
        } catch (RuntimeException failure) {
            callback.failure();
        }
    }

    public void unregister(NsdRegistrationState.Callback callback) {
        NsdManager.RegistrationListener current = listener;
        listener = null;
        unregisterCallback = callback;
        if (current == null) { callback.success(); return; }
        try {
            manager.unregisterService(current);
        } catch (RuntimeException failure) {
            callback.failure();
        }
    }
}
