package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;

/** Pure decisions for successive interface polls. */
final class InterfacePollState {
    record Binding(String interfaceName, PeerAdmission.Prefix prefix) { }
    record Decision(List<Binding> bindings, boolean withdraw, boolean register,
                    boolean wifiOverlap) { }

    private List<Binding> previous = Collections.emptyList();
    private boolean started;

    Decision poll(List<PeerAdmission.Interface> interfaces) {
        List<Binding> next = new ArrayList<>();
        boolean wifiOverlap = false;
        if (interfaces != null) {
            for (PeerAdmission.Interface iface : interfaces) {
                if (iface == null || !iface.up() || iface.name() == null || iface.prefixes() == null
                        || iface.kind() != PeerAdmission.Kind.WIFI && iface.kind() != PeerAdmission.Kind.USB) continue;
                if (iface.kind() == PeerAdmission.Kind.WIFI && iface.prefixes().stream().anyMatch(
                        prefix -> prefix != null && PeerAdmission.eligible(prefix.address(), iface.kind()))
                        && PeerAdmission.overlaps(iface, interfaces)) {
                    wifiOverlap = true;
                }
                for (PeerAdmission.Prefix prefix : iface.prefixes()) {
                    if (prefix != null && PeerAdmission.eligible(prefix.address(), iface.kind())
                            && !PeerAdmission.closeOnPoll(iface, prefix, interfaces)) {
                        next.add(new Binding(iface.name(), prefix));
                    }
                }
            }
        }
        next = Collections.unmodifiableList(new ArrayList<>(next));
        boolean changed = !new HashSet<>(previous).equals(new HashSet<>(next));
        boolean withdraw = started && changed;
        boolean register = !next.isEmpty() && (!started || changed);
        previous = next;
        started = !next.isEmpty();
        return new Decision(next, withdraw, register, wifiOverlap);
    }

    void stop() {
        previous = Collections.emptyList();
        started = false;
    }
}
