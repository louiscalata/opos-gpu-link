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

    static boolean usbPreferred(Boolean cable, boolean usbHealthy) {
        return Boolean.TRUE.equals(cable) && usbHealthy;
    }

    Transport preferredTransport() {
        if (usbPreferred(cable, usbHealthy)) return Transport.USB;
        return wireless.healthy ? Transport.WIFI : null;
    }

    SettingsPcState.Connection wirelessConnection(boolean reachable, boolean pairing) {
        if (wifiSelected()) return SettingsPcState.Connection.CONNECTED;
        if (!reachable) return SettingsPcState.Connection.UNKNOWN;
        if (Boolean.FALSE.equals(cable)) return SettingsPcState.Connection.USB_DISCONNECTED;
        if (pairing) return SettingsPcState.Connection.PAIRING;
        return usbHealthy ? SettingsPcState.Connection.CONNECTED : SettingsPcState.Connection.DISCONNECTED;
    }

    boolean retryAllowed() {
        return wireless.healthy || !Boolean.FALSE.equals(cable);
    }

    boolean gpuCanQueue(boolean panePresent, boolean usbPaired) {
        return usbPaired || panePresent && wifiSelected();
    }

    Boolean linkSignal() {
        if (wifiSelected()) return Boolean.TRUE;
        return cable;
    }

    boolean usbDisconnected() {
        return !wireless.healthy && Boolean.FALSE.equals(cable);
    }

    Transport answerTransport(String pane, String id) {
        if (!PaneKeys.pc(pane)) return null;
        if ((id == null || id.isEmpty()) && wifiSelected()) return null;
        // The wireless client claims its work before publication. Existing answers use USB.
        return wireless.ownsAnswer(pane, id) ? Transport.WIFI : Transport.USB;
    }

    boolean wifiInterrupted(String pane, String id) {
        return wireless.interrupted(pane, id);
    }

    Boolean answerSignal(String pane, String id) {
        if (answerTransport(pane, id) == Transport.WIFI) return !wifiInterrupted(pane, id);
        return cable;
    }

    Transport pauseTransport(String pane, String id) {
        return Boolean.FALSE.equals(answerSignal(pane, id)) ? answerTransport(pane, id) : null;
    }

    boolean wifiSelected() {
        return preferredTransport() == Transport.WIFI;
    }
}
