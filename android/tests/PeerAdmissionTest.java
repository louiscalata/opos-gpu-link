package os.opos.launcher;

import java.net.InetAddress;
import java.util.List;

public final class PeerAdmissionTest {
    public static void main(String[] args) throws Exception {
        PeerAdmission.Prefix wifiPrefix = prefix("192.168.0.2", 16, 0);
        PeerAdmission.Interface wifi = iface("wlan0", PeerAdmission.Kind.WIFI, wifiPrefix);
        PeerAdmission.Interface usb = iface("rndis0", PeerAdmission.Kind.USB, prefix("192.168.44.1", 24, 0));
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi)));
        check(false, admit("192.169.1.3", 0, wifi, wifiPrefix, List.of(wifi)));
        check(false, admit("8.8.8.8", 0, wifi, wifiPrefix, List.of(wifi)));
        check(false, admit("127.0.0.1", 0, wifi, wifiPrefix, List.of(wifi)));
        check(false, admit("0.0.0.0", 0, wifi, wifiPrefix, List.of(wifi)));
        check(false, admit("224.0.0.1", 0, wifi, wifiPrefix, List.of(wifi)));
        check(false, admit("169.254.1.2", 0, wifi, wifiPrefix, List.of(wifi)));
        byte[] mapped = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 255, (byte) 255,
                (byte) 192, (byte) 168, 1, 3};
        check(true, PeerAdmission.admit(InetAddress.getByAddress(mapped), 0, wifi, wifiPrefix, List.of(wifi)));

        PeerAdmission.Prefix link = prefix("fe80::1", 64, 4);
        PeerAdmission.Interface tether = iface("usb0", PeerAdmission.Kind.USB, link);
        check(true, admit("fe80::2", 4, tether, link, List.of(tether)));
        check(false, admit("fe80::2", 5, tether, link, List.of(tether)));
        check(false, admit("fe80::2", 0, tether, link, List.of(tether)));
        PeerAdmission.Interface wifiLink = iface("wlan0", PeerAdmission.Kind.WIFI, link);
        check(false, admit("fe80::2", 4, wifiLink, link, List.of(wifiLink)));
        PeerAdmission.Prefix ula = prefix("fd12::1", 64, 0);
        PeerAdmission.Interface wifiUla = iface("wlan0", PeerAdmission.Kind.WIFI, ula);
        check(true, admit("fd12::2", 0, wifiUla, ula, List.of(wifiUla)));
        check(false, admit("2001:db8::2", 0, wifiUla, ula, List.of(wifiUla)));

        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, usb)));
        check(false, admit("192.168.44.2", 0, usb, usb.prefixes().get(0), List.of(wifi, usb)));
        check(true, PeerAdmission.closeOnPoll(wifi, List.of(wifi, usb)));
        check(true, PeerAdmission.closeOnPoll(usb, List.of(wifi, usb)));
        check(false, PeerAdmission.closeOnPoll(wifi, List.of(wifi)));
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi)));
        PeerAdmission.Interface loopback = iface("lo", PeerAdmission.Kind.LOOPBACK, prefix("192.168.2.1", 24, 0));
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, loopback)));
        PeerAdmission.Interface other = iface("bt-pan", PeerAdmission.Kind.OTHER, prefix("192.168.44.1", 24, 0));
        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, other)));
        System.out.println("PeerAdmissionTest: OK");
    }

    private static PeerAdmission.Prefix prefix(String address, int length, int scope) throws Exception {
        return new PeerAdmission.Prefix(InetAddress.getByName(address), length, scope);
    }

    private static PeerAdmission.Interface iface(String name, PeerAdmission.Kind kind,
                                                  PeerAdmission.Prefix prefix) {
        return new PeerAdmission.Interface(name, kind, true, List.of(prefix));
    }

    private static boolean admit(String address, int scope, PeerAdmission.Interface owner,
                                 PeerAdmission.Prefix local, List<PeerAdmission.Interface> interfaces)
            throws Exception {
        return PeerAdmission.admit(InetAddress.getByName(address), scope, owner, local, interfaces);
    }

    private static void check(boolean expected, boolean actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
}
