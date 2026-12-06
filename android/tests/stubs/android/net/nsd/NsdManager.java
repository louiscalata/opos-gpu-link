package android.net.nsd;
public class NsdManager {
    public static final int PROTOCOL_DNS_SD = 1;
    public interface RegistrationListener {
        void onServiceRegistered(NsdServiceInfo service);
        void onRegistrationFailed(NsdServiceInfo service, int error);
        void onServiceUnregistered(NsdServiceInfo service);
        void onUnregistrationFailed(NsdServiceInfo service, int error);
    }
    public void registerService(NsdServiceInfo service, int protocol, RegistrationListener listener) { }
    public void unregisterService(RegistrationListener listener) { }
}
