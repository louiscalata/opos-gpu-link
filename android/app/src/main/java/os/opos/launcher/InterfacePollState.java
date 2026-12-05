package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Pure decisions for successive interface polls. */
final class InterfacePollState {
    record Binding(String interfaceName, PeerAdmission.Prefix prefix) { }
    record Decision(List<Binding> bindings, boolean withdraw, boolean register,
                    boolean wifiOverlap) { }

    private List<Binding> previous = Collections.emptyList();
    private boolean started;
    private List<PeerAdmission.Interface> previousSnapshot = Collections.emptyList();

    Decision poll(List<PeerAdmission.Interface> interfaces) {
        List<Binding> next = new ArrayList<>();
        boolean wifiOverlap = false;
        if (interfaces != null) {
            for (PeerAdmission.Interface iface : interfaces) {
                if (iface == null || !iface.up() || iface.name() == null || iface.prefixes() == null
                        || iface.kind() != PeerAdmission.Kind.WIFI && iface.kind() != PeerAdmission.Kind.USB) continue;
                if (iface.kind() == PeerAdmission.Kind.WIFI && PeerAdmission.overlaps(iface, interfaces)) {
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
        boolean changed = !Objects.equals(previous, next)
                || !Objects.equals(previousSnapshot, interfaces);
        boolean withdraw = started && (changed || next.isEmpty());
        boolean register = !next.isEmpty() && (!started || changed);
        previous = next;
        previousSnapshot = interfaces == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(interfaces));
        started = !next.isEmpty();
        return new Decision(next, withdraw, register, wifiOverlap);
    }

    void stop() {
        previous = Collections.emptyList();
        previousSnapshot = Collections.emptyList();
        started = false;
    }
}
