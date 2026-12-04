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
        equal(R.string.device_link_connected,
                DeviceBandLinePolicy.statusLabel(DeviceLayoutPolicy.LinkState.CONNECTED));
        equal(R.string.device_link_paused,
                DeviceBandLinePolicy.statusLabel(DeviceLayoutPolicy.LinkState.CABLE_OUT));
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            for (DeviceLayoutPolicy.LinkState state : DeviceLayoutPolicy.LinkState.values()) {
                int expected = state == DeviceLayoutPolicy.LinkState.ERROR
                        ? UiPalette.argb(palette.error()) : UiPalette.argb(palette.ink());
                equal(expected, DeviceBandLinePolicy.ruleColor(state, palette));
                equal(state == DeviceLayoutPolicy.LinkState.CONNECTED
                        ? UiPalette.argb(palette.ok()) : expected,
                        DeviceBandLinePolicy.statusColor(state, palette));
            }
        }
        equal("MacBook, USB-C Paused, Phone",
                DeviceBandLinePolicy.description("MacBook", "USB-C Paused", "Phone"));

        equal(new DeviceBandLinePolicy.Fit(false, 120, 150, 100, 80),
                DeviceBandLinePolicy.fit(400, 120, 100, 80, 4, 90));
        equal(new DeviceBandLinePolicy.Fit(true, 120, 120, 101, 80),
                DeviceBandLinePolicy.fit(341, 120, 100, 80, 4, 90));
        equal(new DeviceBandLinePolicy.Fit(true, 80, 120, 101, 341),
                DeviceBandLinePolicy.fit(341, 80, 100, 341, 4, 90));
        equal(new DeviceBandLinePolicy.Fit(false, 108, 120, 101, 80),
                DeviceBandLinePolicy.fit(341, 800, 100, 80, 4, 90));
        equal(new DeviceBandLinePolicy.Fit(false, 90, 102, 100, 80),
                DeviceBandLinePolicy.fit(304, 800, 100, 80, 4, 90));
        equal(new DeviceBandLinePolicy.Fit(true, 303, 101, 101, 80),
                DeviceBandLinePolicy.fit(303, 800, 100, 80, 4, 90));
        equal(new DeviceBandLinePolicy.Fit(true, 30, 0, 30, 30),
                DeviceBandLinePolicy.fit(30, 800, 100, 80, 4, 90));
        System.out.println("DeviceBandLinePolicyTest: OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
