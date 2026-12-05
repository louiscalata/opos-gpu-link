package os.opos.launcher;

import java.net.InetAddress;
import java.util.List;

final class PeerAdmission {
    enum Kind { WIFI, USB, OTHER, LOOPBACK }

    record Prefix(InetAddress address, int length, int scopeId) { }
    record Interface(String name, Kind kind, boolean up, List<Prefix> prefixes) { }

    static boolean admit(InetAddress peer, int peerScope, Interface owner, Prefix local,
                         List<Interface> interfaces) {
        if (peer == null || owner == null || local == null || !owner.up()
                || owner.kind() != Kind.WIFI && owner.kind() != Kind.USB
                || !owner.prefixes().contains(local) || !eligible(local.address(), owner.kind())
                || !eligible(peer, owner.kind()) || !contains(local, peer)
                || linkLocal(local.address()) && local.scopeId() == 0
                || linkLocal(peer) && (peerScope == 0 || peerScope != local.scopeId())) return false;
        return !overlaps(owner, interfaces);
    }

    static boolean closeOnPoll(Interface owner, List<Interface> interfaces) {
        return owner == null || !owner.up() || overlaps(owner, interfaces);
    }

    private static boolean overlaps(Interface owner, List<Interface> interfaces) {
        if (interfaces == null) return true;
        for (Interface other : interfaces) {
            if (other == null || other == owner || !other.up() || other.kind() == Kind.LOOPBACK) continue;
            for (Prefix a : owner.prefixes()) for (Prefix b : other.prefixes()) {
                if (contains(a, b.address()) || contains(b, a.address())) return true;
            }
        }
        return false;
    }

    private static boolean contains(Prefix prefix, InetAddress address) {
        byte[] a = prefix.address().getAddress(), b = address.getAddress();
        if (a.length != b.length || prefix.length() < 0 || prefix.length() > a.length * 8) return false;
        int bits = prefix.length();
        for (int i = 0; i < a.length && bits > 0; i++, bits -= 8) {
            int mask = bits >= 8 ? 255 : 255 << (8 - bits) & 255;
            if ((a[i] & mask) != (b[i] & mask)) return false;
        }
        return true;
    }

    private static boolean eligible(InetAddress address, Kind kind) {
        byte[] b = address.getAddress();
        if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLoopbackAddress()) return false;
        if (b.length == 4) {
            int x = b[0] & 255, y = b[1] & 255;
            return x == 10 || x == 172 && y >= 16 && y <= 31 || x == 192 && y == 168;
        }
        return b.length == 16 && ((b[0] & 254) == 252
                || kind == Kind.USB && linkLocal(address));
    }

    private static boolean linkLocal(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 16 && (b[0] & 255) == 254 && (b[1] & 192) == 128;
    }
}
