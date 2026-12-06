package os.opos.launcher;

final class ComputerLinkState {
    enum Transport { USB, WIFI }

    private final Boolean cable;
    private final boolean usbHealthy;
    private final WirelessLinkHealth.Snapshot wireless;

    ComputerLinkState(Boolean cable, boolean usbHealthy, WirelessLinkHealth.Snapshot wireless) {
        this.cable = cable;
        this.usbHealthy = usbHealthy;
        this.wireless = wireless;
    }

    Transport preferredTransport() {
        if (Boolean.TRUE.equals(cable) && usbHealthy) return Transport.USB;
        return wireless.healthy ? Transport.WIFI : null;
    }

    boolean usbOnly() {
        return wireless.session == 0;
    }

    boolean retryAllowed() {
        return usbOnly() ? !Boolean.FALSE.equals(cable) : preferredTransport() != null;
    }

    boolean wifiUnavailable() {
        return !usbOnly() && !retryAllowed();
    }

    Boolean linkSignal() {
        return preferredTransport() == Transport.WIFI ? Boolean.TRUE
                : wifiUnavailable() ? null : cable;
    }

    boolean usbDisconnected() {
        return usbOnly() && Boolean.FALSE.equals(cable);
    }

    Transport pauseTransport(String pane, String id) {
        if (!PaneKeys.pc(pane)) return null;
        if (wireless.interrupted(pane, id) || wifiUnavailable()) return Transport.WIFI;
        return usbDisconnected() ? Transport.USB : null;
    }

    boolean wifiSelected() {
        return preferredTransport() == Transport.WIFI;
    }
}
