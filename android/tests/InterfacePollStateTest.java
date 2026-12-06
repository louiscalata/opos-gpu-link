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
        check(usbOverlap.bindings().isEmpty() && usbOverlap.withdraw() && !usbOverlap.wifiOverlap());
        check(state.poll(List.of(usb)).register());
        var down = new PeerAdmission.Interface("rndis0", PeerAdmission.Kind.USB, false, List.of(wifi));
        var usbDown = state.poll(List.of(down));
        check(usbDown.withdraw() && !usbDown.register() && usbDown.bindings().isEmpty());
        check(state.poll(List.of(usb)).register());
        var loopback = new PeerAdmission.Interface("lo", PeerAdmission.Kind.LOOPBACK, true, List.of(other));
        check(!state.poll(List.of(usb, loopback)).withdraw());
        check(state.poll(List.of(usb, b)).withdraw());
        check(state.poll(List.of(w)).register());
        var wifiDown = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, false, List.of(wifi));
        var wifiStopped = state.poll(List.of(wifiDown));
        check(wifiStopped.withdraw() && !wifiStopped.register() && wifiStopped.bindings().isEmpty());
        var publicWifi = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true,
                List.of(new PeerAdmission.Prefix(InetAddress.getByName("8.8.8.8"), 24, 0)));
        check(state.poll(List.of(publicWifi)).bindings().isEmpty());
        var publicOther = new PeerAdmission.Interface("bt0", PeerAdmission.Kind.OTHER, true,
                List.of(new PeerAdmission.Prefix(InetAddress.getByName("8.8.8.9"), 24, 0)));
        check(!state.poll(List.of(publicWifi, publicOther)).wifiOverlap());
        check(state.poll(List.of(w, w)).bindings().isEmpty());
        var wifi2 = new PeerAdmission.Prefix(InetAddress.getByName("192.168.2.2"), 24, 0);
        var w2 = new PeerAdmission.Interface("wlan1", PeerAdmission.Kind.WIFI, true, List.of(wifi2));
        state.stop();
        check(state.poll(List.of(w, w2)).register());
        check(!state.poll(List.of(w2, w)).withdraw());
        var multi = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(wifi, wifi2));
        state.stop();
        check(state.poll(List.of(multi)).register());
        var reversed = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(wifi2, wifi));
        check(!state.poll(List.of(reversed)).withdraw());
        var unrelated = new PeerAdmission.Interface("bt0", PeerAdmission.Kind.OTHER, true,
                List.of(new PeerAdmission.Prefix(InetAddress.getByName("10.0.0.2"), 24, 0)));
        check(!state.poll(List.of(reversed, unrelated)).withdraw());
        state.stop();
        check(state.poll(List.of(w)).register());
        System.out.println("InterfacePollStateTest: OK");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
