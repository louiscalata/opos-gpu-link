package os.opos.launcher;

/** Pure presentation decisions for the phone-to-computer band. */
final class DeviceBandLinePolicy {
    enum Rule { SOLID, DASHED, DOTTED }

    private DeviceBandLinePolicy() {}

    static Rule rule(DeviceLayoutPolicy.LinkState state) {
        if (state == DeviceLayoutPolicy.LinkState.PAUSED
                || state == DeviceLayoutPolicy.LinkState.CABLE_OUT) return Rule.DASHED;
        if (state == DeviceLayoutPolicy.LinkState.WAITING) return Rule.DOTTED;
        return Rule.SOLID;
    }

    static String status(DeviceLayoutPolicy.LinkState state) {
        if (state == DeviceLayoutPolicy.LinkState.PAUSED
                || state == DeviceLayoutPolicy.LinkState.CABLE_OUT) return "Paused";
        if (state == DeviceLayoutPolicy.LinkState.ERROR) return "Error";
        if (state == DeviceLayoutPolicy.LinkState.CONNECTED) return "Connected";
        return "Waiting";
    }

    static int color(DeviceLayoutPolicy.LinkState state, UiPalette palette) {
        return UiPalette.argb(DeviceLayoutPolicy.linkColor(state, palette));
    }

    static String description(String phone, DeviceLayoutPolicy.LinkState state, String computer) {
        return phone + " connected to " + computer + " over USB-C; " + status(state);
    }
}
