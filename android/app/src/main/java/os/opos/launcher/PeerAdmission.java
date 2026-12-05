package os.opos.launcher;

import java.net.InetAddress;
import java.net.Inet6Address;
import java.net.UnknownHostException;
import java.util.List;

final class PeerAdmission {
    enum Kind { WIFI, USB, OTHER, LOOPBACK }

    record Prefix(InetAddress address, int length, int scopeId) { }
    record Interface(String name, Kind kind, boolean up, List<Prefix> prefixes) { }

    static boolean admit(InetAddress peer, int peerScope, Interface owner, Prefix local,
                         List<Interface> interfaces) {
        Interface current = current(owner, interfaces);
        if (peer == null || local == null || current == null || !current.up()) return false;
        if (current.kind() != Kind.WIFI && current.kind() != Kind.USB) return false;
        if (current.prefixes() == null || !current.prefixes().contains(local)) return false;
        if (!eligible(local.address(), current.kind()) || !eligible(peer, current.kind())) return false;
        if (!contains(local, peer) || overlaps(current, interfaces)) return false;
        if (linkLocal(local.address()) && local.scopeId() == 0) return false;
        if (linkLocal(peer) && (peerScope == 0 || peerScope != local.scopeId())) return false;
        if (peer instanceof Inet6Address v6 && linkLocal(peer) && v6.getScopeId() != 0 && v6.getScopeId() != peerScope) return false;
        if (local.address() instanceof Inet6Address v6 && linkLocal(local.address())
                && v6.getScopeId() != 0 && v6.getScopeId() != local.scopeId()) return false;
        for (Interface candidate : interfaces) {
            if (candidate == null || candidate.prefixes() == null) continue;
            for (Prefix prefix : candidate.prefixes()) {
                if (prefix != null && sameAddress(peer, peerScope, prefix)) return false;
            }
        }
        return true;
    }

    static boolean closeOnPoll(Interface owner, Prefix local, List<Interface> interfaces) {
        Interface current = current(owner, interfaces);
        return current == null || !current.up()
                || current.kind() != Kind.WIFI && current.kind() != Kind.USB
                || current.prefixes() == null || !current.prefixes().contains(local)
                || overlaps(current, interfaces);
    }

    private static boolean sameAddress(InetAddress peer, int peerScope, Prefix prefix) {
        if (prefix.address() == null || !normalized(peer).equals(normalized(prefix.address()))) return false;
        return !linkLocal(peer) || peerScope == prefix.scopeId();
    }

    private static Interface current(Interface owner, List<Interface> interfaces) {
        if (owner == null || owner.name() == null || interfaces == null) return null;
        Interface found = null;
        for (Interface candidate : interfaces) {
            if (candidate != null && owner.name().equals(candidate.name())) {
                if (found != null) return null;
                found = candidate;
            }
        }
        return found;
    }

    private static boolean overlaps(Interface owner, List<Interface> interfaces) {
        if (owner.prefixes() == null) return true;
        for (Interface other : interfaces) {
            if (other == null || owner.name().equals(other.name()) || !other.up()
                    || other.kind() == Kind.LOOPBACK || other.prefixes() == null) continue;
            for (Prefix a : owner.prefixes()) for (Prefix b : other.prefixes()) {
                if (a == null || b == null || a.address() == null || b.address() == null) continue;
                if (linkLocal(a.address()) || linkLocal(b.address())) continue;
                if (contains(a, b.address()) || contains(b, a.address())) return true;
            }
        }
        return false;
    }

    private static InetAddress normalized(InetAddress address) {
        if (address instanceof Inet6Address) {
            byte[] b = address.getAddress();
            boolean mapped = true;
            for (int i = 0; i < 10; i++) mapped &= b[i] == 0;
            mapped &= (b[10] & 255) == 255 && (b[11] & 255) == 255;
            if (mapped) {
                try {
                    return InetAddress.getByAddress(new byte[] {b[12], b[13], b[14], b[15]});
                } catch (UnknownHostException impossible) {
                    throw new AssertionError(impossible);
                }
            }
        }
        return address;
    }

    private static boolean contains(Prefix prefix, InetAddress address) {
        if (prefix == null || prefix.address() == null || address == null) return false;
        byte[] a = normalized(prefix.address()).getAddress(), b = normalized(address).getAddress();
        if (a.length != b.length || prefix.length() <= 0 || prefix.length() > a.length * 8) return false;
        int bits = prefix.length();
        for (int i = 0; i < a.length && bits > 0; i++, bits -= 8) {
            int mask = bits >= 8 ? 255 : 255 << (8 - bits) & 255;
            if ((a[i] & mask) != (b[i] & mask)) return false;
        }
        return true;
    }

    private static boolean eligible(InetAddress address, Kind kind) {
        if (address == null) return false;
        address = normalized(address);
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
