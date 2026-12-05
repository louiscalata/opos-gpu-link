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
                DeviceBandLinePolicy.fit(400, 120, 100, 80, 4, 90, true));
        for (int phone : new int[]{340, 341, 342, 800}) {
            equal(new DeviceBandLinePolicy.Fit(true, 80, 120, 101, Math.min(phone, 341)),
                    DeviceBandLinePolicy.fit(341, 80, 100, phone, 4, 90, true));
        }
        for (int width : new int[]{340, 341, 342}) {
            equal(new DeviceBandLinePolicy.Fit(true, Math.min(width, 341),
                            (width - 100) / 2, 100 + width % 2, 80),
                    DeviceBandLinePolicy.fit(width, 341, 100, 80, 4, 90, true));
        }
        equal(new DeviceBandLinePolicy.Fit(true, 30, 0, 30, 30),
                DeviceBandLinePolicy.fit(30, 800, 100, 80, 4, 90, true));
        matchesBaseline(1194, 2.25f, "Louis' Z Fold8");
        matchesBaseline(1016, 2.625f, "Louis' Z Flip6");
        matchesBaseline(700, 2f, "Louis' Z Flip6");
        // The review's inline case just above the side column's capacity.
        equal(new DeviceBandLinePolicy.Fit(false, 364, 400, 200, 300),
                DeviceBandLinePolicy.fit(1000, 420, 200, 300, 12, 288, false));
        System.out.println("DeviceBandLinePolicyTest: OK");
    }

    private static void matchesBaseline(int width, float density, String phoneName) {
        int gap = Math.round(Space.XS * density);
        for (float scale : new float[]{0.8f, 1f, 1.3f, 1.5f}) {
            float textSize = TypeConfig.body().size(scale >= 1.5f) * density * scale;
            int readable = Math.round(8 * textSize);
            int widest = textWidth("USB-C Connected", textSize);
            for (String label : new String[]{"USB-C Connected", "USB-C Paused", "USB-C Waiting",
                    "USB-C Error"}) {
                int status = textWidth(label, textSize);
                int side = (width - Math.min(width, status)) / 2;
                int nameSpace = side - 3 * gap;
                int phone = textWidth(phoneName, textSize);
                for (int computer : new int[]{textWidth("M5 Pro MacBook Pro", textSize),
                        nameSpace, nameSpace + 1, width, width + 1}) {
                    equal(baselineFit(width, computer, status, phone, gap, readable),
                            DeviceBandLinePolicy.fit(width, computer, status, phone, gap,
                                    readable, false));
                    equal(baselineFit(width, phone, status, computer, gap, readable),
                            DeviceBandLinePolicy.fit(width, phone, status, computer, gap,
                                    readable, false));
                    DeviceBandLinePolicy.Fit before = baselineFit(width, computer, status,
                            phone, gap, readable);
                    DeviceBandLinePolicy.Fit after = DeviceBandLinePolicy.fit(width, computer,
                            status, phone, gap, readable, false, widest);
                    if (status == widest) equal(before, after);
                    if (computer == before.computerWidth()) equal(computer, after.computerWidth());
                    equal(baselineFit(width, computer, widest, phone, gap, readable).stacked(),
                            after.stacked());
                }
            }
        }
    }

    private static int textWidth(String text, float size) {
        return Math.round(text.length() * size * 0.6f);
    }

    // Width policy at 7fe0cc0.
    private static DeviceBandLinePolicy.Fit baselineFit(int width, int computer, int status,
            int phone, int gap, int readableNameWidth) {
        int center = Math.min(width, status);
        center += (width - center) % 2;
        int side = (width - center) / 2;
        int nameSpace = side - 3 * gap;
        int needed = Math.min(Math.max(computer, phone), readableNameWidth);
        boolean stacked = nameSpace < needed;
        int nameLimit = stacked ? width : nameSpace;
        return new DeviceBandLinePolicy.Fit(stacked, Math.min(computer, nameLimit), side, center,
                Math.min(phone, nameLimit));
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
