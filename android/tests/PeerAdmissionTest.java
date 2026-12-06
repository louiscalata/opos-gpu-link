package os.opos.launcher;

import java.net.InetAddress;
import java.net.Inet6Address;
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
        check(true, PeerAdmission.admit(Inet6Address.getByAddress(null, mapped, 0), 0, wifi, wifiPrefix, List.of(wifi)));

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
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(wifi, usb)));
        check(true, PeerAdmission.closeOnPoll(usb, usb.prefixes().get(0), List.of(wifi, usb)));
        check(false, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(wifi)));
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi)));
        PeerAdmission.Interface loopback = iface("lo", PeerAdmission.Kind.LOOPBACK, prefix("192.168.2.1", 24, 0));
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, loopback)));
        PeerAdmission.Interface other = iface("bt-pan", PeerAdmission.Kind.OTHER, prefix("192.168.44.1", 24, 0));
        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, other)));
        check(false, PeerAdmission.admit(Inet6Address.getByAddress(null, new byte[] {
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 8, 8, 8, 8}, 0),
                0, wifi, wifiPrefix, List.of(wifi)));
        PeerAdmission.Interface fresh = iface("wlan0", PeerAdmission.Kind.WIFI, wifiPrefix);
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(fresh)));
        check(false, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(fresh)));
        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of()));
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of()));
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(iface("wlan0", PeerAdmission.Kind.WIFI,
                prefix("192.168.8.2", 24, 0)))));
        check(false, admit("192.168.0.2", 0, wifi, wifiPrefix, List.of(wifi)));
        PeerAdmission.Interface localPeer = iface("usb0", PeerAdmission.Kind.USB,
                prefix("192.168.1.3", 24, 0));
        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, localPeer)));
        check(false, admit("192.168.1.3", 0, wifi, prefix("192.168.9.1", 24, 0), List.of(wifi)));
        PeerAdmission.Prefix zero = prefix("10.0.0.1", 0, 0);
        PeerAdmission.Interface zeroOwner = iface("wlan1", PeerAdmission.Kind.WIFI, zero);
        check(false, admit("192.168.1.3", 0, zeroOwner, zero, List.of(zeroOwner)));
        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, null));
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, null));
        PeerAdmission.Interface down = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI,
                false, List.of(wifiPrefix));
        check(false, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(down)));
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(down)));
        check(false, admit("192.168.1.3", 0, other, other.prefixes().get(0), List.of(other)));
        check(false, admit("192.168.1.3", 0, loopback, loopback.prefixes().get(0), List.of(loopback)));
        PeerAdmission.Interface downOther = new PeerAdmission.Interface("bt-pan", PeerAdmission.Kind.OTHER,
                false, List.of(prefix("192.168.44.1", 24, 0)));
        check(true, admit("192.168.1.3", 0, wifi, wifiPrefix, List.of(wifi, downOther)));
        PeerAdmission.Prefix wifiLinkPrefix = prefix("fe80::1", 64, 30);
        PeerAdmission.Interface dualWifi = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI,
                true, List.of(prefix("192.168.1.2", 24, 0), wifiLinkPrefix));
        PeerAdmission.Interface cell = new PeerAdmission.Interface("rmnet0", PeerAdmission.Kind.OTHER,
                true, List.of(prefix("100.64.0.5", 30, 0), prefix("fe80::2", 64, 31)));
        check(true, admit("192.168.1.3", 0, dualWifi, dualWifi.prefixes().get(0), List.of(dualWifi, cell)));
        check(false, PeerAdmission.closeOnPoll(dualWifi, dualWifi.prefixes().get(0), List.of(dualWifi, cell)));
        check(true, admit("fe80::2", 4, tether, link, List.of(tether, dualWifi)));
        PeerAdmission.Prefix zeroScopeLink = prefix("fe80::1", 64, 0);
        PeerAdmission.Interface zeroScopeOwner = iface("usb1", PeerAdmission.Kind.USB, zeroScopeLink);
        check(false, admit("fe80::2", 0, zeroScopeOwner, zeroScopeLink, List.of(zeroScopeOwner)));
        byte[] scopedBytes = InetAddress.getByName("fe80::2").getAddress();
        check(true, PeerAdmission.admit(Inet6Address.getByAddress(null, scopedBytes, 4), 4,
                tether, link, List.of(tether)));
        check(false, PeerAdmission.admit(Inet6Address.getByAddress(null, scopedBytes, 5), 4,
                tether, link, List.of(tether)));
        PeerAdmission.Prefix scopedLocal = new PeerAdmission.Prefix(
                Inet6Address.getByAddress(null, InetAddress.getByName("fe80::1").getAddress(), 5), 64, 4);
        PeerAdmission.Interface scopedOwner = iface("usb2", PeerAdmission.Kind.USB, scopedLocal);
        check(false, admit("fe80::2", 4, scopedOwner, scopedLocal, List.of(scopedOwner)));
        PeerAdmission.Interface cellSameAddress = iface("rmnet1", PeerAdmission.Kind.OTHER,
                prefix("fe80::2", 64, 31));
        check(true, PeerAdmission.admit(Inet6Address.getByAddress(null, scopedBytes, 4), 4,
                tether, link, List.of(tether, cellSameAddress)));
        PeerAdmission.Interface usbSameAddress = iface("usb3", PeerAdmission.Kind.USB,
                prefix("fe80::2", 64, 4));
        check(false, PeerAdmission.admit(Inet6Address.getByAddress(null, scopedBytes, 4), 4,
                tether, link, List.of(tether, usbSameAddress)));
        PeerAdmission.Interface expandedWifi = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI,
                true, List.of(wifiPrefix, ula));
        check(false, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(expandedWifi)));
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(wifiUla)));
        PeerAdmission.Interface wrongKind = iface("wlan0", PeerAdmission.Kind.OTHER, wifiPrefix);
        check(true, PeerAdmission.closeOnPoll(wifi, wifiPrefix, List.of(wrongKind)));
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
