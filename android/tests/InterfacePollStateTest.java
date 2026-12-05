package os.opos.launcher;

import java.net.InetAddress;
import java.util.List;

public final class InterfacePollStateTest {
    public static void main(String[] args) throws Exception {
        PeerAdmission.Prefix wifi = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
        PeerAdmission.Prefix other = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.3"), 24, 0);
        PeerAdmission.Interface w = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(wifi));
        PeerAdmission.Interface b = new PeerAdmission.Interface("bt0", PeerAdmission.Kind.OTHER, true, List.of(other));
        InterfacePollState state = new InterfacePollState();
        var first = state.poll(List.of(w));
        check(first.register() && !first.withdraw() && first.bindings().size() == 1);
        var same = state.poll(List.of(w));
        check(!same.withdraw() && !same.register());
        var overlap = state.poll(List.of(w, b));
        check(overlap.wifiOverlap() && overlap.withdraw() && overlap.bindings().isEmpty());
        var clear = state.poll(List.of(w));
        check(!clear.wifiOverlap() && clear.register() && clear.bindings().size() == 1);
        var changed = state.poll(List.of(new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true,
                List.of(new PeerAdmission.Prefix(InetAddress.getByName("192.168.2.2"), 24, 0)))));
        check(changed.withdraw() && changed.register());
        var usb = new PeerAdmission.Interface("rndis0", PeerAdmission.Kind.USB, true, List.of(wifi));
        var usbOverlap = state.poll(List.of(usb, b));
        check(usbOverlap.bindings().isEmpty());
        var publicWifi = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true,
                List.of(new PeerAdmission.Prefix(InetAddress.getByName("8.8.8.8"), 24, 0)));
        check(state.poll(List.of(publicWifi)).bindings().isEmpty());
        check(!state.poll(List.of(publicWifi, b)).wifiOverlap());
        check(state.poll(List.of(w, w)).bindings().isEmpty());
        state.stop();
        check(state.poll(List.of(w)).register());
        System.out.println("InterfacePollStateTest: OK");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
