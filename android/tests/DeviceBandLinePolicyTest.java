package os.opos.launcher;

public final class DeviceBandLinePolicyTest {
    public static void main(String[] args) {
        equal(DeviceBandLinePolicy.Rule.SOLID,
                DeviceBandLinePolicy.rule(DeviceLayoutPolicy.LinkState.CONNECTED));
        equal(DeviceBandLinePolicy.Rule.SOLID,
                DeviceBandLinePolicy.rule(DeviceLayoutPolicy.LinkState.ERROR));
        equal(DeviceBandLinePolicy.Rule.DASHED,
                DeviceBandLinePolicy.rule(DeviceLayoutPolicy.LinkState.PAUSED));
        equal(DeviceBandLinePolicy.Rule.DASHED,
                DeviceBandLinePolicy.rule(DeviceLayoutPolicy.LinkState.CABLE_OUT));
        equal(DeviceBandLinePolicy.Rule.DOTTED,
                DeviceBandLinePolicy.rule(DeviceLayoutPolicy.LinkState.WAITING));
        equal("Connected", DeviceBandLinePolicy.status(DeviceLayoutPolicy.LinkState.CONNECTED));
        equal("Paused", DeviceBandLinePolicy.status(DeviceLayoutPolicy.LinkState.PAUSED));
        equal("Paused", DeviceBandLinePolicy.status(DeviceLayoutPolicy.LinkState.CABLE_OUT));
        equal("Waiting", DeviceBandLinePolicy.status(DeviceLayoutPolicy.LinkState.WAITING));
        equal("Error", DeviceBandLinePolicy.status(DeviceLayoutPolicy.LinkState.ERROR));
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            for (DeviceLayoutPolicy.LinkState state : DeviceLayoutPolicy.LinkState.values()) {
                int expected = state == DeviceLayoutPolicy.LinkState.ERROR
                        ? UiPalette.argb(palette.error()) : UiPalette.argb(palette.ink());
                equal(expected, DeviceBandLinePolicy.color(state, palette));
            }
        }
        equal("Phone to MacBook over USB-C; Paused", DeviceBandLinePolicy.description(
                "Phone", DeviceLayoutPolicy.LinkState.PAUSED, "MacBook"));
        android.content.Context context = new android.content.Context();
        DeviceBandLine band = new DeviceBandLine(context, "Galaxy Z Flip 6", "MacBook Pro",
                DeviceLayoutPolicy.LinkState.PAUSED, new UiPalette(UiPalette.Theme.DARK), 1.5f);
        android.widget.TextView label = (android.widget.TextView) band.getChildAt(0);
        equal(3, label.getMaxLines());
        band.setReaderMode(true);
        equal(Integer.MAX_VALUE, label.getMaxLines());
        band.setReaderMode(false);
        equal(3, label.getMaxLines());
        System.out.println("DeviceBandLinePolicyTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
